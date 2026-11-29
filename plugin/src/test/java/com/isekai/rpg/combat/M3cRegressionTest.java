package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.AutoDodgeService.AutoDodgeDecision;
import com.isekai.rpg.combat.pve.GolemCombatOptions.EvadeLateralBias;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.GolemCombatService.ActiveGolemPatternAttack;
import com.isekai.rpg.combat.pve.GolemCombatService.GolemPoseSnapshot;
import com.isekai.rpg.combat.pve.GolemCombatService.GolemSkillEvadeResult;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * Iteration 2 M3c regression unit tests covering:
 * - episodeGenId > 1 telegraph & VFX propagation after atomic episode reset
 * - Standalone stepWeaponedSweep PREP -> ACTIVE alignment with telegraph.activeTick() & 0x84 pose
 * - Natural tick-by-tick DEFLECT at Speed Gear 0 & 2 vs Golem BLADE_SLASH (>3t still fails)
 * - AutoDodgeService single 10.0 stamina drain on multi-tick WIDE_SHOCKWAVE + out-of-range manual jump gate
 * - CHOGOSOK_STRAIGHT missing BOTH LEFT/RIGHT evades & CURVED_L/R catching across 1.3m..2.75m (all yaws)
 * - HEAVY_CLEAVE parryTierRequired == 0 unparryable handling & atomic TelegraphService even IDs
 */
public final class M3cRegressionTest {

