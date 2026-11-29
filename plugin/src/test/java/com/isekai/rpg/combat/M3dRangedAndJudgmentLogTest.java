package com.isekai.rpg.combat;

import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService.JudgmentEntry;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.ReactivePolicy;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService.RangedImpactResult;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService.RangedValidationOutcome;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.entity.HamletIronGolemSpawner;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3d Unit Tests covering E5 (In-Flight Ranged/Magic PvP Hit-Time Circle Validation)
 * and CombatJudgmentLogService (structured fields, auth gate isekai.rpg.dev, zero HUD/chat leak).
 */
public final class M3dRangedAndJudgmentLogTest {

    private M3dRangedAndJudgmentLogTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3d.E5.rangedValidationDistanceAndActiveOrPausedCircleAcceptance",
                M3dRangedAndJudgmentLogTest::testRangedDistanceAndActiveOrPausedCircleAcceptance);
        register(list, "M3d.E5.rangedRejectsPreCircleEndedCircleAndNewCircleSubstitute",
                M3dRangedAndJudgmentLogTest::testRangedRejectsPreCircleAndEndedCircle);
        register(list, "M3d.Log.structuredJudgmentLogFieldsAndDevAuthorizationGate",
                M3dRangedAndJudgmentLogTest::testJudgmentLogFieldsAndAuthGate);
        register(list, "M3d.E5.preResetInFlightArrowStillHitsRejectStaleEpisodeAfterReset",
                M3dRangedAndJudgmentLogTest::testPreResetInFlightArrowHitsRejectStaleEpisode);
        return list;
    }

    private static void testRangedDistanceAndActiveOrPausedCircleAcceptance() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e5_accept_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();
            RangedPvpValidationService rangedSvc = proto.rangedPvpValidationService();

            UUID shooter = UUID.randomUUID();
            rt.profileService().createOrLoad(shooter);
            circleSvc.recordCombatantPosition(shooter, 807.0, 81.0, 650.0);

            UUID target = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    target, "PRIMARY", "표적", 815.5, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            PvpCircleState circle = circleSvc.onPvpHitLanded(shooter, target, 10L, 1L);
            assertTrue(circle != null, "PvP circle active");

            // 1. Distance < 8.0 blocks (7.5m) -> REJECT_DISTANCE_UNDER_8
            UUID projShort = UUID.randomUUID();
            rangedSvc.registerLaunch(projShort, shooter, "TRIAL_RANGED_BOLT", 808.0, 81.0, 650.0, 11L, 1L);
            RangedImpactResult shortRes = rangedSvc.validateAndApplyImpact(
                    projShort, target, 815.5, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 14L, 1L
            );
            assertFalse(shortRes.accepted(), "Shot < 8.0 blocks rejected");
            assertEquals(RangedValidationOutcome.REJECT_DISTANCE_UNDER_8, shortRes.outcome(), "Outcome REJECT_DISTANCE_UNDER_8");

            // 2. Distance >= 8.0 blocks (8.5m) in CIRCLE_ACTIVE -> ACCEPTED
            UUID projOk = UUID.randomUUID();
            rangedSvc.registerLaunch(projOk, shooter, "TRIAL_RANGED_BOLT", 807.0, 81.0, 650.0, 15L, 1L);
            double defBefore = proto.engine().targetDefenseRegistry().get(target).currentDefense();
            RangedImpactResult okRes = rangedSvc.validateAndApplyImpact(
                    projOk, target, 815.5, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 18L, 1L
            );
            assertTrue(okRes.accepted(), "Shot >= 8.0 blocks in CIRCLE_ACTIVE accepted");
            assertEquals(RangedValidationOutcome.ACCEPTED, okRes.outcome(), "Outcome ACCEPTED");
            assertTrue(proto.engine().targetDefenseRegistry().get(target).currentDefense() < defBefore,
                    "Accepted ranged hit routed through DirectDamageRouter");

            // 3. Distance >= 8.0 blocks launched in ACTIVE, impacting while CIRCLE_PAUSED -> ACCEPTED
            UUID projPaused = UUID.randomUUID();
            rangedSvc.registerLaunch(projPaused, shooter, "ARCANE_BOLT", 807.0, 81.0, 650.0, 19L, 1L);
            circleSvc.registerPveThreat(UUID.randomUUID(), HamletIronGolemSpawner.HAMLET_IRON_GOLEM,
                    800.0, 81.0, 650.0, 12.0, true, true);
            circleSvc.tick(20L, 1L);
            assertEquals(CombatChannelConstants.CIRCLE_PAUSED, circle.state(), "Circle is PAUSED at impact");
            RangedImpactResult pausedRes = rangedSvc.validateAndApplyImpact(
                    projPaused, target, 815.5, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 22L, 1L
            );
            assertTrue(pausedRes.accepted(), "In-flight shot accepted while circle is CIRCLE_PAUSED");
            assertEquals(CombatChannelConstants.CIRCLE_PAUSED, pausedRes.circleStateAtImpact(),
                    "Impact recorded CIRCLE_PAUSED state");
        }
    }

    private static void testRangedRejectsPreCircleAndEndedCircle() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e5_reject_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();
            RangedPvpValidationService rangedSvc = proto.rangedPvpValidationService();

            UUID shooter = UUID.randomUUID();
            rt.profileService().createOrLoad(shooter);
            circleSvc.recordCombatantPosition(shooter, 806.0, 81.0, 650.0);

            UUID target = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    target, "PRIMARY", "표적", 815.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            // 1. Pre-circle launch -> even if circle starts before impact, MUST reject (no launchCircleId)
            UUID preProj = UUID.randomUUID();
            rangedSvc.registerLaunch(preProj, shooter, "TRIAL_RANGED_BOLT", 806.0, 81.0, 650.0, 5L, 1L);
            PvpCircleState circle1 = circleSvc.onPvpHitLanded(shooter, target, 7L, 1L);
            assertTrue(circle1 != null, "Circle 1 started after launch");

            RangedImpactResult preRes = rangedSvc.validateAndApplyImpact(
                    preProj, target, 815.0, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 10L, 1L
            );
            assertFalse(preRes.accepted(), "Pre-circle launch rejected");
            assertEquals(RangedValidationOutcome.REJECT_PRE_CIRCLE_LAUNCH, preRes.outcome(),
                    "Outcome REJECT_PRE_CIRCLE_LAUNCH");

            // 2. Launch in Circle 1, end Circle 1, start Circle 2 with SAME two players -> MUST STILL REJECT!
            UUID c1Proj = UUID.randomUUID();
            rangedSvc.registerLaunch(c1Proj, shooter, "TRIAL_RANGED_BOLT", 806.0, 81.0, 650.0, 11L, 1L);
            circleSvc.endCircleById(circle1.circleId(), 12L, "LEFT");
            PvpCircleState circle2 = circleSvc.onPvpHitLanded(shooter, target, 13L, 1L);
            assertTrue(circle2 != null && circle2.circleId() != circle1.circleId(), "Circle 2 started between same fighters");

            double defBefore = proto.engine().targetDefenseRegistry().get(target).currentDefense();
            RangedImpactResult endedRes = rangedSvc.validateAndApplyImpact(
                    c1Proj, target, 815.0, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 15L, 1L
            );
            assertFalse(endedRes.accepted(), "Launch from ended Circle 1 rejected even though Circle 2 is active");
            assertEquals(RangedValidationOutcome.REJECT_CIRCLE_ENDED_OR_NOT_MEMBER, endedRes.outcome(),
                    "Outcome REJECT_CIRCLE_ENDED_OR_NOT_MEMBER");
            assertEquals(defBefore, proto.engine().targetDefenseRegistry().get(target).currentDefense(), 0.001,
                    "Rejected ranged shot deals zero damage");

            // 3. Disallowed skill and stale episode rejected
            UUID disProj = UUID.randomUUID();
            rangedSvc.registerLaunch(disProj, shooter, "UNAPPROVED_NUKE", 806.0, 81.0, 650.0, 16L, 1L);
            RangedImpactResult disRes = rangedSvc.validateAndApplyImpact(
                    disProj, target, 815.0, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 18L, 1L
            );
            assertEquals(RangedValidationOutcome.REJECT_DISALLOWED_SKILL, disRes.outcome(), "Disallowed skill rejected");

            UUID staleProj = UUID.randomUUID();
            rangedSvc.registerLaunch(staleProj, shooter, "TRIAL_RANGED_BOLT", 806.0, 81.0, 650.0, 19L, 1L);
            RangedImpactResult staleRes = rangedSvc.validateAndApplyImpact(
                    staleProj, target, 815.0, 81.0, 650.0, 10.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 20L, 2L
            );
            assertEquals(RangedValidationOutcome.REJECT_STALE_EPISODE, staleRes.outcome(), "Stale episode rejected");
        }
    }

    private static void testJudgmentLogFieldsAndAuthGate() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_log_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();
            CombatJudgmentLogService logSvc = proto.judgmentLogService();

            logSvc.setActivePresetId("PRESET_AGI_VS_ARMOR");

            UUID attacker = UUID.randomUUID();
            rt.profileService().createOrLoad(attacker);
            engine.statService().setTrialBaseStat(attacker, CombatStatType.AGI, 24.0);
            circleSvc.recordCombatantPosition(attacker, 810.0, 81.0, 650.0);

            UUID bot = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    bot, "PRIMARY", "기록봇", 810.0, 81.0, 651.4, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));

            // Unauthorized query MUST throw SecurityException (isekai.rpg.dev gate)
            assertThrows(SecurityException.class,
                    () -> logSvc.queryAuthorized(false, null, 10),
                    "Unauthorized judgment log query must be rejected");

            long tick = 50L;
            engine.processInputFrame(attacker, new C2sInputFrame(
                    1, 1, tick, tick, 1L, 0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0
            ), tick, 1L);
            for (int i = 0; i < 14; i++, tick++) {
                engine.tickEntityState(attacker, tick, 1L, 0f);
                engine.stepActiveAttackSweep(
                        attacker, tick, 810.0, 81.0, 650.0, 0f, 0f,
                        oppSvc.buildHeadlessTargetsFor(attacker, tick), Integer.MAX_VALUE, null
                );
            }

            List<JudgmentEntry> entries = logSvc.queryAuthorized(true, 1L, 50);
            assertTrue(entries.size() >= 3, "Judgment log recorded INPUT, BODY_HIT, and CIRCLE_CREATED");

            JudgmentEntry hitEntry = entries.stream()
                    .filter(e -> "BODY_HIT".equals(e.eventKind()))
                    .findFirst().orElse(null);
            assertTrue(hitEntry != null, "BODY_HIT entry recorded");
            assertEquals("PRESET_AGI_VS_ARMOR", hitEntry.presetId(), "Preset ID recorded");
            assertEquals(1L, hitEntry.episodeGenId(), "Episode gen ID recorded");
            assertEquals(24.0, hitEntry.actorAgi(), 0.001, "Actor origAgi recorded");
            assertTrue(hitEntry.defensePre() > hitEntry.defensePost(), "Defense pre > post recorded");
            assertTrue(hitEntry.hitLocation() != null, "Hit location recorded");

            JudgmentEntry circleEntry = entries.stream()
                    .filter(e -> "CIRCLE_CREATED".equals(e.eventKind()))
                    .findFirst().orElse(null);
            assertTrue(circleEntry != null && circleEntry.circleId() > 0L, "CIRCLE_CREATED entry recorded");
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circleEntry.circleState(), "Circle state recorded");

            // StatusUiService never contains judgment log internals
            String statusText = rt.statusUiService().renderStatusText(attacker);
            assertFalse(statusText.contains("PRESET_AGI_VS_ARMOR"), "StatusUiService never leaks judgment log");
        }
    }

    private static void testPreResetInFlightArrowHitsRejectStaleEpisode() throws Exception {
        Path dir = TestAssertions.createTempDir("m3d_e5_prereset_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatCircleService circleSvc = proto.combatCircleService();
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();
            RangedPvpValidationService rangedSvc = proto.rangedPvpValidationService();

            UUID shooter = UUID.randomUUID();
            rt.profileService().createOrLoad(shooter);
            circleSvc.recordCombatantPosition(shooter, 806.0, 81.0, 650.0);

            UUID target = UUID.randomUUID();
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    target, "PRIMARY", "표적", 815.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));
            circleSvc.onPvpHitLanded(shooter, target, 10L, 1L);

            UUID inFlightProj = UUID.randomUUID();
            rangedSvc.registerLaunch(inFlightProj, shooter, "ARROW", 806.0, 81.0, 650.0, 11L, 1L);
            assertTrue(rangedSvc.isTracked(inFlightProj), "Arrow tracked in Episode 1");

            // Episode reset happens while arrow is in flight -> Episode 2 starts
            proto.onEpisodeReset(2L);
            assertTrue(rangedSvc.isTracked(inFlightProj),
                    "Pre-reset in-flight arrow remains tracked for REJECT_STALE_EPISODE interception");

            // Re-spawn target in Episode 2 to verify zero damage applied on stale impact
            oppSvc.spawnHeadless(new HumanoidOpponentConfig(
                    target, "PRIMARY", "표적", 815.0, 81.0, 650.0, 180f, 0f,
                    new NpcCombatStats(10, 10, 10, 20, 10, 10, 10, 10),
                    ArmorGrade.LIGHT, true, 50.0, 0.1, 0x03, 1.0, 100.0, null, 1, ReactivePolicy.NONE
            ));
            double defBefore = proto.engine().targetDefenseRegistry().get(target).currentDefense();
            RangedImpactResult res = rangedSvc.validateAndApplyImpact(
                    inFlightProj, target, 815.0, 81.0, 650.0, 12.0, HitLocation.TORSO, ArmorGrade.LIGHT, true, 15L, 2L
            );
            assertFalse(res.accepted(), "Pre-reset arrow rejected after reset");
            assertEquals(RangedValidationOutcome.REJECT_STALE_EPISODE, res.outcome(),
                    "Pre-reset arrow landing in Episode 2 returns REJECT_STALE_EPISODE");
            assertEquals(defBefore, proto.engine().targetDefenseRegistry().get(target).currentDefense(), 0.001,
                    "Stale-episode arrow deals zero damage");
            assertFalse(rangedSvc.isTracked(inFlightProj), "Arrow removed from tracking after impact resolution");
        }
    }
}
