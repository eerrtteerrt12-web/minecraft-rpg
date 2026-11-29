package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentState;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ReactivePolicy;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ScriptedStep;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.WorldDoomCounterService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3d Unit Tests covering E1 (Humanoid PvP Opponents) & E2 (PvP Circles, Frozen engagementAgi,
 * 4t/1t updates, Late Joiners, Ambush origAgi + Reaction Auto-Dodge, Extreme-AGI Dodge).
 */
public final class M3dHumanoidPvpAndCircleTest {

    private M3dHumanoidPvpAndCircleTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3d.E1.humanoidOpponentSpawnsZeroProfileYamlAndZeroDoomDrift",
                M3dHumanoidPvpAndCircleTest::testZeroProfileYamlAndZeroDoomDrift);
        register(list, "M3d.E1.scriptedSingleShotAndRepeatableSequencesThroughCombatPipeline",
                M3dHumanoidPvpAndCircleTest::testScriptedSequencesThroughCombatPipeline);
        register(list, "M3d.E1.playerVsHumanoidClashDeflectMutualHitAndCriticalStagger",
                M3dHumanoidPvpAndCircleTest::testPlayerVsHumanoidClashDeflectAndStagger);
        register(list, "M3d.E2.circleCreatedOnFirstHitUsingOrigAgiThenFrozenEngagementAgiApplied",
                M3dHumanoidPvpAndCircleTest::testCircleCreationOrigAgiAndFrozenEngagementAgi);
        register(list, "M3d.E2.fourTickGeometryScalingAndOneTickJoinLeaveWithFrozenBaseline",
                M3dHumanoidPvpAndCircleTest::testFourTickGeometryAndOneTickJoinLeave);
        register(list, "M3d.E2.ambushOrigAgiAndReactionAutoDodgeWithoutTelegraphs",
                M3dHumanoidPvpAndCircleTest::testAmbushAndExtremeAgiAutoDodge);
        register(list, "M3d.E1.spawnHeadlessImmediateActiveCombatantJoinWithoutExtraRecordPos",
                M3dHumanoidPvpAndCircleTest::testSpawnHeadlessImmediateJoinWithoutExtraRecordPos);
        register(list, "M3d.E2.ambushAutoDodgeDedupSingleTenStaminaAcrossMultiTickSlash",
                M3dHumanoidPvpAndCircleTest::testAmbushAutoDodgeSingleStaminaDedupAcrossMultiTickSlash);
        return list;
    }

    private static void testZeroProfileYamlAndZeroDoomDrift() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e1_zero_yaml_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID botPrimary = UUID.randomUUID();
            UUID botThird = UUID.randomUUID();
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(botPrimary, 810.0, 81.0, 650.0, 180f));
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botThird, "THIRD_PARTY", "3자", 812.0, 81.0, 650.0, 90f, 0f,
                    new NpcCombatStats(12, 16, 10, 10, 12, 10, 12, 10),
                    ArmorGrade.NONE_SHIRT, false, 0.0, 0.0, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            assertTrue(oppSvc.hasOpponent(botPrimary), "Primary bot registered");
            assertTrue(oppSvc.hasOpponent(botThird), "Third-party bot registered");
            assertFalse(rt.profileService().hasPersistedProfile(botPrimary), "No persisted profile for primary bot");
            assertFalse(Files.exists(dir.resolve("players").resolve(botPrimary + ".yml")),
                    "Zero players/<bot-uuid>.yml for primary bot");
            assertFalse(Files.exists(dir.resolve("players").resolve(botThird + ".yml")),
                    "Zero players/<bot-uuid>.yml for third-party bot");

            WorldDoomCounterService doom = (WorldDoomCounterService) rt.entityIntelligenceService();
            long doomBefore = doom.getCounterSnapshot().sentientDeaths();
            assertFalse(doom.isSentient(HumanoidPvpOpponentService.ENTITY_KEY_HUMANOID_OPPONENT),
                    "TRIAL_HUMANOID_OPPONENT is explicitly non-sentient");
            doom.recordEntityDeath(HumanoidPvpOpponentService.ENTITY_KEY_HUMANOID_OPPONENT);
            assertEquals(doomBefore, doom.getCounterSnapshot().sentientDeaths(), "Zero sentient death drift on bot kill");

            // Non-player HP sink updates HP & lethal accurately
            var hit1 = proto.engine().damageRouter().applyDedicatedHit(
                    UUID.randomUUID(), botThird, 12.0,
                    com.isekai.rpg.defense.HitLocation.TORSO, ArmorGrade.NONE_SHIRT, false, 0.0, null);
            assertFalse(hit1.lethal(), "12 damage on 20 HP soft bot is not lethal");
            assertEquals(8.0, oppSvc.getHp(botThird), 0.01, "Bot HP dropped from 20 to 8");
            var hit2 = proto.engine().damageRouter().applyDedicatedHit(
                    UUID.randomUUID(), botThird, 10.0,
                    com.isekai.rpg.defense.HitLocation.TORSO, ArmorGrade.NONE_SHIRT, false, 0.0, null);
            assertTrue(hit2.lethal(), "Overflow HP damage marks bot lethal");
            assertFalse(oppSvc.isOpponentAlive(botThird), "Bot marked dead");
        }
    }

    private static void testScriptedSequencesThroughCombatPipeline() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e1_script_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            engine.recordWorldPosition(playerId, 809.75, 81.0, 651.4);

            UUID botId = UUID.randomUUID();
            HumanoidOpponentState bot = oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botId, "PRIMARY", "대련", 810.0, 81.0, 650.0, 0f, 0f,
                    new NpcCombatStats(16, 22, 10, 20, 16, 12, 12, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            // Single-shot sequence: set gears (2,1) -> fast thrust -> wait -> repeatable slashes
            oppSvc.setScriptedSequence(botId, List.of(
                    ScriptedStep.setGears(2, 1),
                    ScriptedStep.fastThrust(0),
                    ScriptedStep.waitTicks(12)
            ), false);

            long tick = 1L;
            boolean sawThrustAttack = false;
            boolean sawHitOnPlayer = false;
            double defBefore = rt.defenseService().getDefense(playerId);
            for (int i = 0; i < 16; i++, tick++) {
                engine.tickEntityState(playerId, tick, 1L, 180f);
                List<ArticulatedTargetVolume> playerTarget = List.of(oppSvc.buildArticulatedTarget(
                        playerId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true, 809.75, 81.0, 651.4, 180f, 0f, tick
                ));
                List<SweepTickEvent> evs = oppSvc.tickAll(tick, 1L, Map.of(botId, playerTarget));
                ActiveAttackState botAtk = engine.getActiveAttack(botId);
                if (botAtk != null && botAtk.isFastThrust()) {
                    sawThrustAttack = true;
                }
                for (SweepTickEvent ev : evs) {
                    if (!ev.bladeClash() && playerId.equals(ev.targetId())) {
                        sawHitOnPlayer = true;
                    }
                }
            }
            assertTrue(sawThrustAttack, "Bot executed real fast thrust via CombatEngineService");
            assertTrue(sawHitOnPlayer, "Bot fast thrust swept and hit player via BladeSweepEngine");
            assertTrue(rt.defenseService().getDefense(playerId) < defBefore, "Player defense reduced via UnifiedDefenseService");

            // Repeatable slash loop
            oppSvc.setScriptedSequence(botId, List.of(
                    ScriptedStep.slash(0, 0f, 0f),
                    ScriptedStep.waitTicks(14)
            ), true);
            int attackStarts = 0;
            long prevAtkId = -1L;
            for (int i = 0; i < 32; i++, tick++) {
                oppSvc.tickAll(tick, 1L, Map.of());
                ActiveAttackState atk = engine.getActiveAttack(botId);
                if (atk != null && atk.attackId() != prevAtkId) {
                    prevAtkId = atk.attackId();
                    attackStarts++;
                }
            }
            assertTrue(attackStarts >= 2, "Repeatable sequence re-triggers attack cycle (starts=" + attackStarts + ")");
        }
    }

    private static void testPlayerVsHumanoidClashDeflectAndStagger() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e1_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 18.0);
            engine.recordWorldPosition(playerId, 810.0, 81.0, 650.0);

            UUID botId = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botId, "PRIMARY", "방어봇", 810.0, 81.0, 652.05, 180f, 0f,
                    new NpcCombatStats(10, 12, 10, 12, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            // Bot raises power gear to 1 (STR=10 cap) then executes DEFLECT_BACK (downshift 1->0 + back) vs player power slash
            long tick = 10L;
            oppSvc.setScriptedSequence(botId, List.of(
                    ScriptedStep.setGears(0, 1),
                    ScriptedStep.waitTicks(4),
                    ScriptedStep.deflectBack(0)
            ), false);
            oppSvc.tickInputsAndMovementOnly(tick, 1L); // tick 10: bot sets power gear 1
            engine.processInputFrame(playerId, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 2, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            engine.tickEntityState(playerId, tick, 1L, 0f);
            tick++;

            boolean sawDeflect = false;
            for (int i = 0; i < 14; i++, tick++) {
                oppSvc.tickInputsAndMovementOnly(tick, 1L);
                engine.tickEntityState(playerId, tick, 1L, 0f);
                var tForP = List.of(oppSvc.buildArticulatedTarget(
                        botId, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.LIGHT, true, 810.0, 81.0, 652.05, 180f, 0f, tick));
                var tForB = List.of(oppSvc.buildArticulatedTarget(
                        playerId, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true, 810.0, 81.0, 650.0, 0f, 0f, tick));
                List<SweepTickEvent> evs = engine.stepSimultaneousMutualSweeps(
                        playerId, 810.0, 81.0, 650.0, 0f, 0f, tForP,
                        botId, 810.0, 81.0, 652.05, 180f, 0f, tForB,
                        tick
                );
                for (SweepTickEvent ev : evs) {
                    if (ev.bladeClash() && ev.clashOutcome() != null && "DEFLECT".equals(ev.clashOutcome().clashTypeTag())) {
                        sawDeflect = true;
                    }
                }
                if (sawDeflect) {
                    break;
                }
            }
            assertTrue(sawDeflect, "Bot DEFLECT_BACK deflected player's stronger slash via BladeClashResolver");
            assertTrue(engine.clashResolver().isCrossCounterWindowOpen(botId, tick),
                    "Bot opened 6-tick Cross Counter window after deflect");
            assertTrue(engine.getDeflectedRecoveryTicks(playerId) > 0,
                    "Player entered deflected recovery after bot deflect");
        }
    }

    private static void testCircleCreationOrigAgiAndFrozenEngagementAgi() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e2_circle_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID playerA = UUID.randomUUID();
            rt.profileService().createOrLoad(playerA);
            engine.statService().setTrialBaseStat(playerA, CombatStatType.AGI, 30.0);
            engine.statService().setTrialBaseStat(playerA, CombatStatType.VIT, 30.0);
            engine.recordWorldPosition(playerA, 810.0, 81.0, 650.0);
            circleSvc.recordCombatantPosition(playerA, 810.0, 81.0, 650.0);

            UUID botD = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botD, "PRIMARY", "상대D", 810.0, 81.0, 651.4, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 30, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            // Before 1st hit: NO circle, both use origAgi (30.0 and 10.0)
            assertEquals(0L, circleSvc.activeOrPausedCircleIdFor(playerA), "No circle before 1st PvP hit");
            assertEquals(30.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001, "Pre-hit uses origAgi=30");
            assertEquals(10.0, engine.statService().snapshot(botD).effectiveCombatAgi(), 0.001, "Pre-hit uses origAgi=10");

            // Track effective AGI observed inside HitResolutionHook during the 1st hit
            final double[] firstHitObservedAttackerAgi = {-1.0};
            var delegateHook = engine.activeHitResolutionHook();
            engine.setHitResolutionHookOverride(ctx -> {
                if (firstHitObservedAttackerAgi[0] < 0) {
                    firstHitObservedAttackerAgi[0] = engine.statService().snapshot(ctx.attackerId()).effectiveCombatAgi();
                }
                return delegateHook.resolveBodyHit(ctx);
            });

            long tick = 20L;
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);

            boolean landed = false;
            for (int i = 0; i < 14 && !landed; i++, tick++) {
                engine.tickEntityState(playerA, tick, 1L, 0f);
                List<SweepTickEvent> evs = engine.stepActiveAttackSweep(
                        playerA, tick, 810.0, 81.0, 650.0, 0f, 0f,
                        oppSvc.buildHeadlessTargetsFor(playerA, tick), Integer.MAX_VALUE, null
                );
                for (SweepTickEvent ev : evs) {
                    if (!ev.bladeClash() && ev.bodyOutcome() != null) {
                        landed = true;
                    }
                }
            }
            assertTrue(landed, "1st PvP hit landed");
            assertEquals(30.0, firstHitObservedAttackerAgi[0], 0.001,
                    "1st hit itself MUST use pre-adjustment origAgi=30.0");

            // Immediately after 1st hit: circle created, A0=(30+10)/2=20, B=12, ratio=0.5 -> A=17, D=7
            PvpCircleState circle = circleSvc.getActiveCircleFor(playerA);
            assertTrue(circle != null, "PvP circle created immediately after 1st hit");
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circle.state(), "Circle is CIRCLE_ACTIVE");
            assertEquals(20.0, circle.frozenA0(), 0.001, "A0 frozen at 20.0");
            assertEquals(12.0, circle.frozenB(), 0.001, "Baseline B frozen at 12.0");
            assertEquals(17.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "A engagementAgi frozen at 12 + 0.5*(30-20) = 17.0");
            assertEquals(7.0, engine.statService().snapshot(botD).effectiveCombatAgi(), 0.001,
                    "D engagementAgi frozen at 12 + 0.5*(10-20) = 7.0");

            // Gear ups/downs, dash gear drop, and stamina exhaustion MUST NOT mutate frozen engagementAgi
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 2, tick, tick, 1L, 0, 0, 0, 2, 0, 0, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            tick++;
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 3, tick, tick, 1L, CombatChannelConstants.MOVE_MASK_FORWARD, CombatChannelConstants.DASH_FORWARD,
                    0, 0, 0, 0, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            engine.tickEntityState(playerA, tick, 1L, 0f);
            // Wait out dash lock, then exhaust stamina via gear maintenance drain -> tier-0 lock
            for (int i = 0; i < 10; i++) {
                tick++;
                engine.tickEntityState(playerA, tick, 1L, 0f);
            }
            tick++;
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 4, tick, tick, 1L, 0, 0, 0, 2, 0, 0, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            engine.gearService().getOrCreate(playerA, engine.statService().snapshot(playerA)).setStamina(0.05);
            tick++;
            engine.tickEntityState(playerA, tick, 1L, 0f);
            assertTrue(engine.gearService().get(playerA).zeroStaminaLocked(), "Stamina exhausted -> tier-0 lock");
            assertEquals(17.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Gear changes and stamina exhaustion MUST NOT mutate frozen engagementAgi");

            // Adjustable baseline B for new engagements
            circleSvc.config().setTargetBaselineAgi(14.0);
            assertEquals(12.0, circle.frozenB(), 0.001, "Existing circle keeps frozen B=12.0");
            assertEquals(17.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Existing circle keeps frozen engagementAgi=17.0");
        }
    }

    private static void testFourTickGeometryAndOneTickJoinLeave() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e2_4t_1t_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID playerA = UUID.randomUUID();
            rt.profileService().createOrLoad(playerA);
            engine.statService().setTrialBaseStat(playerA, CombatStatType.AGI, 26.0);
            circleSvc.recordCombatantPosition(playerA, 810.0, 81.0, 650.0);

            UUID botB = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botB, "PRIMARY", "B", 812.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 14, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            long t0 = 100L;
            PvpCircleState circle = circleSvc.onPvpHitLanded(playerA, botB, t0, 1L);
            assertTrue(circle != null, "Circle created at t=100");
            double rInit = circle.radius();
            double cxInit = circle.centerX();
            // A0 = (26+14)/2 = 20, B = 12, A=15, B=9
            assertEquals(15.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001, "A=15");
            assertEquals(9.0, engine.statService().snapshot(botB).effectiveCombatAgi(), 0.001, "B=9");

            // Spawn 3rd party outside initially, then step inside on t=101 (1-tick join check)
            UUID botC = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botC, "THIRD_PARTY", "C", 825.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 22, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));
            circleSvc.tick(101L, 1L);
            assertFalse(circle.hasParticipant(botC), "Outside C does not join");

            // Move C inside radius on t=102 -> joins on 1-tick check!
            oppSvc.getOpponent(botC).setPosition(811.0, 81.0, 650.0);
            circleSvc.recordCombatantPosition(botC, 811.0, 81.0, 650.0);
            circleSvc.tick(102L, 1L);
            assertTrue(circle.hasParticipant(botC), "Inside C joins immediately on 1-tick check at t=102");
            // Late joiner uses FROZEN A0=20, B=12 -> 12 + 0.5*(22-20) = 13.0; existing members unchanged
            assertEquals(13.0, engine.statService().snapshot(botC).effectiveCombatAgi(), 0.001,
                    "Late joiner uses frozen A0=20, B=12");
            assertEquals(15.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Existing member A engagementAgi unchanged");
            assertEquals(9.0, engine.statService().snapshot(botB).effectiveCombatAgi(), 0.001,
                    "Existing member B engagementAgi unchanged");

            // Geometry does NOT update on t=102 or t=103, DOES update on t=104 (createdTick + 4)
            assertEquals(rInit, circle.radius(), 0.001, "Radius not yet updated before 4t mark (t=102)");
            circleSvc.tick(103L, 1L);
            assertEquals(rInit, circle.radius(), 0.001, "Radius not yet updated at t=103");
            circleSvc.tick(104L, 1L);
            assertTrue(circle.radius() > rInit, "Radius increased at 4-tick cadence (t=104) with 3 participants + higher AGI");

            // C leaves radius on t=105 -> leaves immediately on 1-tick check & clears engagementAgi override
            oppSvc.getOpponent(botC).setPosition(835.0, 81.0, 650.0);
            circleSvc.recordCombatantPosition(botC, 835.0, 81.0, 650.0);
            circleSvc.tick(105L, 1L);
            assertFalse(circle.hasParticipant(botC), "C leaves immediately on 1-tick check");
            assertEquals(22.0, engine.statService().snapshot(botC).effectiveCombatAgi(), 0.001,
                    "C engagementAgi restored to origAgi after leaving circle");
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circle.state(),
                    "Circle remains active with 2 participants (A, B)");
        }
    }

    private static void testAmbushAndExtremeAgiAutoDodge() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e2_ambush_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            UUID ambusher = UUID.randomUUID();
            rt.profileService().createOrLoad(ambusher);
            engine.statService().setTrialBaseStat(ambusher, CombatStatType.AGI, 10.0);
            engine.recordWorldPosition(ambusher, 810.0, 81.0, 650.0);
            circleSvc.recordCombatantPosition(ambusher, 810.0, 81.0, 650.0);

            // High-Reaction defender (Reaction = 22.0 vs Ambusher origAgi = 10.0 -> diff 12 >= 6.0)
            UUID defender = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    defender, "PRIMARY", "고반응방어자", 810.0, 81.0, 651.4, 180f, 0f,
                    new NpcCombatStats(10, 12, 10, 20, 10, 10, 22.0, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            long tick = 50L;
            engine.processInputFrame(ambusher, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);

            for (int i = 0; i < 16; i++, tick++) {
                engine.tickEntityState(ambusher, tick, 1L, 0f);
                oppSvc.tickAll(tick, 1L, Map.of());
                engine.stepActiveAttackSweep(
                        ambusher, tick, 810.0, 81.0, 650.0, 0f, 0f,
                        oppSvc.buildHeadlessTargetsFor(ambusher, tick), Integer.MAX_VALUE, null
                );
            }

            assertEquals(0L, circleSvc.activeOrPausedCircleIdFor(ambusher),
                    "Ambush dodged -> NO PvP circle created");
            assertEquals(50.0, engine.targetDefenseRegistry().get(defender).currentDefense(), 0.001,
                    "High-Reaction defender took zero damage on dodged ambush");
            assertTrue(vfxEvents.stream().anyMatch(v -> v.eventType() == CombatChannelConstants.VFX_AUTO_DODGE),
                    "0x88 VFX_AUTO_DODGE emitted on ambush auto-dodge");
            assertTrue(engine.telegraphService().collectPacketsForObserver(25.0, 25.0, tick).isEmpty(),
                    "Zero 0x86 telegraphs emitted for PvP ambush");

            // Extreme-AGI gap instant blade dodge inside an existing circle
            UUID fastDef = UUID.randomUUID();
            rt.profileService().createOrLoad(fastDef);
            engine.statService().setTrialBaseStat(fastDef, CombatStatType.AGI, 30.0);
            engine.statService().setTrialBaseStat(fastDef, CombatStatType.VIT, 30.0);
            circleSvc.recordCombatantPosition(fastDef, 810.0, 81.0, 651.4);
            // Force a circle where A=10, fastDef=30 -> gap=20 >= 18 on origAgi
            PvpCircleState c = circleSvc.onPvpHitLanded(ambusher, fastDef, tick, 1L);
            assertTrue(c != null, "Circle created for extreme AGI test");

            vfxEvents.clear();
            tick++;
            ActiveAttackState atk2 = engine.processInputFrame(ambusher, new C2sInputFrame(
                    1, 2, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            assertTrue(atk2 != null, "Ambusher second slash started");
            double fastDefPreDef = rt.defenseService().getDefense(fastDef);
            for (int i = 0; i < 16; i++, tick++) {
                engine.tickEntityState(ambusher, tick, 1L, 0f);
                engine.tickEntityState(fastDef, tick, 1L, 180f);
                var targets = List.of(oppSvc.buildArticulatedTarget(
                        fastDef, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true, 810.0, 81.0, 651.4, 180f, 0f, tick));
                engine.stepActiveAttackSweep(ambusher, tick, 810.0, 81.0, 650.0, 0f, 0f, targets, Integer.MAX_VALUE, null);
            }
            assertEquals(fastDefPreDef, rt.defenseService().getDefense(fastDef), 0.001,
                    "Extreme AGI gap defender auto-dodged active PvP slash");
            assertTrue(vfxEvents.stream().anyMatch(v -> v.eventType() == CombatChannelConstants.VFX_AUTO_DODGE),
                    "0x88 VFX_AUTO_DODGE emitted for extreme-AGI instant blade dodge");
            assertTrue(engine.telegraphService().collectPacketsForObserver(25.0, 25.0, tick).isEmpty(),
                    "Zero 0x86 telegraphs emitted for basic PvP");
        }
    }

    private static void testSpawnHeadlessImmediateJoinWithoutExtraRecordPos() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e1_immjoin_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID pOther = UUID.randomUUID();
            rt.profileService().createOrLoad(pOther);
            circleSvc.recordCombatantPosition(pOther, 810.0, 81.0, 651.0);

            UUID botAnchor = UUID.randomUUID();
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(botAnchor, 810.5, 81.0, 651.0, 180f));

            PvpCircleState circle = circleSvc.onPvpHitLanded(pOther, botAnchor, 10L, 1L);
            assertTrue(circle != null, "Active PvP circle created near (810.25, 81, 651)");

            // Spawn botImmediate inside active circle with ZERO extra recordCombatantPosition or tickAll
            UUID botImmediate = UUID.randomUUID();
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(botImmediate, 810.0, 81.0, 650.0, 180f));
            circleSvc.tick(11L, 1L);
            assertTrue(circle.hasParticipant(botImmediate),
                    "spawnHeadless must register activeCombatants on spawn so immediate circleSvc.tick joins bot");
        }
    }

    private static void testAmbushAutoDodgeSingleStaminaDedupAcrossMultiTickSlash() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e2_ambush_dedup_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            UUID ambusher = UUID.randomUUID();
            rt.profileService().createOrLoad(ambusher);
            engine.statService().setTrialBaseStat(ambusher, CombatStatType.AGI, 10.0);
            circleSvc.recordCombatantPosition(ambusher, 810.0, 81.0, 650.0);

            // Defender with 140 max stamina (VIT=20 -> 140), high Reaction=22
            UUID defHigh = UUID.randomUUID();
            rt.profileService().createOrLoad(defHigh);
            engine.statService().setTrialBaseStat(defHigh, CombatStatType.VIT, 20.0);
            engine.statService().setTrialBaseStat(defHigh, CombatStatType.REACTION, 22.0);
            circleSvc.recordCombatantPosition(defHigh, 810.0, 81.0, 651.4);
            var defHighGear = engine.gearService().getOrCreate(defHigh, engine.statService().snapshot(defHigh));
            assertEquals(140.0, defHighGear.stamina(), 0.001, "Initial stamina 140.0");
            double defHighPreDef = rt.defenseService().getDefense(defHigh);

            long tick = 50L;
            engine.processInputFrame(ambusher, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);

            for (int i = 0; i < 16; i++, tick++) {
                engine.tickEntityState(ambusher, tick, 1L, 0f);
                // Keep defHigh in the active sweep path on every tick (simulating multi-tick overlap / Paper velocity lag)
                circleSvc.recordCombatantPosition(defHigh, 810.0, 81.0, 651.4);
                var targets = List.of(oppSvc.buildArticulatedTarget(
                        defHigh, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        810.0, 81.0, 651.4, 180f, 0f, tick));
                engine.stepActiveAttackSweep(ambusher, tick, 810.0, 81.0, 650.0, 0f, 0f, targets, Integer.MAX_VALUE, null);
            }
            assertEquals(130.0, engine.gearService().get(defHigh).stamina(), 0.001,
                    "Ambush auto-dodge must charge exactly 10.0 stamina across multi-tick active slash (140 -> 130)");
            long vfxCount = vfxEvents.stream()
                    .filter(v -> v.eventType() == CombatChannelConstants.VFX_AUTO_DODGE)
                    .count();
            assertEquals(1L, vfxCount, "Exactly 1 VFX_AUTO_DODGE emitted per attackId");
            assertEquals(defHighPreDef, rt.defenseService().getDefense(defHigh), 0.001, "Zero damage taken on dodged slash");

            // Low-stamina (12.0) defender must survive the entire multi-tick slash (12 -> 2)
            vfxEvents.clear();
            UUID defLow = UUID.randomUUID();
            rt.profileService().createOrLoad(defLow);
            engine.statService().setTrialBaseStat(defLow, CombatStatType.REACTION, 22.0);
            circleSvc.recordCombatantPosition(defLow, 810.0, 81.0, 651.4);
            var defLowGear = engine.gearService().getOrCreate(defLow, engine.statService().snapshot(defLow));
            defLowGear.setStamina(12.0);
            double defLowPreDef = rt.defenseService().getDefense(defLow);

            tick++;
            engine.processInputFrame(ambusher, new C2sInputFrame(
                    1, 2, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            for (int i = 0; i < 16; i++, tick++) {
                engine.tickEntityState(ambusher, tick, 1L, 0f);
                circleSvc.recordCombatantPosition(defLow, 810.0, 81.0, 651.4);
                var targets = List.of(oppSvc.buildArticulatedTarget(
                        defLow, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        810.0, 81.0, 651.4, 180f, 0f, tick));
                engine.stepActiveAttackSweep(ambusher, tick, 810.0, 81.0, 650.0, 0f, 0f, targets, Integer.MAX_VALUE, null);
            }
            assertEquals(2.0, engine.gearService().get(defLow).stamina(), 0.001,
                    "Low-stamina defender spends 10.0 once (12 -> 2) and survives whole active slash");
            assertEquals(defLowPreDef, rt.defenseService().getDefense(defLow), 0.001,
                    "Low-stamina defender took zero damage across whole slash");
        }
    }
}