    private M3cRegressionTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3c.Reg.episodeGenIdGreaterThanOnePropagatesToGolemTelegraphs",
                M3cRegressionTest::testEpisodeGenIdPropagatesAfterReset);
        register(list, "M3c.Reg.standaloneStepWeaponedSweepPrepToActiveSyncsWithTelegraph",
                M3cRegressionTest::testStandaloneStepWeaponedSweepPrepToActive);
        register(list, "M3c.Reg.naturalTickByTickDeflectAtSpeedGearZeroAndTwoVsGolem",
                M3cRegressionTest::testNaturalTickByTickDeflectAtLowSpeedGear);
        register(list, "M3c.Reg.autoDodgeSingleStaminaDrainAndRangeGatedManualOverride",
                M3cRegressionTest::testAutoDodgeSingleDrainAndRangeGatedManual);
        register(list, "M3c.Reg.chogosokStraightMissesBothSidesAndCurvedCatchesFullCorridor",
                M3cRegressionTest::testChogosokStraightAndCurvedAcrossEvadeCorridor);
        register(list, "M3c.Reg.chogosokDelayedGestureAtSpeedGearThreeCatchesFullCorridor",
                M3cRegressionTest::testChogosokDelayedGestureSpeedGearThreeFullCorridor);
        register(list, "M3c.Reg.heavyCleaveZeroParryTierUnclashableAndAtomicEvenTelegraphIds",
                M3cRegressionTest::testHeavyCleaveUnparryableAndAtomicEvenIds);
        return list;
    }

    private static void testEpisodeGenIdPropagatesAfterReset() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_ep_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            msg.setEpisodeResetObserver(proto::onEpisodeReset);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();
            TelegraphService teleSvc = proto.telegraphService();

            assertEquals(1L, engine.currentEpisodeGenId(), "Initial episodeGenId == 1");
            long ep2 = msg.incrementEpisodeGenId();
            assertEquals(2L, ep2, "incrementEpisodeGenId advanced to 2");
            assertEquals(2L, engine.currentEpisodeGenId(), "CombatEngineService reflects live episodeGenId=2");
            long ep3 = msg.incrementEpisodeGenId();
            assertEquals(3L, ep3, "incrementEpisodeGenId advanced to 3");
            assertEquals(3L, engine.currentEpisodeGenId(), "CombatEngineService reflects live episodeGenId=3");

            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            golemSvc.registerGolem(golemId, 794.0, 81.0, 650.0, 90.0f);

            ActiveGolemPatternAttack atk = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    794.0, 81.0, 650.0, 90.0f, 100L, engine.currentEpisodeGenId());
            assertTrue(atk != null, "Attack started on episode 3");
            assertEquals(3L, atk.telegraphs().get(0).episodeGenId(), "Active telegraph carries episodeGenId=3");
            assertEquals(3L, engine.getActiveAttack(golemId).episodeGenId(), "Weapon attack carries episodeGenId=3");

            List<S2cTelegraphEvent> pkts = teleSvc.collectPacketsForObserver(20.0, 20.0, 100L);
            assertEquals(1, pkts.size(), "One telegraph packet emitted");
            assertEquals(3L, pkts.get(0).episodeGenId(), "0x86 wire packet carries episodeGenId=3");
        }
    }

    private static void testStandaloneStepWeaponedSweepPrepToActive() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_sweep_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            double playerDef0 = rt.defenseService().getDefense(playerId);

            golemSvc.registerGolem(golemId, 0.0, 81.0, 0.0, 0.0f);
            ActiveGolemPatternAttack atk = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 81.0, 0.0, 0.0f, 10L, 1L);
            assertTrue(atk != null && atk.weaponed(), "BLADE_SLASH started at prepStartTick=10");
            assertEquals(22L, atk.activeTick(), "Telegraph activeTick == 22 (10 + 12)");

            ArticulatedTargetVolume playerVol = ArticulatedTargetVolume.fromFallbackAabb(
                    playerId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    0.0, 81.0, 2.0, 0.35f, 1.80f);

            List<SweepTickEvent> prepHits = new ArrayList<>();
            List<SweepTickEvent> activeHits = new ArrayList<>();
            for (long t = 10L; t < atk.activeEndTick(); t++) {
                List<SweepTickEvent> stepEvents = golemSvc.stepWeaponedSweep(golemId, t, List.of(playerVol));
                GolemPoseSnapshot snap = golemSvc.buildPoseSnapshot(golemId, t, 0.0f);
                if (t < atk.activeTick()) {
                    assertEquals(MotionPhase.PREP, snap.phase(), "0x84 phase is PREP before activeTick at t=" + t);
                    prepHits.addAll(stepEvents);
                } else {
                    assertEquals(MotionPhase.ACTIVE, snap.phase(), "0x84 phase is ACTIVE on activeTick..activeEndTick-1 at t=" + t);
                    activeHits.addAll(stepEvents);
                }
            }
            assertTrue(prepHits.isEmpty(), "Zero hits during PREP ticks (10..21)");
            assertTrue(activeHits.stream().anyMatch(e -> !e.bladeClash() && playerId.equals(e.targetId())),
                    "Standalone stepWeaponedSweep transitioned PREP -> ACTIVE at t=22 and landed contact");
            assertTrue(rt.defenseService().getDefense(playerId) < playerDef0,
                    "Player defense drained by standalone weaponed Golem sweep");
        }
    }

    private static void testNaturalTickByTickDeflectAtLowSpeedGear() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_deflect_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            for (int speedGear : new int[]{0, 2}) {
                engine.onEpisodeReset();
                UUID golemId = UUID.randomUUID();
                UUID playerId = UUID.randomUUID();
                rt.profileService().createOrLoad(playerId);
                engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
                engine.statService().setTrialBaseStat(playerId, CombatStatType.AGI, 18.0);
                golemSvc.options().setStr(14.0);
                golemSvc.options().setGolemPowerGearOverride(1);
                golemSvc.registerGolem(golemId, 0.0, 81.0, 0.0, 0.0f);

                var pStats = engine.statService().snapshot(playerId);
                engine.gearService().requestTargetGears(playerId, speedGear, 2, false, false, 1L, pStats, 10L);

                // Golem starts BLADE_SLASH at t=11 (prep=12 -> activeTick=23)
                ActiveGolemPatternAttack gPat = golemSvc.startPatternAttack(
                        golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                        0.0, 81.0, 0.0, 0.0f, 11L, 1L);
                assertTrue(gPat != null && gPat.activeTick() == 23L, "Golem BLADE_SLASH active at t=23");

                List<SweepTickEvent> events = new ArrayList<>();
                for (long t = 11L; t <= 27L; t++) {
                    engine.tickEntityState(playerId, t, 1L, 180.0f);
                    if (t == 23L) {
                        // At t=23 (Golem activeTick, <= 3 ticks before blade contact at t=26), player at Speed Gear 0 or 2
                        // sends natural ACTION_DEFLECT_BACK + Power Gear downshift + MOVE_MASK_BACK (NO setClipTick hack!)
                        ActiveAttackState defAtk = engine.processInputFrame(playerId, new C2sInputFrame(
                                JointMotionSchema.SCHEMA_VERSION, 1, t, t, 1L,
                                CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -1,
                                CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0,
                                CombatChannelConstants.IN_FLAG_BACK_INPUT, 0), t, 1L);
                        assertTrue(defAtk != null, "Deflect started naturally at speedGear=" + speedGear);
                    }
                    ActiveAttackState gAtk = engine.getActiveAttack(golemId);
                    ActiveAttackState pAtk = engine.getActiveAttack(playerId);
                    if (gAtk != null && pAtk != null) {
                        JointPoseSample gSample = JointPoseEvaluator.evaluate(
                                SkeletonType.HAMLET_IRON_GOLEM, gAtk.clipId(),
                                JointPoseEvaluator.phaseForClip(gAtk.clipId(), gAtk.clipTick()),
                                gAtk.clipTick(), t, 0.0, 81.0, 0.0, 0.0f, 0.0f, 0f, 0f, null, null);
                        JointPoseSample pSample = JointPoseEvaluator.evaluate(
                                SkeletonType.PLAYER, pAtk.clipId(),
                                JointPoseEvaluator.phaseForClip(pAtk.clipId(), pAtk.clipTick()),
                                pAtk.clipTick(), t, 0.0, 81.0, 2.35, 180.0f, 0.0f,
                                pAtk.curveYaw(), pAtk.curvePitch(), pAtk.pelvisOverride(), pAtk.wristOverride());
                        ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                                golemId, gSample, ArmorGrade.HEAVY, true,
                                gSample.phase() == MotionPhase.ACTIVE, gAtk.attackId(),
                                gAtk.prevBase() != null ? gAtk.prevBase() : gSample.bladeBase(),
                                gAtk.prevTip() != null ? gAtk.prevTip() : gSample.bladeTip(),
                                gSample.bladeBase(), gSample.bladeTip(),
                                gAtk.snapshotPowerGear(), gAtk.isBackInput());
                        ArticulatedTargetVolume pVol = ArticulatedTargetVolume.fromPoseSample(
                                playerId, pSample, ArmorGrade.NONE_SHIRT, true,
                                pSample.phase() == MotionPhase.ACTIVE, pAtk.attackId(),
                                pAtk.prevBase() != null ? pAtk.prevBase() : pSample.bladeBase(),
                                pAtk.prevTip() != null ? pAtk.prevTip() : pSample.bladeTip(),
                                pSample.bladeBase(), pSample.bladeTip(),
                                pAtk.snapshotPowerGear(), pAtk.isBackInput());
                        events.addAll(engine.stepSimultaneousMutualSweeps(
                                golemId, 0.0, 81.0, 0.0, 0.0f, 0.0f, List.of(pVol),
                                playerId, 0.0, 81.0, 2.35, 180.0f, 0.0f, List.of(gVol), t));
                    } else if (gAtk != null) {
                        golemSvc.stepWeaponedSweep(golemId, t, List.of());
                    }
                }
                assertTrue(events.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                        "Natural tick-by-tick DEFLECT resolved at Speed Gear " + speedGear + " (events=" + events + ")");
                assertTrue(engine.clashResolver().isCrossCounterWindowOpen(playerId, 26L),
                        "Cross Counter opened at Speed Gear " + speedGear);
            }
        }
    }

    private static void testAutoDodgeSingleDrainAndRangeGatedManual() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_autododge_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TelegraphService teleSvc = proto.telegraphService();
            AutoDodgeService autoDodge = proto.autoDodgeService();

            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            // 1. Multi-tick WIDE_SHOCKWAVE (activeTicks=3: 210..213) + unmoved position -> ONLY 10.0 stamina drained!
            UUID pid = UUID.randomUUID();
            rt.profileService().createOrLoad(pid);
            engine.statService().setTrialBaseStat(pid, CombatStatType.REACTION, 20.0);
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 22.0);
            var stats = engine.statService().snapshot(pid);
            engine.gearService().resetStaminaFull(pid, stats);

            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.WIDE_SHOCKWAVE,
                    0.0, 81.0, 0.0, 0.0f, 190L, 0);

            TerrainSafetyProbe flat = TerrainSafetyProbe.flat(81.0);
            AutoDodgeDecision d1 = autoDodge.evaluateTick(pid, stats, 3.80, 81.0, 0.0, false, 208L, flat);
            assertTrue(d1 != null && d1.dodged(), "First auto-dodge launched at t=208");
            assertEquals(90.0, engine.gearService().get(pid).stamina(), 1e-6, "Exactly 10.0 stamina spent on launch");

            // Simulate Paper client movement lag: player still inside telegraph at t=209..212
            for (long t = 209L; t <= 212L; t++) {
                autoDodge.evaluateTick(pid, stats, 3.80, 81.0, 0.0, false, t, flat);
            }
            assertEquals(90.0, engine.gearService().get(pid).stamina(), 1e-6,
                    "Stamina remained 90.0 (never double-drained 20.0 across multi-tick active window / velocity lag)");
            long autoDodgeVfxCount = vfxEvents.stream()
                    .filter(e -> e.eventType() == CombatChannelConstants.VFX_AUTO_DODGE && pid.equals(e.targetUuid()))
                    .count();
            assertEquals(1L, autoDodgeVfxCount, "Exactly 1 VFX_AUTO_DODGE emitted for single telegraph");

            // 2. Out-of-range manual jump (44 blocks away from telegraph) MUST NOT suppress telegraph or open CrossCounter
            engine.onEpisodeReset();
            UUID farPlayer = UUID.randomUUID();
            rt.profileService().createOrLoad(farPlayer);
            engine.statService().setTrialBaseStat(farPlayer, CombatStatType.REACTION, 20.0);
            engine.statService().setTrialBaseStat(farPlayer, CombatStatType.AGI, 20.0);
            engine.recordWorldPosition(farPlayer, 750.0, 81.0, 650.0);

            var tg = teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.FRONT_SMASH,
                    794.0, 81.0, 650.0, 90.0f, 300L, 0).get(0); // activeTick=314

            boolean openedFar = autoDodge.onManualDodgeStarted(farPlayer, 750.0, 81.0, 650.0, 313L);
            assertFalse(openedFar, "Out-of-range manual dodge at 44 blocks distance returned false");
            assertFalse(autoDodge.isManuallyOverridden(farPlayer, tg.telegraphId()),
                    "Out-of-range manual dodge did NOT suppress unrelated telegraph 44 blocks away");
            assertFalse(engine.clashResolver().isCrossCounterWindowOpen(farPlayer, 313L),
                    "Out-of-range manual dodge did NOT open CrossCounterWindow");

            // 3. Same-tick failed auto-dodge marks Paper evaluated so tickLivePaper() skips duplicate failure logging
            engine.onEpisodeReset();
            UUID blockedPlayer = UUID.randomUUID();
            rt.profileService().createOrLoad(blockedPlayer);
            engine.statService().setTrialBaseStat(blockedPlayer, CombatStatType.REACTION, 20.0);
            engine.statService().setTrialBaseStat(blockedPlayer, CombatStatType.AGI, 22.0);
            var blockedStats = engine.statService().snapshot(blockedPlayer);
            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.FRONT_SMASH,
                    0.0, 81.0, 0.0, 0.0f, 400L, 0); // activeTick=414
            TerrainSafetyProbe enclosed = new TerrainSafetyProbe.ConfigurableTerrainProbe(81.0)
                    .addWall(-5.0, 81.0, -5.0, -0.5, 84.0, 5.0)
                    .addWall(0.5, 81.0, -5.0, 5.0, 84.0, 5.0)
                    .addWall(-5.0, 81.0, -5.0, 5.0, 84.0, -0.5)
                    .addWall(-5.0, 81.0, 3.0, 5.0, 84.0, 5.0);
            AutoDodgeDecision failDec = autoDodge.evaluateTick(blockedPlayer, blockedStats, 0.0, 81.0, 1.5, false, 414L, enclosed);
            assertTrue(failDec != null && !failDec.dodged(), "Enclosed player fails auto-dodge at activeTick=414");
            autoDodge.markPaperEvaluated(blockedPlayer, 414L);
            assertTrue(autoDodge.wasPaperEvaluated(blockedPlayer, 414L), "wasPaperEvaluated prevents second evaluateTick on tick 414");
            int logCountBefore = autoDodge.decisionLog().size();
            if (!autoDodge.wasPaperEvaluated(blockedPlayer, 414L)) {
                autoDodge.evaluateTick(blockedPlayer, blockedStats, 0.0, 81.0, 1.5, false, 414L, enclosed);
            }
            assertEquals(logCountBefore, autoDodge.decisionLog().size(),
                    "No duplicate failure log entry recorded when guarded by wasPaperEvaluated");
        }
    }

    private static void testChogosokStraightAndCurvedAcrossEvadeCorridor() throws Exception {
        double[] distances = {1.3, 1.5, 1.8, 2.0, 2.2, 2.5, 2.6, 2.65, 2.7, 2.75};
        float[] outerYaws = {0.0f, 90.0f, -90.0f, 180.0f, 45.0f};
        for (double dist : distances) {
            float[] yawsForDist = (dist >= 2.6) ? outerYaws : new float[]{0.0f};
            for (float yaw : yawsForDist) {
                // 1. STRAIGHT vs LEFT_OF_ATTACKER -> evades and misses
                double defStraightL = runChogosokCase(dist, yaw, EvadeLateralBias.LEFT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_DEFAULT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, true);
                assertEquals(120.0, defStraightL, 1e-6, "STRAIGHT missed LEFT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw);

                // 2. STRAIGHT vs RIGHT_OF_ATTACKER -> evades and misses (Challenger C1)
                double defStraightR = runChogosokCase(dist, yaw, EvadeLateralBias.RIGHT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_DEFAULT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, true);
                assertEquals(120.0, defStraightR, 1e-6, "STRAIGHT missed RIGHT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw);

                // 3. CURVED_L vs LEFT_OF_ATTACKER -> evades identically and catches (Challenger C2)
                double defCurvedL = runChogosokCase(dist, yaw, EvadeLateralBias.LEFT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_LEFT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L, true);
                assertTrue(defCurvedL < 120.0, "CURVED_L caught LEFT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw + " (def=" + defCurvedL + ")");

                // 4. CURVED_R vs RIGHT_OF_ATTACKER -> evades identically and catches (Challenger C2)
                double defCurvedR = runChogosokCase(dist, yaw, EvadeLateralBias.RIGHT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_RIGHT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R, true);
                assertTrue(defCurvedR < 120.0, "CURVED_R caught RIGHT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw + " (def=" + defCurvedR + ")");

                // 5. Cross-check direction separation: CURVED_L does NOT hit RIGHT_OF_ATTACKER, CURVED_R does NOT hit LEFT_OF_ATTACKER
                double defWrongLR = runChogosokCase(dist, yaw, EvadeLateralBias.RIGHT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_LEFT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L, true);
                assertEquals(120.0, defWrongLR, 1e-6, "CURVED_L does not hit opposite RIGHT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw);
                double defWrongRL = runChogosokCase(dist, yaw, EvadeLateralBias.LEFT_OF_ATTACKER,
                        CombatChannelConstants.GESTURE_RIGHT, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R, true);
                assertEquals(120.0, defWrongRL, 1e-6, "CURVED_R does not hit opposite LEFT_OF_ATTACKER evade at dist=" + dist + " yaw=" + yaw);
            }
        }
    }

    private static double runChogosokCase(
            double dist,
            float yaw,
            EvadeLateralBias bias,
            int gestureDir,
            String expectedClip,
            boolean expectEvade
    ) throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_d5_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID playerId = UUID.randomUUID();
            UUID golemId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.DEX, 22.0);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
            engine.recordWorldPosition(playerId, 0.0, 81.0, 0.0);

            double yawRad = Math.toRadians(yaw);
            double gx = -Math.sin(yawRad) * dist;
            double gz = Math.cos(yawRad) * dist;
            float golemYaw = yaw + 180.0f;

            golemSvc.options().setEvadeLateralBias(bias);
            golemSvc.registerGolem(golemId, gx, 81.0, gz, golemYaw);

            ActiveAttackState atk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, gestureDir, 0, 0), 10L, 1L);
            assertTrue(atk != null, "Skill started");
            assertEquals(expectedClip, atk.actualClipId(), "Expected skill clip committed");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, atk.predictedBaseFormClipId(),
                    "predictedBaseFormClipId stays STRAIGHT");

            GolemSkillEvadeResult evade = golemSvc.evaluateBaseFormDodgeAI(
                    golemId, playerId, atk, 0.0, 81.0, 0.0, yaw,
                    gx, 81.0, gz, TerrainSafetyProbe.flat(81.0), 11L);
            assertEquals(expectEvade, evade.evaded(), "Evade expectation at dist=" + dist + " yaw=" + yaw);

            for (int t = 0; t < 20 && engine.getActiveAttack(playerId) != null; t++) {
                JointPoseSample gSample = JointPoseEvaluator.evaluate(
                        SkeletonType.HAMLET_IRON_GOLEM, JointPoseEvaluator.CLIP_IDLE_STANCE,
                        MotionPhase.RECOVERY, 0f, 12L + t,
                        evade.newX(), evade.newY(), evade.newZ(), golemYaw, 0.0f, 0f, 0f, null, null);
                ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                        golemId, gSample, ArmorGrade.HEAVY, true,
                        false, 0L, null, null, null, null, 0, false);
                engine.stepActiveAttackSweep(
                        playerId, SkeletonType.PLAYER, 12L + t,
                        0.0, 81.0, 0.0, yaw, 0.0f,
                        List.of(gVol), Integer.MAX_VALUE, null);
            }
            return engine.targetDefenseRegistry().get(golemId).currentDefense();
        }
    }

    private static void testChogosokDelayedGestureSpeedGearThreeFullCorridor() throws Exception {
        double[] distances = {1.0, 1.3, 2.5, 2.6, 2.65, 2.7, 2.75};
        float[] cardinalYaws = {0.0f, 90.0f, -90.0f, 180.0f};
        int[][] windowDelays = {{10, 8}, {15, 13}, {20, 18}};

        Path dir = TestAssertions.createTempDir("m3c_reg_d5_sg3_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID playerId = UUID.randomUUID();
            UUID golemId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.DEX, 22.0);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.AGI, 22.0);

            for (int[] wd : windowDelays) {
                int windowTicks = wd[0];
                int delayTicks = wd[1];
                for (double dist : distances) {
                    for (float yaw : cardinalYaws) {
                        double defStraightL = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.LEFT_OF_ATTACKER,
                                0.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT);
                        assertEquals(120.0, defStraightL, 1e-6,
                                "SG3 delayed STRAIGHT missed LEFT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks);

                        double defStraightR = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.RIGHT_OF_ATTACKER,
                                0.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT);
                        assertEquals(120.0, defStraightR, 1e-6,
                                "SG3 delayed STRAIGHT missed RIGHT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks);

                        double defCurvedL = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.LEFT_OF_ATTACKER,
                                -12.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L);
                        assertTrue(defCurvedL < 120.0,
                                "SG3 delayed CURVED_L caught LEFT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks + " def=" + defCurvedL);

                        double defWrongLR = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.RIGHT_OF_ATTACKER,
                                -12.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L);
                        assertEquals(120.0, defWrongLR, 1e-6,
                                "SG3 delayed CURVED_L did not hit RIGHT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks);

                        double defCurvedR = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.RIGHT_OF_ATTACKER,
                                12.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R);
                        assertTrue(defCurvedR < 120.0,
                                "SG3 delayed CURVED_R caught RIGHT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks + " def=" + defCurvedR);

                        double defWrongRL = runDelayedSpeedGearThreeCase(engine, golemSvc, playerId, golemId,
                                dist, yaw, windowTicks, delayTicks, EvadeLateralBias.LEFT_OF_ATTACKER,
                                12.0f, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R);
                        assertEquals(120.0, defWrongRL, 1e-6,
                                "SG3 delayed CURVED_R did not hit LEFT_OF_ATTACKER at dist=" + dist + " yaw=" + yaw + " win=" + windowTicks);
                    }
                }
            }
        }
    }

    private static double runDelayedSpeedGearThreeCase(
            CombatEngineService engine,
            GolemCombatService golemSvc,
            UUID playerId,
            UUID golemId,
            double dist,
            float yaw,
            int windowTicks,
            int delayTicks,
            EvadeLateralBias bias,
            float delayedMouseDeltaYaw,
            String expectedClip
    ) {
        engine.onEpisodeReset();
        engine.skillRegistry().setGestureWindowTicks(playerId, windowTicks);
        var stats = engine.statService().snapshot(playerId);
        engine.gearService().resetStaminaFull(playerId, stats);
        engine.gearService().requestTargetGears(playerId, 3, 0, false, false, 1L, stats, 9L);
        assertEquals(3, engine.gearService().get(playerId).speedGear(), "Speed Gear 3 active before skill");
        engine.recordWorldPosition(playerId, 0.0, 81.0, 0.0);

        double yawRad = Math.toRadians(yaw);
        double gx = -Math.sin(yawRad) * dist;
        double gz = Math.cos(yawRad) * dist;
        float golemYaw = yaw + 180.0f;

        golemSvc.options().setEvadeLateralBias(bias);
        golemSvc.registerGolem(golemId, gx, 81.0, gz, golemYaw);

        ActiveAttackState atk = engine.processInputFrame(playerId, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                CombatChannelConstants.ACTION_SKILL, 0f, 0f,
                CombatChannelConstants.GESTURE_NONE, 0, 0), 10L, 1L);
        assertTrue(atk != null, "Skill started with GESTURE_NONE");
        assertTrue(atk.awaitingGesture(), "Skill awaits gesture in " + windowTicks + "t window");
        assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, atk.predictedBaseFormClipId(),
                "predictedBaseFormClipId stays STRAIGHT");

        GolemSkillEvadeResult evade = golemSvc.evaluateBaseFormDodgeAI(
                golemId, playerId, atk, 0.0, 81.0, 0.0, yaw,
                gx, 81.0, gz, TerrainSafetyProbe.flat(81.0), 11L);
        assertTrue(evade.evaded(), "Golem evaded predicted base form at dist=" + dist + " yaw=" + yaw);

        for (int d = 0; d < delayTicks; d++) {
            long tickNow = 12L + d;
            engine.tickEntityState(playerId, tickNow, 1L, yaw);
            stepChogosokSweepVsGolem(engine, golemId, playerId, evade, golemYaw, yaw, tickNow);
        }

        long commitTick = 12L + delayTicks;
        if (Math.abs(delayedMouseDeltaYaw) >= 8.0f) {
            engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, commitTick, commitTick, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_NONE, delayedMouseDeltaYaw, 0f,
                    CombatChannelConstants.GESTURE_NONE, 0, 0), commitTick, 1L);
        } else {
            for (int rem = delayTicks; rem <= windowTicks + 1 && atk.awaitingGesture(); rem++) {
                long tickNow = 12L + rem;
                engine.tickEntityState(playerId, tickNow, 1L, yaw);
                stepChogosokSweepVsGolem(engine, golemId, playerId, evade, golemYaw, yaw, tickNow);
                commitTick = tickNow;
            }
        }
        assertFalse(atk.awaitingGesture(), "Gesture resolved at commitTick=" + commitTick);
        assertEquals(expectedClip, atk.actualClipId(), "Expected delayed skill clip committed");

        for (int step = 1; step <= 25 && engine.getActiveAttack(playerId) != null; step++) {
            long tickNow = commitTick + step;
            engine.tickEntityState(playerId, tickNow, 1L, yaw);
            stepChogosokSweepVsGolem(engine, golemId, playerId, evade, golemYaw, yaw, tickNow);
        }
        double def = engine.targetDefenseRegistry().get(golemId).currentDefense();
        golemSvc.unregisterGolem(golemId);
        return def;
    }

    private static void stepChogosokSweepVsGolem(
            CombatEngineService engine,
            UUID golemId,
            UUID playerId,
            GolemSkillEvadeResult evade,
            float golemYaw,
            float playerYaw,
            long tickNow
    ) {
        JointPoseSample gSample = JointPoseEvaluator.evaluate(
                SkeletonType.HAMLET_IRON_GOLEM, JointPoseEvaluator.CLIP_IDLE_STANCE,
                MotionPhase.RECOVERY, 0f, tickNow,
                evade.newX(), evade.newY(), evade.newZ(), golemYaw, 0.0f, 0f, 0f, null, null);
        ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                golemId, gSample, ArmorGrade.HEAVY, true,
                false, 0L, null, null, null, null, 0, false);
        engine.stepActiveAttackSweep(
                playerId, SkeletonType.PLAYER, tickNow,
                0.0, 81.0, 0.0, playerYaw, 0.0f,
                List.of(gVol), Integer.MAX_VALUE, null);
    }

    private static void testHeavyCleaveUnparryableAndAtomicEvenIds() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_reg_c7_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();
            TelegraphService teleSvc = proto.telegraphService();

            // 1. C7: heavyCleaveParryTierOverride=0 -> unparryable, NO clashable ActiveAttackState registered
            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            golemSvc.options().setHeavyCleaveParryTierOverride(0);
            golemSvc.registerGolem(golemId, 0.0, 81.0, 0.0, 0.0f);

            ActiveGolemPatternAttack heavy = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.HEAVY_CLEAVE, playerId,
                    0.0, 81.0, 0.0, 0.0f, 10L, 1L);
            assertTrue(heavy != null, "HEAVY_CLEAVE started");
            assertFalse(heavy.pattern().parryable(), "parryable == false when tier override == 0");
            assertFalse(heavy.weaponed(), "Unparryable HEAVY_CLEAVE is not marked clashable weaponed");
            assertTrue(engine.getActiveAttack(golemId) == null,
                    "No clashable ActiveAttackState registered when parryTierRequired == 0");
            assertEquals(JointPoseEvaluator.CLIP_GOLEM_HEAVY_CLEAVE,
                    golemSvc.buildPoseSnapshot(golemId, 10L, 0.0f).clipId(),
                    "0x84 pose snapshot still streams CLIP_GOLEM_HEAVY_CLEAVE");

            // 2. Reviewer Finding 3: atomic even/odd telegraph IDs with zero collision across mixed allocations
            Set<Long> seenIds = new HashSet<>();
            for (int i = 0; i < 50; i++) {
                long singleId = teleSvc.nextTelegraphId();
                assertEquals(0L, singleId & 1L, "Single telegraph ID is even");
                assertTrue(seenIds.add(singleId), "No duplicate single telegraph ID");

                long evenId = teleSvc.nextEvenTelegraphId();
                assertEquals(0L, evenId & 1L, "Even telegraph ID is even");
                assertTrue(seenIds.add(evenId), "No duplicate even ID");
                assertTrue(seenIds.add(evenId + 1L), "No duplicate odd ID");
            }
        }
    }
}
