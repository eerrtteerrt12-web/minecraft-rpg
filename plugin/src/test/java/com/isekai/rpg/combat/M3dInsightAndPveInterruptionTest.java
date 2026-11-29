package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPoseStream;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.CombatCircleService.PveThreatSource;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ReactivePolicy;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.pvp.PvpInsightService;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemSpawner;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3d Unit Tests covering E3 (Observer-Specific 4-Stage PvP Insight & Immediate Clear & Zero Leaks)
 * and E4 (PvE Aggro Circle Dynamic Scaling, W1 Bounds, PvP Interruption, Preservation & Resumption).
 */
public final class M3dInsightAndPveInterruptionTest {

    private M3dInsightAndPveInterruptionTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3d.E3.fourStageInsightFilteringAndZeroHiddenStatLeaks",
                M3dInsightAndPveInterruptionTest::testFourStageInsightAndZeroLeaks);
        register(list, "M3d.E3.immediateClearOnCancelLeaveTargetSwitchAndCircleEnd",
                M3dInsightAndPveInterruptionTest::testImmediateClearOnCancelLeaveSwitchEnd);
        register(list, "M3d.E4.pveAggroCircleDynamicScalingAndW1Bounds",
                M3dInsightAndPveInterruptionTest::testPveAggroScalingAndW1Bounds);
        register(list, "M3d.E4.pveInterruptionPausesPvpPreservesIdEngAgiStaggerAndResumes",
                M3dInsightAndPveInterruptionTest::testPveInterruptionPreservationAndResumption);
        register(list, "M3d.E3.threeParticipantZProximityInsightTargetSelection",
                M3dInsightAndPveInterruptionTest::testThreeParticipantZProximityInsightSelection);
        register(list, "M3d.E4.golemOutsideExtendedBoundsDoesNotPauseEastCourtPvp",
                M3dInsightAndPveInterruptionTest::testGolemOutsideExtendedBoundsDoesNotPause);
        return list;
    }

    private static void testFourStageInsightAndZeroLeaks() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e3_stages_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            PvpInsightService insightSvc = proto.pvpInsightService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID target = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    target, "PRIMARY", "대상", 810.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(16, 22, 10, 30, 18, 12, 10, 10.0),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));
            // Damage target slightly so HP < 100% (~0.66 of 28 max)
            oppSvc.applyHpDamage(target, 9.0);

            UUID obs1 = UUID.randomUUID();
            UUID obs2 = UUID.randomUUID();
            UUID obs3 = UUID.randomUUID();
            UUID obs4 = UUID.randomUUID();
            for (UUID id : List.of(obs1, obs2, obs3, obs4)) {
                rt.profileService().createOrLoad(id);
                circleSvc.recordCombatantPosition(id, 810.0, 81.0, 651.5);
            }
            engine.statService().setTrialBaseStat(obs1, CombatStatType.INSIGHT, 11.0); // diff=1 -> Stage 1
            engine.statService().setTrialBaseStat(obs2, CombatStatType.INSIGHT, 15.0); // diff=5 -> Stage 2
            engine.statService().setTrialBaseStat(obs3, CombatStatType.INSIGHT, 19.0); // diff=9 -> Stage 3
            engine.statService().setTrialBaseStat(obs4, CombatStatType.INSIGHT, 26.0); // diff=16 -> Stage 4

            // Put target & observers into an active circle
            PvpCircleState circle = circleSvc.onPvpHitLanded(obs4, target, 10L, 1L);
            assertTrue(circle != null, "Circle created");
            circleSvc.tryJoinCircle(obs1, circle.circleId(), 10L);
            circleSvc.tryJoinCircle(obs2, circle.circleId(), 10L);
            circleSvc.tryJoinCircle(obs3, circle.circleId(), 10L);

            // Target begins CHOGOSOK skill (awaiting gesture first, then committed CURVED_LEFT)
            engine.processInputFrame(target, new C2sInputFrame(
                    1, 1, 11L, 11L, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SKILL, 0f, 0f, 0, 0, 0
            ), 11L, 1L);

            S2cPvpInsightSnapshot p1 = insightSvc.buildSnapshotForObserver(obs1, target, 11L, 1L);
            S2cPvpInsightSnapshot p2 = insightSvc.buildSnapshotForObserver(obs2, target, 11L, 1L);
            S2cPvpInsightSnapshot p3 = insightSvc.buildSnapshotForObserver(obs3, target, 11L, 1L);
            S2cPvpInsightSnapshot p4Await = insightSvc.buildSnapshotForObserver(obs4, target, 11L, 1L);

            assertEquals(1, p1.insightStage(), "Stage 1");
            assertEquals(-1.0f, p1.hpRatio(), 0.001, "Stage 1 hides hpRatio");
            assertEquals(0, p1.hpBand(), "Stage 1 hides hpBand");
            assertEquals(-1, p1.agiGrade(), "Stage 1 hides agiGrade");
            assertEquals(-1, p1.strGrade(), "Stage 1 hides strGrade");
            assertEquals("", p1.preparingSkillId(), "Stage 1 hides preparingSkillId");

            assertEquals(2, p2.insightStage(), "Stage 2");
            assertTrue(p2.hpRatio() > 0f && p2.hpRatio() < 1f && p2.hpBand() >= 1, "Stage 2 reveals HP");
            assertEquals(-1, p2.agiGrade(), "Stage 2 hides agiGrade");
            assertEquals(-1, p2.strGrade(), "Stage 2 hides strGrade");
            assertEquals("", p2.preparingSkillId(), "Stage 2 hides preparingSkillId");

            assertEquals(3, p3.insightStage(), "Stage 3");
            assertTrue(p3.agiGrade() >= 1 && p3.agiGrade() <= 4, "Stage 3 reveals agiGrade 1..4");
            assertTrue(p3.strGrade() >= 1 && p3.strGrade() <= 4, "Stage 3 reveals strGrade 1..4");
            assertEquals("", p3.preparingSkillId(), "Stage 3 hides preparingSkillId");

            assertEquals(4, p4Await.insightStage(), "Stage 4");
            assertEquals("CHOGOSOK_SLASH", p4Await.preparingSkillId(),
                    "Stage 4 shows base skill ID while awaiting gesture");

            // Commit CURVED_LEFT on tick 12
            engine.processInputFrame(target, new C2sInputFrame(
                    1, 2, 12L, 12L, 1L, 0, 0, 0, 0, 0, 0, 0f, 0f, CombatChannelConstants.GESTURE_LEFT, 0, 0
            ), 12L, 1L);
            S2cPvpInsightSnapshot p4Committed = insightSvc.buildSnapshotForObserver(obs4, target, 12L, 1L);
            assertEquals("CHOGOSOK_SLASH:CURVED_LEFT", p4Committed.preparingSkillId(),
                    "Stage 4 shows resolved form once committed");

            // Zero leaks in 0x84 or StatusUiService
            S2cPoseStream poseStream = proto.buildPerViewerPoseStream(obs1, List.of(
                    new PoseEntityEntry(target, SkeletonType.HUMANOID_OPPONENT, "IDLE", 0f,
                            com.isekai.combat.shared.joint.MotionPhase.RECOVERY, 810, 81, 650, 0, 0, 0, 0, 1, 0x03,
                            0, 0, 0, 1, 0, 0, 0, 1)
            ), 12L);
            assertEquals(0, poseStream.entries().get(0).vitalMask(), "Low-insight viewer gets 0 vitalMask on 0x84");
            String statusText = rt.statusUiService().renderStatusText(obs1);
            assertFalse(statusText.contains("CHOGOSOK"), "StatusUiService never leaks opponent skill");
        }
    }

    private static void testImmediateClearOnCancelLeaveSwitchEnd() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e3_clear_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            PvpInsightService insightSvc = proto.pvpInsightService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID obs = UUID.randomUUID();
            rt.profileService().createOrLoad(obs);
            engine.statService().setTrialBaseStat(obs, CombatStatType.INSIGHT, 26.0);
            circleSvc.recordCombatantPosition(obs, 810.0, 81.0, 650.0);

            UUID t1 = UUID.randomUUID();
            UUID t2 = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    t1, "PRIMARY", "스킬상대", 810.0, 81.0, 651.0, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 20, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(t2, 811.5, 81.0, 650.0, 180f));

            PvpCircleState circle = circleSvc.onPvpHitLanded(obs, t1, 10L, 1L);
            circleSvc.tryJoinCircle(t2, circle.circleId(), 10L);
            insightSvc.setPreferredTarget(obs, t1);

            engine.processInputFrame(t1, new C2sInputFrame(
                    1, 1, 11L, 11L, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SKILL, 0f, 0f, 0, 0, 0
            ), 11L, 1L);
            S2cPvpInsightSnapshot pkt1 = insightSvc.pollPacketForObserver(obs, 11L, 1L);
            assertTrue(pkt1 != null && "CHOGOSOK_SLASH".equals(pkt1.preparingSkillId()), "Initial preparing skill emitted");

            // Cancel skill immediately (e.g., stagger or cancel) -> immediate clear on tick 12
            engine.cancelActiveAttack(t1);
            S2cPvpInsightSnapshot pktCancel = insightSvc.pollPacketForObserver(obs, 12L, 1L);
            assertTrue(pktCancel != null && "".equals(pktCancel.preparingSkillId()),
                    "Skill cancel immediately emits empty preparingSkillId");

            // Switch target t1 -> t2 -> immediate update
            insightSvc.setPreferredTarget(obs, t2);
            S2cPvpInsightSnapshot pktSwitch = insightSvc.pollPacketForObserver(obs, 12L, 1L);
            assertTrue(pktSwitch != null && t2.equals(pktSwitch.targetUuid()),
                    "Target switch immediately emits new targetUuid");

            // End circle -> immediate CIRCLE_ENDED clear
            circleSvc.endCircleById(circle.circleId(), 13L, "TEST_END");
            S2cPvpInsightSnapshot pktEnd = insightSvc.pollPacketForObserver(obs, 13L, 1L);
            assertTrue(pktEnd != null && pktEnd.circleState() == CombatChannelConstants.CIRCLE_ENDED,
                    "Circle end immediately emits CIRCLE_ENDED clear packet");
        }
    }

    private static void testPveAggroScalingAndW1Bounds() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e4_aggro_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();

            UUID p1 = UUID.randomUUID();
            rt.profileService().createOrLoad(p1);
            engine.combatStateService().setMode(p1, CombatMode.SHEATHED);
            circleSvc.recordCombatantPosition(p1, 808.0, 81.0, 650.0);

            PveThreatSource golem = new PveThreatSource(
                    UUID.randomUUID(), HamletIronGolemSpawner.HAMLET_IRON_GOLEM,
                    794.5, 81.0, 650.5, 12.0, false, false
            );

            double rSoloSheathed = circleSvc.computePveAggroRadius(golem, List.of(p1));
            engine.combatStateService().setMode(p1, CombatMode.DRAWN);
            double rDrawn = circleSvc.computePveAggroRadius(golem, List.of(p1));
            assertTrue(rDrawn > rSoloSheathed, "Drawn weapon widens PvE aggro circle");

            engine.statService().setTrialBaseStat(p1, CombatStatType.AGI, 24.0);
            double rHighAgi = circleSvc.computePveAggroRadius(golem, List.of(p1));
            assertTrue(rHighAgi > rDrawn, "Higher AGI widens PvE aggro circle");

            circleSvc.setPartyInfo(p1, UUID.randomUUID(), 3);
            double rParty3 = circleSvc.computePveAggroRadius(golem, List.of(p1));
            assertTrue(rParty3 > rHighAgi, "Party status (size=3) widens PvE aggro circle");

            // W1 bounds check: safe_waiting_bounds [776..781.5, 80..86, 640..646.5] NEVER threatened even w/ extendedBounds
            PveThreatSource extGolem = new PveThreatSource(
                    UUID.randomUUID(), HamletIronGolemSpawner.HAMLET_IRON_GOLEM,
                    794.5, 81.0, 650.5, 12.0, true, true
            );
            assertFalse(CombatCircleService.isThreatAffectingPoint(extGolem, 20.0, 779.0, 81.0, 645.0),
                    "W1 safe_waiting_bounds is immune to PvE threat");
            assertTrue(CombatCircleService.isThreatAffectingPoint(extGolem, 12.0, 812.0, 81.0, 650.0),
                    "W1 pve_aggro_extended_bounds [782..818.5] covers East Court when extended");
        }
    }

    private static void testPveInterruptionPreservationAndResumption() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e4_pause_");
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
            circleSvc.recordCombatantPosition(playerA, 810.0, 81.0, 650.0);

            UUID botB = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    botB, "PRIMARY", "대련B", 810.0, 81.0, 651.4, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 30, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            long tick = 30L;
            PvpCircleState circle = circleSvc.onPvpHitLanded(playerA, botB, tick, 1L);
            long circleId = circle.circleId();
            assertEquals(17.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Frozen engagementAgi=17.0 before PvE interruption");

            // Accumulate partial stagger and consume some stamina & set speedGear=1
            engine.staggerService().accumulateFromHit(
                    playerA, 15.0, 1, false, false, false,
                    engine.statService().snapshot(botB), engine.statService().snapshot(playerA),
                    ArmorGrade.NONE_SHIRT, 1.0, tick
            );
            double prePauseStagger = engine.staggerService().getStagger(playerA);
            assertTrue(prePauseStagger > 10.0, "Accumulated stagger before PvE entry: " + prePauseStagger);
            var gs = engine.gearService().getOrCreate(playerA, engine.statService().snapshot(playerA));
            gs.setStamina(gs.stamina() - 25.0);
            double prePauseStamina = engine.gearService().get(playerA).stamina();

            // Start an active PvP slash on playerA & open a Cross Counter window
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            engine.openDodgeCrossCounterWindow(playerA, tick);
            assertTrue(engine.isSwinging(playerA), "PlayerA has active PvP swing");

            // Golem enters/threatens East Court
            UUID golemId = UUID.randomUUID();
            proto.golemCombatService().options().setExtendedBoundsEnabled(true);
            proto.golemCombatService().registerGolem(golemId, 800.0, 81.0, 650.0, -90f);
            tick++;
            circleSvc.tick(tick, 1L);

            assertEquals(CombatChannelConstants.CIRCLE_PAUSED, circle.state(), "PvP circle transitioned to CIRCLE_PAUSED");
            assertEquals(circleId, circle.circleId(), "Circle ID preserved");
            assertFalse(engine.isSwinging(playerA), "Pending PvP melee attack cancelled on PvE interruption");
            assertFalse(engine.clashResolver().isCrossCounterWindowOpen(playerA, tick),
                    "Pending PvP cross-counter window cleared on PvE interruption");
            assertTrue(circleSvc.isPvpMeleeBlocked(playerA, botB), "PvP melee blocked while CIRCLE_PAUSED");
            assertEquals(30.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Temporarily restored origAgi=30.0 for PvE during CIRCLE_PAUSED");
            assertEquals(prePauseStamina, engine.gearService().get(playerA).stamina(), 0.001,
                    "Stamina NOT reset on PvE interruption");
            assertEquals(prePauseStagger, engine.staggerService().getStagger(playerA), 0.001,
                    "Stagger preserved across PvE interruption");

            // Verify PvP melee sweep does 0 damage while CIRCLE_PAUSED
            double botDefBefore = engine.targetDefenseRegistry().get(botB).currentDefense();
            tick++;
            engine.processInputFrame(playerA, new C2sInputFrame(
                    1, 2, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            for (int i = 0; i < 12; i++, tick++) {
                engine.tickEntityState(playerA, tick, 1L, 0f);
                List<SweepTickEvent> evs = engine.stepActiveAttackSweep(
                        playerA, tick, 810.0, 81.0, 650.0, 0f, 0f,
                        oppSvc.buildHeadlessTargetsFor(playerA, tick), Integer.MAX_VALUE, null
                );
                assertTrue(evs.isEmpty(), "Zero PvP melee sweep hits during CIRCLE_PAUSED");
            }
            assertEquals(botDefBefore, engine.targetDefenseRegistry().get(botB).currentDefense(), 0.001,
                    "Bot defense untouched during CIRCLE_PAUSED");

            // Golem cleared (hamletgolem reset / unregistered) -> PvP resumes ACTIVE with frozen engagementAgi=17.0
            proto.golemCombatService().unregisterGolem(golemId);
            tick++;
            circleSvc.tick(tick, 1L);

            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circle.state(), "PvP circle resumed CIRCLE_ACTIVE");
            assertEquals(circleId, circle.circleId(), "Same Circle ID after resumption");
            assertEquals(17.0, engine.statService().snapshot(playerA).effectiveCombatAgi(), 0.001,
                    "Restored frozen engagementAgi=17.0 after PvE cleared");
            assertTrue(engine.staggerService().getStagger(playerA) > 0.0,
                    "Stagger preserved until full circle end");

            // Full circle end resets stagger
            circleSvc.endCircleById(circleId, tick + 1L, "DONE");
            assertEquals(0.0, engine.staggerService().getStagger(playerA), 0.001,
                    "Stagger reset ONLY on full CIRCLE_ENDED");
        }
    }

    private static void testThreeParticipantZProximityInsightSelection() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e3_zprox_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            PvpInsightService insightSvc = proto.pvpInsightService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID observer = UUID.randomUUID();
            rt.profileService().createOrLoad(observer);
            engine.statService().setTrialBaseStat(observer, CombatStatType.INSIGHT, 26.0);
            circleSvc.recordCombatantPosition(observer, 810.0, 81.0, 650.0);

            UUID farT = UUID.randomUUID();
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(farT, 810.5, 81.0, 660.0, 180f));

            UUID nearT = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    nearT, "THIRD_PARTY", "근접", 811.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(12, 12, 10, 20, 12, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            PvpCircleState circle = circleSvc.onPvpHitLanded(observer, farT, 10L, 1L);
            assertTrue(circle != null, "Circle created with farT joined first");
            assertTrue(circleSvc.tryJoinCircle(nearT, circle.circleId(), 10L), "nearT joined second");

            S2cPvpInsightSnapshot pkt = insightSvc.pollPacketForObserver(observer, 11L, 1L);
            assertTrue(pkt != null, "0x87 snapshot emitted");
            assertEquals(nearT, pkt.targetUuid(),
                    "3-participant proximity selection must pick nearT (dist=1.0) over farT (dist=10.01) along Z");
        }
    }

    private static void testGolemOutsideExtendedBoundsDoesNotPause() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e4_extbounds_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();

            UUID pA = UUID.randomUUID();
            rt.profileService().createOrLoad(pA);
            circleSvc.recordCombatantPosition(pA, 810.0, 81.0, 650.0);

            UUID botB = UUID.randomUUID();
            oppSvc.spawnHeadless(HumanoidOpponentConfig.basicPrimary(botB, 811.5, 81.0, 650.0, 180f));

            PvpCircleState circle = circleSvc.onPvpHitLanded(pA, botB, 10L, 1L);
            assertTrue(circle != null && circle.state() == CombatChannelConstants.CIRCLE_ACTIVE, "East Court PvP active");

            // Golem at (760, 81, 650) with extendedBoundsEnabled=true is OUTSIDE pve_aggro_extended_bounds [782..818.5]
            UUID golemId = UUID.randomUUID();
            proto.golemCombatService().options().setExtendedBoundsEnabled(true);
            proto.golemCombatService().registerGolem(golemId, 760.0, 81.0, 650.0, -90f);
            circleSvc.tick(11L, 1L);
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circle.state(),
                    "Golem outside pve_aggro_extended_bounds (X=760) must NOT pause East Court PvP");

            // Safe waiting bounds never paused even when Golem enters extended bounds
            PveThreatSource outsideThreat = new PveThreatSource(
                    golemId, HamletIronGolemSpawner.HAMLET_IRON_GOLEM, 760.0, 81.0, 650.0, 12.0, true, true);
            assertFalse(CombatCircleService.isThreatAffectingPoint(outsideThreat, 12.0, 810.0, 81.0, 650.0),
                    "isThreatAffectingPoint false when Golem at X=760");

            // Move Golem inside pve_aggro_extended_bounds (800, 81, 650) -> pauses East Court PvP, safe_waiting safe
            proto.golemCombatService().syncGolemTransform(golemId, 800.0, 81.0, 650.0, -90f);
            circleSvc.tick(12L, 1L);
            assertEquals(CombatChannelConstants.CIRCLE_PAUSED, circle.state(),
                    "Golem inside pve_aggro_extended_bounds (X=800) pauses East Court PvP");
            PveThreatSource insideThreat = new PveThreatSource(
                    golemId, HamletIronGolemSpawner.HAMLET_IRON_GOLEM, 800.0, 81.0, 650.0, 12.0, true, true);
            assertFalse(CombatCircleService.isThreatAffectingPoint(insideThreat, 12.0, 781.5, 81.0, 645.0),
                    "safe_waiting_bounds (781.5, 81, 645) never paused");
        }
    }
}
