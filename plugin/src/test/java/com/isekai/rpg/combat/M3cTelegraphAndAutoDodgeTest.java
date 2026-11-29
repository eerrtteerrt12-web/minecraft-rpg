package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.AutoDodgeService.AutoDodgeDecision;
import com.isekai.rpg.combat.pve.AutoDodgeService.AutoDodgeFailureReason;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pve.TelegraphService.ActiveTelegraphState;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe.ConfigurableTerrainProbe;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3c unit tests for D3 (3D Telegraphs, Reaction visibility delay, Insight parry/vital redaction, cancellation)
 * and D4 (Physical Auto-Dodge pathing, departure timing, 10 stamina cost, manual priority, narrow Cross Counter,
 * and structured failure logging on wall/cliff/overlapping-AoE/stamina/stagger/reaction).
 */
public final class M3cTelegraphAndAutoDodgeTest {

    private M3cTelegraphAndAutoDodgeTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3c.D3.reactionDelayCommonActiveTickAndInsightRedaction",
                M3cTelegraphAndAutoDodgeTest::testReactionAndInsightFiltering);
        register(list, "M3c.D3.dualOverlapEvenOddIdsAndImmediateCancellation",
                M3cTelegraphAndAutoDodgeTest::testDualOverlapAndCancellation);
        register(list, "M3c.D4.closeVsFarDepartureTimingStaminaAndNarrowCrossCounter",
                M3cTelegraphAndAutoDodgeTest::testCloseVsFarAutoDodgeTiming);
        register(list, "M3c.D4.manualDodgePriorityAndNarrowManualCrossCounter",
                M3cTelegraphAndAutoDodgeTest::testManualDodgeOverridePriority);
        register(list, "M3c.D4.autoDodgeFailuresWallCliffOverlapStaminaStaggerTakeRealHit",
                M3cTelegraphAndAutoDodgeTest::testAutoDodgeFailureReasonsAndRealHit);
        return list;
    }

    private static void testReactionAndInsightFiltering() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d3_filter_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            TelegraphService teleSvc = proto.telegraphService();

            UUID golemId = UUID.randomUUID();
            int vitals = VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO;
            List<ActiveTelegraphState> spawned = teleSvc.spawnPatternTelegraphs(
                    1L, golemId, HamletIronGolemPattern.HEAVY_CLEAVE,
                    794.0, 81.0, 650.0, 90.0f, 100L, vitals);
            assertEquals(1, spawned.size(), "One telegraph for HEAVY_CLEAVE");
            ActiveTelegraphState t = spawned.get(0);

            // Reaction ordering & common activeTick=118 (100 + 18)
            long highVis = TelegraphService.computeObserverVisibleStartTick(100L, 18, 20.0);
            long midVis = TelegraphService.computeObserverVisibleStartTick(100L, 18, 10.0);
            long veryLowVis = TelegraphService.computeObserverVisibleStartTick(100L, 18, 3.0);
            assertEquals(100L, highVis, "High Reaction sees telegraph immediately at prepStartTick=100");
            assertTrue(midVis > highVis && midVis < 118L, "Mid Reaction sees telegraph partway through prep");
            assertTrue(veryLowVis > 118L + 2L, "Very low Reaction produces observerVisibleStartTick > activeTick + 2");

            // At tick 112: High & Mid see common activeTick=118 and elapsed progress, Very Low sees nothing (omitted)
            S2cTelegraphEvent pktVeryLow = teleSvc.buildPacketForObserver(t, 3.0, 20.0, 112L);
            assertTrue(pktVeryLow == null, "Very low Reaction omits telegraph packet (0 visible ticks before active hit)");

            S2cTelegraphEvent pktLowInsight = teleSvc.buildPacketForObserver(t, 20.0, 8.0, 112L);
            assertTrue(pktLowInsight != null, "High Reaction sees packet");
            assertEquals(100L, pktLowInsight.prepStartTick(), "Common prepStartTick=100");
            assertEquals(118L, pktLowInsight.activeTick(), "Common activeTick=118");
            assertEquals(18, pktLowInsight.totalPrepTicks(), "Common totalPrepTicks=18");
            assertEquals(CombatChannelConstants.PARRY_INFO_NONE, pktLowInsight.parryInfoLevel(), "Low Insight -> PARRY_INFO_NONE");
            assertFalse(pktLowInsight.parryable(), "Low Insight redacts parryable=false");
            assertEquals(0, pktLowInsight.parryTierRequired(), "Low Insight redacts parryTierRequired=0");
            assertEquals(0, pktLowInsight.vitalMask(), "Low Insight redacts vitalMask=0");

            S2cTelegraphEvent pktMidInsight = teleSvc.buildPacketForObserver(t, 10.0, 14.0, 112L);
            assertTrue(pktMidInsight != null, "Mid Reaction sees packet at tick 112");
            assertEquals(118L, pktMidInsight.activeTick(), "Mid observer shares identical activeTick=118");
            assertEquals(CombatChannelConstants.PARRY_INFO_PARRYABLE, pktMidInsight.parryInfoLevel(), "Mid Insight -> PARRY_INFO_PARRYABLE");
            assertTrue(pktMidInsight.parryable(), "Mid Insight reveals parryable=true");
            assertEquals(1, pktMidInsight.parryTierRequired(), "Mid Insight redacts Tier 3 down to generic tier 1");
            assertEquals(0, pktMidInsight.vitalMask(), "Mid Insight redacts vitalMask=0");

            S2cTelegraphEvent pktHighInsight = teleSvc.buildPacketForObserver(t, 20.0, 20.0, 112L);
            assertEquals(CombatChannelConstants.PARRY_INFO_TIER, pktHighInsight.parryInfoLevel(), "High Insight -> PARRY_INFO_TIER");
            assertTrue(pktHighInsight.parryable(), "High Insight reveals parryable=true");
            assertEquals(3, pktHighInsight.parryTierRequired(), "High Insight reveals full parryTierRequired=3");
            assertEquals(vitals, pktHighInsight.vitalMask(), "High Insight reveals vitalMask");
        }
    }

    private static void testDualOverlapAndCancellation() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d3_cancel_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            TelegraphService teleSvc = proto.telegraphService();

            UUID golemId = UUID.randomUUID();
            List<ActiveTelegraphState> dual = teleSvc.spawnPatternTelegraphs(
                    1L, golemId, HamletIronGolemPattern.DUAL_OVERLAP,
                    810.0, 81.0, 651.0, -90.0f, 10L, VitalZoneResolver.VITAL_BIT_HEAD);
            assertEquals(2, dual.size(), "DUAL_OVERLAP spawns two overlapping hazard telegraphs");
            assertEquals(0L, dual.get(0).telegraphId() & 1L, "First DUAL_OVERLAP ID is even (solid)");
            assertEquals(1L, dual.get(1).telegraphId() & 1L, "Second DUAL_OVERLAP ID is odd (dashed)");

            // Tick past activeEndTick (10 + 18 + 4 = 32) -> immediate cancelled=true
            teleSvc.tick(32L);
            assertTrue(teleSvc.activeTelegraphs().isEmpty(), "Expired telegraphs removed from active map");
            List<S2cTelegraphEvent> cancelled = teleSvc.collectPacketsForObserver(20.0, 20.0, 32L);
            assertEquals(2, cancelled.size(), "Two cancellation packets generated");
            assertTrue(cancelled.stream().allMatch(S2cTelegraphEvent::cancelled), "All packets marked cancelled=true");
            teleSvc.clearBroadcastedCancellations();

            // Episode reset cancels remaining telegraphs cleanly
            teleSvc.spawnPatternTelegraphs(2L, golemId, HamletIronGolemPattern.FRONT_SMASH,
                    794.0, 81.0, 650.0, 90.0f, 40L, 0);
            proto.onEpisodeReset(2L);
            assertTrue(teleSvc.activeTelegraphs().isEmpty(), "Episode reset clears active telegraphs");
            assertTrue(teleSvc.collectPacketsForObserver(20.0, 20.0, 41L).stream().anyMatch(S2cTelegraphEvent::cancelled),
                    "Episode reset emits cancelled=true");
        }
    }

    private static void testCloseVsFarAutoDodgeTiming() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d4_timing_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TelegraphService teleSvc = proto.telegraphService();
            AutoDodgeService autoDodge = proto.autoDodgeService();

            List<S2cCombatVfxEvent> vfxLog = new ArrayList<>();
            engine.setVfxEventSink(vfxLog::add);

            UUID golemId = UUID.randomUUID();
            // Wide shockwave at (0, 0, 0), reach=4.2, prep=20t -> prepStartTick=10, activeTick=30
            teleSvc.spawnPatternTelegraphs(1L, golemId, HamletIronGolemPattern.WIDE_SHOCKWAVE,
                    0.0, 0.0, 0.0, 0.0f, 10L, 0);

            // Defender A ("close"): at (3.95, 0, 0) -> ~0.6m from safe boundary -> just-in-time narrow dodge
            UUID closePlayer = UUID.randomUUID();
            rt.profileService().createOrLoad(closePlayer);
            engine.statService().setTrialBaseStat(closePlayer, CombatStatType.REACTION, 18.0);
            engine.statService().setTrialBaseStat(closePlayer, CombatStatType.AGI, 22.0);
            var closeStats = engine.statService().snapshot(closePlayer);

            // Defender B ("deep/far"): at (1.50, 0, 0) -> ~3.1m from safe boundary -> earlier departure
            UUID farPlayer = UUID.randomUUID();
            rt.profileService().createOrLoad(farPlayer);
            engine.statService().setTrialBaseStat(farPlayer, CombatStatType.REACTION, 18.0);
            engine.statService().setTrialBaseStat(farPlayer, CombatStatType.AGI, 22.0);
            var farStats = engine.statService().snapshot(farPlayer);

            TerrainSafetyProbe flat = TerrainSafetyProbe.flat(0.0);
            double cx = 3.95, cz = 0.0;
            double fx = 1.50, fz = 0.0;
            long closeTriggerTick = -1L;
            long farTriggerTick = -1L;

            for (long t = 10L; t <= 30L; t++) {
                AutoDodgeDecision cd = autoDodge.evaluateTick(closePlayer, closeStats, cx, 0.0, cz, false, t, flat);
                if (cd != null && cd.dodged()) {
                    if (closeTriggerTick < 0L) closeTriggerTick = t;
                    cx = cd.stepX();
                    cz = cd.stepZ();
                }
                AutoDodgeDecision fd = autoDodge.evaluateTick(farPlayer, farStats, fx, 0.0, fz, false, t, flat);
                if (fd != null && fd.dodged()) {
                    if (farTriggerTick < 0L) farTriggerTick = t;
                    fx = fd.stepX();
                    fz = fd.stepZ();
                }
            }

            assertTrue(farTriggerTick > 0L && closeTriggerTick > 0L, "Both close and far defenders auto-dodged");
            assertTrue(farTriggerTick < closeTriggerTick,
                    "Far/deep defender departed earlier (" + farTriggerTick + ") than close defender (" + closeTriggerTick + ")");
            assertTrue((30L - closeTriggerTick) <= AutoDodgeService.NARROW_DODGE_WINDOW_TICKS,
                    "Close defender waited until just-in-time before activeTick=30");
            assertTrue(teleSvc.activeTelegraphsAffecting(cx, 0.0, cz, AutoDodgeService.PLAYER_HALF_WIDTH).isEmpty(),
                    "Close defender physically exited hazard before activeTick");
            assertTrue(teleSvc.activeTelegraphsAffecting(fx, 0.0, fz, AutoDodgeService.PLAYER_HALF_WIDTH).isEmpty(),
                    "Far defender physically exited hazard before activeTick");
            assertEquals(90.0, engine.gearService().get(closePlayer).stamina(), 1e-6, "Auto-dodge consumed 10.0 stamina");
            assertEquals(90.0, engine.gearService().get(farPlayer).stamina(), 1e-6, "Far auto-dodge consumed 10.0 stamina");
            assertTrue(engine.clashResolver().isCrossCounterWindowOpen(closePlayer, closeTriggerTick),
                    "Just-in-time narrow auto-dodge opened Cross Counter window");
            assertTrue(vfxLog.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_AUTO_DODGE
                            && closePlayer.equals(e.targetUuid())),
                    "0x88 VFX_AUTO_DODGE emitted");
        }
    }

    private static void testManualDodgeOverridePriority() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d4_manual_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TelegraphService teleSvc = proto.telegraphService();
            AutoDodgeService autoDodge = proto.autoDodgeService();

            UUID pid = UUID.randomUUID();
            rt.profileService().createOrLoad(pid);
            engine.statService().setTrialBaseStat(pid, CombatStatType.REACTION, 20.0);
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 20.0);
            engine.recordWorldPosition(pid, 1.8, 0.0, 0.0);

            // Telegraph prep=10..24 (activeTick=24)
            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.FRONT_SMASH,
                    0.0, 0.0, 0.0, -90.0f, 10L, 0);

            // Player manually executes ROLL at tick 22 (within 2 ticks of activeTick=24 -> narrow manual dodge!)
            double stamBefore = engine.gearService().getOrCreate(pid, engine.statService().snapshot(pid)).stamina();
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 22L, 22L, 1L, CombatChannelConstants.MOVE_MASK_RIGHT,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_ROLL, 0f, 0f, 0, 0, 0), 22L, 1L);

            assertTrue(engine.clashResolver().isCrossCounterWindowOpen(pid, 22L),
                    "Narrow manual dodge opened Cross Counter window");

            // Now AutoDodgeService must NOT trigger or consume 10.0 stamina for that same attack
            AutoDodgeDecision dec = autoDodge.evaluateTick(
                    pid, engine.statService().snapshot(pid), 1.8, 0.0, 0.0, false, 23L, TerrainSafetyProbe.flat(0.0));
            assertTrue(dec != null && !dec.dodged(), "Auto-dodge suppressed by manual dodge");
            assertEquals(AutoDodgeFailureReason.MANUAL_DODGE_OVERRIDE, dec.failureReason(),
                    "Structured MANUAL_DODGE_OVERRIDE logged");
            assertEquals(stamBefore, engine.gearService().get(pid).stamina(), 1e-6,
                    "Auto-dodge did NOT spend stamina when manual dodge took priority");
        }
    }

    private static void testAutoDodgeFailureReasonsAndRealHit() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d4_fail_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TelegraphService teleSvc = proto.telegraphService();
            AutoDodgeService autoDodge = proto.autoDodgeService();

            UUID pid = UUID.randomUUID();
            rt.profileService().createOrLoad(pid);
            engine.statService().setTrialBaseStat(pid, CombatStatType.REACTION, 20.0);
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 20.0);
            var stats = engine.statService().snapshot(pid);

            // 1. WALL_BLOCKED (W1 Zone 2 walled box surrounding player inside shockwave)
            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.WIDE_SHOCKWAVE,
                    800.0, 81.0, 668.5, 0.0f, 10L, 0);
            ConfigurableTerrainProbe walledBox = new ConfigurableTerrainProbe(81.0)
                    .addWall(797.0, 81.0, 667.0, 804.0, 84.0, 667.8)  // North wall
                    .addWall(797.0, 81.0, 670.0, 804.0, 84.0, 670.8)  // South wall
                    .addWall(796.5, 81.0, 667.0, 797.3, 84.0, 670.8)  // West end wall
                    .addWall(803.7, 81.0, 667.0, 804.5, 84.0, 670.8); // East end wall
            AutoDodgeDecision wallFail = autoDodge.evaluateTick(pid, stats, 800.0, 81.0, 668.5, false, 29L, walledBox);
            assertTrue(wallFail != null && !wallFail.dodged(), "Walled player cannot auto-dodge");
            assertEquals(AutoDodgeFailureReason.WALL_BLOCKED, wallFail.failureReason(), "Records WALL_BLOCKED");

            // Verify real hit lands when auto-dodge fails
            double defBefore = rt.defenseService().getDefense(pid);
            engine.damageRouter().applyDedicatedHit(
                    UUID.randomUUID(), pid, 10.0, com.isekai.rpg.defense.HitLocation.TORSO,
                    ArmorGrade.NONE_SHIRT, true, 1.0, new com.isekai.combat.shared.joint.JointTransform.Vec3f(0f, 0f, 1f));
            assertTrue(rt.defenseService().getDefense(pid) < defBefore, "Blocked defender takes real hit");

            // 2. CLIFF_OR_AIR_DROP (narrow platform surrounded by cliff drop)
            ConfigurableTerrainProbe cliffIsland = new ConfigurableTerrainProbe(81.0)
                    .addCliffDropZone(-10.0, -10.0, 10.0, -0.5)
                    .addCliffDropZone(-10.0, 0.5, 10.0, 10.0)
                    .addCliffDropZone(-10.0, -10.0, -0.5, 10.0)
                    .addCliffDropZone(0.5, -10.0, 10.0, 10.0);
            teleSvc.onEpisodeReset();
            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.WIDE_SHOCKWAVE,
                    0.0, 81.0, 0.0, 0.0f, 40L, 0);
            AutoDodgeDecision cliffFail = autoDodge.evaluateTick(pid, stats, 0.0, 81.0, 0.0, false, 59L, cliffIsland);
            assertTrue(cliffFail != null && !cliffFail.dodged(), "Cliff-surrounded player cannot auto-dodge");
            assertEquals(AutoDodgeFailureReason.CLIFF_OR_AIR_DROP, cliffFail.failureReason(), "Records CLIFF_OR_AIR_DROP");

            // 3. OVERLAPPING_AOE_TRAPPED (Zone 4 dual giant overlapping circles covering all walkable exits)
            teleSvc.onEpisodeReset();
            teleSvc.spawnDualOverlapAtOrigins(1L, UUID.randomUUID(), "DUAL_TRAP",
                    810.0, 81.0, 648.0,
                    810.0, 81.0, 654.0,
                    7.5, 70L, 14, 2, 0);
            AutoDodgeDecision overlapFail = autoDodge.evaluateTick(
                    pid, stats, 810.0, 81.0, 651.0, false, 83L, TerrainSafetyProbe.flat(81.0));
            assertTrue(overlapFail != null && !overlapFail.dodged(), "Overlapping AoE trap blocks safe exit");
            assertEquals(AutoDodgeFailureReason.OVERLAPPING_AOE_TRAPPED, overlapFail.failureReason(),
                    "Records OVERLAPPING_AOE_TRAPPED");

            // 4. INSUFFICIENT_STAMINA (0 stamina)
            teleSvc.onEpisodeReset();
            teleSvc.spawnPatternTelegraphs(1L, UUID.randomUUID(), HamletIronGolemPattern.WIDE_SHOCKWAVE,
                    0.0, 0.0, 0.0, 0.0f, 100L, 0);
            engine.gearService().getOrCreate(pid, stats).setStamina(0.0);
            AutoDodgeDecision stamFail = autoDodge.evaluateTick(
                    pid, stats, 3.8, 0.0, 0.0, false, 119L, TerrainSafetyProbe.flat(0.0));
            assertTrue(stamFail != null && !stamFail.dodged(), "0 stamina rejects auto-dodge");
            assertEquals(AutoDodgeFailureReason.INSUFFICIENT_STAMINA, stamFail.failureReason(),
                    "Records INSUFFICIENT_STAMINA");

            // 5. STAGGERED_OR_LOCKED
            engine.gearService().resetStaminaFull(pid, stats);
            AutoDodgeDecision stagFail = autoDodge.evaluateTick(
                    pid, stats, 3.8, 0.0, 0.0, true, 119L, TerrainSafetyProbe.flat(0.0));
            assertTrue(stagFail != null && !stagFail.dodged(), "Staggered/locked rejects auto-dodge");
            assertEquals(AutoDodgeFailureReason.STAGGERED_OR_LOCKED, stagFail.failureReason(),
                    "Records STAGGERED_OR_LOCKED");

            // 6. REACTION_TOO_LOW
            engine.statService().setTrialBaseStat(pid, CombatStatType.REACTION, 8.0);
            AutoDodgeDecision reactFail = autoDodge.evaluateTick(
                    pid, engine.statService().snapshot(pid), 3.8, 0.0, 0.0, false, 119L, TerrainSafetyProbe.flat(0.0));
            assertTrue(reactFail != null && !reactFail.dodged(), "Low reaction rejects auto-dodge");
            assertEquals(AutoDodgeFailureReason.REACTION_TOO_LOW, reactFail.failureReason(),
                    "Records REACTION_TOO_LOW");
        }
    }
}
