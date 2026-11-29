package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.CombatResolverService;
import com.isekai.rpg.combat.CombatStateService;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaService.GearChangeResult;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3a unit tests for B7 (9-stat + Control + extraStats isolation), B1 (gears/caps/stamina/0-lock),
 * and B2 (~0.2s / 4-tick input buffer + multi-step cost + stagger/episode purge).
 */
public final class M3aStatsAndGearStaminaTest {

    private M3aStatsAndGearStaminaTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3a.Stats.nineStatsControlFormulaOverrideAndExtraStatsIsolation",
                M3aStatsAndGearStaminaTest::testNineStatsAndExtraStatsIsolation);
        register(list, "M3a.Gear.capsEfficiencyDrainAutoDownshiftAndZeroStaminaLock",
                M3aStatsAndGearStaminaTest::testGearCapsEfficiencyDrainAndZeroLock);
        register(list, "M3a.Gear.immediateApplyFourTickBufferMultiStepAndInvariance",
                M3aStatsAndGearStaminaTest::testInputBufferAndMultiStepCost);
        register(list, "M3a.Gear.sameMomentBufferFlushBeforeDashAndAttackInProcessInputFrame",
                M3aStatsAndGearStaminaTest::testSameMomentBufferFlushBeforeDashAndAttack);
        return list;
    }

    private static void testNineStatsAndExtraStatsIsolation() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_stats_");
        UUID playerId = UUID.randomUUID();

        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertTrue(rt.classService().selectStarterClass(playerId, "SWORDSMAN"), "SWORDSMAN selected");
            PlayerRpgProfile profile = rt.profileService().createOrLoad(playerId);
            assertTrue(profile.getExtraStats().isEmpty(), "SWORDSMAN extraStats must remain empty");

            CombatStatService stats = new CombatStatService(rt.profileService());
            stats.setTrialBaseStat(playerId, CombatStatType.DEX, 20.0);
            stats.setTrialBaseStat(playerId, CombatStatType.STR, 17.0); // base 17 + SWORDSMAN 3 = 20.0
            stats.setTrialBaseStat(playerId, CombatStatType.AGI, 10.0);
            stats.setTrialBaseStat(playerId, CombatStatType.MANA, 25.0);
            stats.setTrialBaseStat(playerId, CombatStatType.REACTION, 18.0);
            stats.setTrialBaseStat(playerId, CombatStatType.INSIGHT, 22.0);

            CombatStatSnapshot snap = stats.snapshot(playerId);
            double expectedControl = 0.70 * 20.0 + 0.15 * 20.0 + 0.15 * 10.0; // 14 + 3 + 1.5 = 18.5
            assertEquals(expectedControl, snap.derivedControl(), 1e-9, "Derived Control formula exact");
            assertEquals(expectedControl, snap.effectiveControl(), 1e-9, "Effective Control matches derived");
            assertFalse(snap.controlOverridden(), "Not overridden initially");
            assertEquals(25.0, snap.mana(), 1e-9, "MANA stored and readable");
            assertEquals(18.0, snap.reaction(), 1e-9, "Reaction updated");
            assertEquals(22.0, snap.insight(), 1e-9, "Insight updated");

            // Temporary Control override & clear
            stats.setTempControlOverride(playerId, 30.0);
            CombatStatSnapshot overridden = stats.snapshot(playerId);
            assertTrue(overridden.controlOverridden(), "Override flag set");
            assertEquals(30.0, overridden.effectiveControl(), 1e-9, "Effective Control reflects override");
            assertEquals(expectedControl, overridden.derivedControl(), 1e-9, "Derived Control preserved underneath");

            stats.clearTempControlOverride(playerId);
            CombatStatSnapshot restored = stats.snapshot(playerId);
            assertFalse(restored.controlOverridden(), "Override cleared");
            assertEquals(expectedControl, restored.effectiveControl(), 1e-9, "Control restored to derived formula");
            assertTrue(profile.getExtraStats().isEmpty(), "extraStats still empty after trial stat edits");
        }

        // Reload YAML persistence check for Reaction, Insight, MANA
        try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
            CombatStatService stats2 = new CombatStatService(rt2.profileService());
            CombatStatSnapshot reloaded = stats2.snapshot(playerId);
            assertEquals(18.0, reloaded.reaction(), 1e-9, "Reaction persisted across YAML reload");
            assertEquals(22.0, reloaded.insight(), 1e-9, "Insight persisted across YAML reload");
            assertEquals(25.0, reloaded.mana(), 1e-9, "MANA persisted across YAML reload");
        }

        // Legacy YAML without combatStats defaults Reaction & Insight cleanly to 10.0
        UUID legacyId = UUID.randomUUID();
        Path legacyFile = dir.resolve("players").resolve(legacyId + ".yml");
        Map<String, Object> legacyRoot = Map.of(
                "playerId", legacyId.toString(),
                "level", 1,
                "stats", Map.of("STR", 12.0, "AGI", 10.0, "MANA", 10.0, "VIT", 10.0, "DEX", 10.0, "DEF", 10.0)
        );
        Files.writeString(legacyFile, new Yaml().dump(legacyRoot), StandardCharsets.UTF_8);
        try (IsekaiRpgRuntime rt3 = IsekaiRpgRuntime.create(dir)) {
            CombatStatService stats3 = new CombatStatService(rt3.profileService());
            CombatStatSnapshot legacySnap = stats3.snapshot(legacyId);
            assertEquals(10.0, legacySnap.reaction(), 1e-9, "Legacy YAML defaults Reaction to 10.0");
            assertEquals(10.0, legacySnap.insight(), 1e-9, "Legacy YAML defaults Insight to 10.0");
        }
    }

    private static void testGearCapsEfficiencyDrainAndZeroLock() {
        // BVA on AGI / STR caps
        assertEquals(0, GearStaminaService.computeMaxGearForStat(7.9), "7.9 -> cap 0");
        assertEquals(1, GearStaminaService.computeMaxGearForStat(8.0), "8.0 -> cap 1");
        assertEquals(1, GearStaminaService.computeMaxGearForStat(13.9), "13.9 -> cap 1");
        assertEquals(2, GearStaminaService.computeMaxGearForStat(14.0), "14.0 -> cap 2");
        assertEquals(2, GearStaminaService.computeMaxGearForStat(21.9), "21.9 -> cap 2");
        assertEquals(3, GearStaminaService.computeMaxGearForStat(22.0), "22.0 -> cap 3");

        assertEquals(100.0, GearStaminaService.computeMaxStamina(10.0), 1e-9, "VIT=10 baseline 100 stamina");
        assertTrue(GearStaminaService.computeFuelEfficiency(22.0) < GearStaminaService.computeFuelEfficiency(10.0),
                "Higher stat gives better fuel efficiency (lower multiplier)");

        GearStaminaService gearSvc = new GearStaminaService();
        UUID id = UUID.randomUUID();
        CombatStatSnapshot highStats = new CombatStatSnapshot(
                22.0, 22.0, 22.0, 10.0, 10.0, 15.0, 10.0, 10.0, 17.1, 17.1, false, 10.0
        );
        GearStaminaState state = gearSvc.getOrCreate(id, highStats);
        assertEquals(100.0, state.stamina(), 1e-9, "Starts at 100 stamina");

        // Raise Speed=2, Power=1 immediately
        gearSvc.requestTargetGears(id, 2, 1, false, false, 1L, highStats);
        assertEquals(2, state.speedGear(), "Speed gear 2");
        assertEquals(1, state.powerGear(), "Power gear 1");
        double expectedStepCost = 2.0 * GearStaminaService.computeSpeedStepCost(22.0);
        assertEquals(100.0 - expectedStepCost, state.stamina(), 1e-6, "Charged 2 step-up costs");

        // Maintenance drain & auto-downshift near empty stamina
        state.setStamina(0.35);
        gearSvc.tick(id, highStats, false, false, false, false, 1L);
        assertTrue(state.stamina() < 0.35 && state.stamina() > 0.0, "Combined gear drain reduced stamina");

        // Set stamina below tier-2+tier-1 drain (but enough for lower tier) -> auto-downshifts cleanly
        double tier3Drain = GearStaminaService.computeTickMaintenanceDrain(3, 3, 22.0, 22.0);
        gearSvc.requestTargetGears(id, 3, 3, false, false, 1L, highStats);
        double tier1Drain = GearStaminaService.computeTickMaintenanceDrain(0, 1, 22.0, 22.0);
        state.setStamina(tier1Drain + 0.02);
        assertTrue(state.stamina() < tier3Drain, "Setup stamina below (3,3) drain");
        gearSvc.tick(id, highStats, false, false, false, false, 1L);
        assertTrue(state.speedGear() + state.powerGear() <= 1, "Auto-downshifted to affordable tier");

        // Exhaust completely -> 0-stamina tier-0 lock
        state.setSpeedGear(1);
        state.setPowerGear(0);
        state.setStamina(0.01);
        gearSvc.tick(id, highStats, false, false, false, false, 1L);
        assertTrue(state.zeroStaminaLocked(), "Zero-stamina lock engaged");
        assertEquals(0, state.speedGear(), "Speed forced to tier 0");
        assertEquals(0, state.powerGear(), "Power forced to tier 0");
        assertEquals(CombatBalanceConfig.ZERO_STAMINA_MOVE_MULTIPLIER, gearSvc.moveSpeedMultiplier(id, highStats), 1e-5f,
                "0-stamina move speed = 0.45");
        assertFalse(gearSvc.canDash(id, highStats), "Dash rejected during 0-stamina lock");
        GearChangeResult raiseRejected = gearSvc.requestTargetGears(id, 1, 0, false, false, 1L, highStats);
        assertTrue(raiseRejected.rejected(), "Gear raise rejected during 0-stamina lock");

        // Regenerate at idle until >= 10.0 unlocks
        for (int t = 0; t < 30; t++) {
            gearSvc.tick(id, highStats, false, false, false, false, 1L);
        }
        assertFalse(state.zeroStaminaLocked(), "Unlocked after regenerating >= 10.0 stamina");
    }

    private static void testInputBufferAndMultiStepCost() {
        GearStaminaService gearSvc = new GearStaminaService();
        UUID id = UUID.randomUUID();
        CombatStatSnapshot stats = new CombatStatSnapshot(
                22.0, 22.0, 22.0, 10.0, 10.0, 15.0, 10.0, 10.0, 17.1, 17.1, false, 10.0
        );
        GearStaminaState state = gearSvc.getOrCreate(id, stats);

        // 1. Unlocked -> immediate apply
        GearChangeResult imm = gearSvc.handleGearDeltaCommand(id, 1, 1, 0x04, false, false, 1L, 1L, stats);
        assertTrue(imm.appliedNow() && !imm.buffered(), "Unlocked gear command applies immediately");
        assertEquals(1, state.speedGear(), "Immediate speed=1");
        assertEquals(1, state.powerGear(), "Immediate power=1");

        // 2. Locked -> buffers +2 multi-step speed gear for 4 ticks (~0.2s)
        double stamBeforeBuffer = state.stamina();
        GearChangeResult buf = gearSvc.handleGearDeltaCommand(id, 2, 0, 0x01, true, false, 1L, 1L, stats);
        assertTrue(buf.buffered() && !buf.appliedNow(), "Locked gear command buffered");
        assertEquals(1, state.speedGear(), "Current speed unchanged during lock");
        assertEquals(3, state.bufSpeedGear(), "Buffered target speed = 3");
        assertEquals(4, state.bufRemTicks(), "4-tick buffer window set");
        assertEquals(stamBeforeBuffer, state.stamina(), 1e-9, "No step cost charged while buffered");

        // Tick 1 & 2 while still locked -> buffer remains alive
        gearSvc.tick(id, stats, true, false, true, false, 1L);
        assertTrue(state.hasBufferedInput(), "Buffer still alive at tick 1");
        gearSvc.tick(id, stats, true, false, true, false, 1L);
        assertTrue(state.hasBufferedInput(), "Buffer still alive at tick 2");

        // Tick 3 unlocked -> buffered target 3 applies multi-step (1 -> 2 -> 3 = 2 steps)
        double stamBeforeApply = state.stamina();
        gearSvc.tick(id, stats, false, false, false, false, 1L);
        assertFalse(state.hasBufferedInput(), "Buffer consumed upon apply");
        assertEquals(3, state.speedGear(), "Multi-step climbed to tier 3");
        double expected2Steps = 2.0 * GearStaminaService.computeSpeedStepCost(22.0);
        // Subtract 1 tick maintenance drain at (3,1)
        double maint = GearStaminaService.computeTickMaintenanceDrain(3, 1, 22.0, 22.0);
        assertEquals(stamBeforeApply - expected2Steps - maint, state.stamina(), 1e-5,
                "Multi-step charged per actual tier climbed + tick drain");

        // 3. Buffer expiry after > 4 locked ticks
        gearSvc.requestTargetGears(id, 0, 0, false, false, 1L, stats);
        gearSvc.handleGearDeltaCommand(id, 2, 0, 0, true, false, 1L, 1L, stats);
        for (int t = 0; t < 4; t++) {
            gearSvc.tick(id, stats, true, false, true, false, 1L);
        }
        assertFalse(state.hasBufferedInput(), "Buffer expired cleanly after 4 locked ticks");
        gearSvc.tick(id, stats, false, false, false, false, 1L);
        assertEquals(0, state.speedGear(), "Expired buffer did NOT apply");

        // 4. Buffer clear on stagger & episodeGenId mismatch
        gearSvc.handleGearDeltaCommand(id, 1, 0, 0, true, false, 1L, 1L, stats);
        assertTrue(state.hasBufferedInput(), "Buffer set");
        gearSvc.tick(id, stats, true, true, true, false, 1L);
        assertFalse(state.hasBufferedInput(), "Critical stagger cleared buffer");

        gearSvc.handleGearDeltaCommand(id, 1, 0, 0, true, false, 1L, 1L, stats);
        gearSvc.tick(id, stats, false, false, false, false, 2L); // episode bumped to 2
        assertFalse(state.hasBufferedInput(), "Episode mismatch cleared buffer");
        assertEquals(0, state.speedGear(), "Stale-episode buffer did not apply");
    }

    private static void testSameMomentBufferFlushBeforeDashAndAttack() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_same_moment_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatResolverService resolver = (CombatResolverService) rt.combatService();
            CombatEngineService engine = new CombatEngineService(
                    rt.profileService(),
                    new CombatStatService(rt.profileService()),
                    new GearStaminaService(),
                    new CombatMovementService(),
                    new CombatStateService(),
                    new SkillRegistry(),
                    new BladeSweepEngine(),
                    new DirectDamageRouter(rt.defenseService(), rt.defaultDefenseService(), rt.profileService(), resolver),
                    resolver
            );
            UUID pid = UUID.randomUUID();
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 22.0);
            engine.statService().setTrialBaseStat(pid, CombatStatType.STR, 22.0);

            // 1. Start a slash and buffer speedGear +2, powerGear +2 while locked
            ActiveAttackState atk1 = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertTrue(atk1 != null, "Initial slash started");
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 1L, 1L, 1L, 0, 0, 0, 2, 2,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 1L, 1L);
            GearStaminaState gs = engine.gearService().get(pid);
            assertTrue(gs.hasBufferedInput(), "Gear buffered during active swing");
            assertEquals(0, gs.speedGear(), "Speed gear still 0 during swing");

            // Finish swing in stepActiveAttackSweep WITHOUT running tickEntityState yet
            atk1.setClipTick(100.0f);
            engine.stepActiveAttackSweep(pid, 5L, 0, 0, 0, 0f, 0f, List.of(), Integer.MAX_VALUE, null);
            assertFalse(engine.isActionLocked(pid), "Action unlocked right after swing finished");
            assertTrue(gs.hasBufferedInput(), "Buffer still pending before next tickEntityState");

            // Same-moment DASH_FORWARD (with speedGearCmd=0) flushes buffer (0->2) BEFORE dash (2->1)!
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 5L, 5L, 1L, 0, CombatChannelConstants.DASH_FORWARD, 0, 0, 0,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 5L, 1L);
            assertFalse(gs.hasBufferedInput(), "Buffered gear flushed at start of processInputFrame");
            assertEquals(2, gs.powerGear(), "Buffered powerGear=2 applied at same moment as dash");
            assertEquals(2, engine.movementService().get(pid).launchSpeedGear(),
                    "Dash launched at buffered speedGear=2 (before dropping 2->1)");
            assertEquals(1, gs.speedGear(), "Dash lowered flushed speedGear from 2 to 1");

            // 2. Same-moment flush before new SLASH attack snapshots buffered gear onto the new attack
            engine.onEpisodeReset();
            ActiveAttackState atk2 = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 5, 11L, 11L, 1L, 0, 0, 0, 3, 3,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 11L, 1L);
            atk2.setClipTick(100.0f);
            engine.stepActiveAttackSweep(pid, 15L, 0, 0, 0, 0f, 0f, List.of(), Integer.MAX_VALUE, null);

            ActiveAttackState atk3 = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 6, 15L, 15L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 15L, 1L);
            assertTrue(atk3 != null, "Follow-up slash started");
            assertEquals(3, atk3.snapshotSpeedGear(), "Follow-up slash snapshotted flushed speedGear=3");
            assertEquals(3, atk3.snapshotPowerGear(), "Follow-up slash snapshotted flushed powerGear=3");
        }
    }
}
