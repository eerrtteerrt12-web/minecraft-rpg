package com.isekai.rpg;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.pve.GolemCombatOptions;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentState;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.combat.sync.CombatMessengerService.SessionSyncState;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.EntityIntelligenceRegistry;
import com.isekai.rpg.entity.HamletIronGolemPattern;
import com.isekai.rpg.entity.WorldDoomCounterService;
import com.isekai.rpg.trial.V1CombatGate;
import com.isekai.rpg.trial.V1TrialToolsService;
import com.isekai.rpg.trial.V1TrialToolsService.ActionResult;
import com.isekai.rpg.trial.V1TrialToolsService.PaperBridge;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Husk;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M5 Unit Tests covering V1-1..V1-4 & cross-track wire alignment.
 */
public final class M5V1TrialToolsTest {

    private M5V1TrialToolsTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M5.V1Gate.blocksEvenOpOnV2AndChecksWorldMatch",
                M5V1TrialToolsTest::testV1GateBlocksEvenOpOnV2AndChecksWorld);
        register(list, "M5.Isolation.v1PlayersDirectoryAndDoomNoopIsolatedFromV2",
                M5V1TrialToolsTest::testV1ProfileAndDoomIsolation);
        register(list, "M5.Wire.episodeGenIncrementResetsLastProcessedSeqAndPreservesHash",
                M5V1TrialToolsTest::testEpisodeGenResetsLastProcessedSeqAndFlags);
        register(list, "M5.Wire.v1DiagPacketsRoundTripAndBounds",
                M5V1TrialToolsTest::testV1DiagPacketsRoundTripAndBounds);
        register(list, "M5.V1_2.eightStatEditValidationControlOverrideAndChogosokUnlock",
                M5V1TrialToolsTest::testStatEditValidationControlAndPresets);
        register(list, "M5.V1_2.golemOptionsEditorAndPresets",
                M5V1TrialToolsTest::testGolemOptionsEditorAndTrialState);
        register(list, "M5.V1_3.sixIndependentResetsAtomicEpisodeResetAndUnemployedReset",
                M5V1TrialToolsTest::testResetsAtomicEpisodeAndUnemployed);
        register(list, "M5.V1_4.judgmentLogAuthGateAndScenarioLauncher3rdJoinerAndGolemInterrupt",
                M5V1TrialToolsTest::testScenarioLauncherAndLogBatch);
        register(list, "M5.Remediation.patternsPresetIsolationHumanoidPersistenceAndLogPagination",
                M5V1TrialToolsTest::testRemediationPatternsIsolationPersistenceAndPagination);
        register(list, "M5.QA.inputResultUseItemOverlappingAoeAndScriptedHumanoid",
                M5V1TrialToolsTest::testQaInputResultUseItemOverlappingAoeAndScriptedHumanoid);
        register(list, "M5.QA.paperHuskTeleportOnLeaveStartAndPositionForPvpPreventsSnapBack",
                M5V1TrialToolsTest::testPaperHuskTeleportPreventsSnapBack);
        return list;
    }

    private static void testV1GateBlocksEvenOpOnV2AndChecksWorld() {
        assertEquals(V1CombatGate.REASON_V1_DISABLED,
                V1CombatGate.checkAccess(true, false, true,
                        V1CombatGate.DEFAULT_V1_WORLD, V1CombatGate.DEFAULT_V1_WORLD),
                "V2 trial.enabled=true but v1-combat-tools.enabled=false must block OP");
        assertFalse(V1CombatGate.isV1ToolsEnabled(true, false), "v1 tools must require both flags");
        assertFalse(V1CombatGate.isV1ToolsEnabled(false, true), "v1 tools must require trial.enabled");
        assertTrue(V1CombatGate.isV1ToolsEnabled(true, true), "v1 tools allowed when both enabled");

        assertEquals(V1CombatGate.REASON_MISSING_PERMISSION,
                V1CombatGate.checkAccess(true, true, false,
                        V1CombatGate.DEFAULT_V1_WORLD, V1CombatGate.DEFAULT_V1_WORLD),
                "missing isekai.rpg.dev must be denied");

        assertEquals(V1CombatGate.REASON_NOT_IN_TRIAL_WORLD,
                V1CombatGate.checkAccess(true, true, true,
                        V1CombatGate.DEFAULT_V1_WORLD, "world_three_continents"),
                "non-trial world must be denied");

        assertTrue(V1CombatGate.checkAccess(true, true, true,
                V1CombatGate.DEFAULT_V1_WORLD, V1CombatGate.DEFAULT_V1_WORLD) == null,
                "authorized player in V1 world must pass gate");
    }

    private static void testV1ProfileAndDoomIsolation() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_isolation_");
        UUID playerId = UUID.randomUUID();
        try (IsekaiRpgRuntime v1Runtime = IsekaiRpgRuntime.create(
                dir, PlayerRpgProfile.DEFAULT_MAX_LEVEL, M5V1TrialToolsTest.class.getClassLoader(), "v1-trial/players")) {
            assertTrue(v1Runtime.isV1IsolatedMode(), "V1 runtime must report isolated mode");
            assertEquals("v1-trial/players", v1Runtime.playersSubdir(), "playersSubdir mismatch");
            v1Runtime.profileService().createOrLoad(playerId);
            v1Runtime.profileService().save(playerId);
            assertTrue(Files.exists(dir.resolve("v1-trial").resolve("players").resolve(playerId + ".yml")),
                    "V1 profile must save under v1-trial/players");
            assertFalse(Files.exists(dir.resolve("players").resolve(playerId + ".yml")),
                    "V2 players dir must remain untouched");
        }

        Path doomDir = dir.resolve("v1-trial");
        WorldDoomCounterService doom = new WorldDoomCounterService(doomDir, new EntityIntelligenceRegistry(), true);
        doom.recordEntityDeath("VILLAGER");
        doom.setThreshold(5);
        doom.save();
        assertEquals(0L, doom.getCounterSnapshot().sentientDeaths(), "readOnlyNoop doom counter must remain 0");
        assertFalse(Files.exists(doomDir.resolve(WorldDoomCounterService.PRIMARY_STATE_FILE)),
                "readOnlyNoop must not write doom-state.yml");
    }

    private static void testEpisodeGenResetsLastProcessedSeqAndFlags() {
        assertEquals(0x47d2dea5414d3125L, JointMotionSchema.JOINT_LAYOUT_HASH, "JOINT_LAYOUT_HASH must stay fixed");
        assertEquals(0x08, CombatChannelConstants.SNAP_FLAG_SHEATHING, "SNAP_FLAG_SHEATHING must be 0x08");
        assertEquals(0x10, CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER, "SNAP_FLAG_CRITICAL_STAGGER must be 0x10");

        CombatMessengerService msg = new CombatMessengerService();
        msg.setCurrentServerTick(50L);
        UUID player = UUID.randomUUID();
        assertTrue(msg.handleHandshake(player, new C2sHandshake(
                JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH)).accepted(),
                "handshake should be accepted");

        long gen1 = msg.getCurrentEpisodeGenId();
        InputValidationResult ok1 = msg.validateInputFrame(player, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 10, 50L, 51L, gen1,
                0, 0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
        assertTrue(ok1.accepted(), "seq=10 in gen1 should be accepted");

        msg.setCurrentServerTick(51L);
        InputValidationResult dup = msg.validateInputFrame(player, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 51L, 52L, gen1,
                0, 0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
        assertFalse(dup.accepted(), "lower seq in same gen must be rejected");
        assertEquals(CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ, dup.rejectReason(),
                "rejectReason should be REJECT_DUPLICATE_OR_OLD_SEQ");

        long gen2 = msg.incrementEpisodeGenId();
        assertEquals(gen1 + 1, gen2, "episodeGenId must increment");
        SessionSyncState session = msg.getSession(player);
        assertTrue(session != null, "session must exist");
        assertEquals(-1, session.getLastProcessedSeq(), "lastProcessedSeq must reset to -1 on episode increment");

        msg.setCurrentServerTick(52L);
        InputValidationResult stale = msg.validateInputFrame(player, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 52L, 53L, gen1,
                0, 0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
        assertFalse(stale.accepted(), "old gen1 must fail as stale");
        assertEquals(CombatChannelConstants.REJECT_STALE_EPISODE, stale.rejectReason(), "expected REJECT_STALE_EPISODE");

        msg.setCurrentServerTick(53L);
        InputValidationResult postReset = msg.validateInputFrame(player, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 53L, 54L, gen2,
                0, 0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
        assertTrue(postReset.accepted(), "post-reset seq=1 with new episodeGenId must be accepted");
    }

    private static void testV1DiagPacketsRoundTripAndBounds() {
        UUID target = UUID.randomUUID();
        C2sV1ToolAction act = new C2sV1ToolAction(
                JointMotionSchema.SCHEMA_VERSION, 99L, "STAT_SET", target, "DEX", 20.5, "", false);
        assertEquals(act, CombatPacketCodec.decode(CombatPacketCodec.encode(act)), "0x05 roundtrip");

        C2sV1RequestState req = new C2sV1RequestState(JointMotionSchema.SCHEMA_VERSION, 12L, 16, target);
        assertEquals(req, CombatPacketCodec.decode(CombatPacketCodec.encode(req)), "0x06 roundtrip");

        S2cV1ToolAck ack = new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, 99L, 3L, true, "", "DEX=20.5");
        assertEquals(ack, CombatPacketCodec.decode(CombatPacketCodec.encode(ack)), "0x8A roundtrip");

        List<Double> s8 = List.of(10.0, 12.0, 10.0, 15.0, 20.0, 10.0, 14.0, 18.0);
        List<Double> g7 = List.of(18.0, 10.0, 30.0, 10.0, 14.0, 10.0, 10.0);
        S2cV1TrialState ts = new S2cV1TrialState(
                JointMotionSchema.SCHEMA_VERSION, 3L, true, true,
                "HUMANOID_PVP", "apprentice_swordsman", 1, 115L, 120L,
                "baseline", target, 1, false,
                s8, s8, 12.0, 17.0, 17.0, false, true, 16.0,
                s8, 12.0, 17.0,
                "HAMLET_GOLEM_BLADE_SLASH", 2, 1, true, true, true, false, "AUTO",
                120.0, 0.45, 100.0, 1.5, 0b101, g7, 7, CombatChannelConstants.CIRCLE_ACTIVE, "ok"
        );
        assertEquals(ts, CombatPacketCodec.decode(CombatPacketCodec.encode(ts)), "0x8B roundtrip");

        JudgmentLogWireEntry entry = new JudgmentLogWireEntry(
                1L, 3L, "baseline", 250L, "CLASH", UUID.randomUUID(), target,
                "ACTIVE", "TORSO", true, "EQUAL_CLASH", false,
                50.0, 42.0, 100.0, 96.0, false, "NONE", 7L, CombatChannelConstants.CIRCLE_ACTIVE,
                12.0, 17.0, "test_detail"
        );
        S2cV1JudgmentLogBatch batch = new S2cV1JudgmentLogBatch(
                JointMotionSchema.SCHEMA_VERSION, 3L, false, 1, List.of(entry));
        assertEquals(batch, CombatPacketCodec.decode(CombatPacketCodec.encode(batch)), "0x8C roundtrip");

        List<JudgmentLogWireEntry> tooMany = new ArrayList<>();
        for (int i = 0; i < CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES + 1; i++) {
            tooMany.add(entry);
        }
        assertThrows(IllegalArgumentException.class, () -> CombatPacketCodec.encode(
                new S2cV1JudgmentLogBatch(JointMotionSchema.SCHEMA_VERSION, 3L, false, tooMany.size(), tooMany)),
                "batch > 32 entries must throw");
    }

    private static void testStatEditValidationControlAndPresets() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_v1_2_stats_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);

            UUID p = UUID.randomUUID();
            rt.profileService().createOrLoad(p);
            int levelBefore = rt.profileService().createOrLoad(p).getLevel();

            String[] keys = {"STR", "AGI", "MANA", "VIT", "DEX", "DEF", "REACTION", "INSIGHT"};
            for (int i = 0; i < keys.length; i++) {
                ActionResult r = tools.setStat(p, keys[i], 20.0 + i);
                assertTrue(r.ok(), "editing " + keys[i] + " must succeed");
            }
            assertEquals(levelBefore, rt.profileService().createOrLoad(p).getLevel(), "editing stats must not level up");
            assertEquals(24.0, proto.engine().statService().snapshot(p).dex(), 1e-4, "DEX should equal 24.0");

            for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.5, 0.0, -5.0, 1001.0}) {
                ActionResult r = tools.setStat(p, "DEX", bad);
                assertFalse(r.ok(), "bad stat " + bad + " must be rejected");
                assertEquals("OUT_OF_RANGE_STAT", r.errorCode(), "expected OUT_OF_RANGE_STAT");
            }
            ActionResult badStr = tools.setStatFromString(p, "DEX", "not_a_number");
            assertFalse(badStr.ok(), "non-numeric string must fail");
            assertEquals("OUT_OF_RANGE_STAT", badStr.errorCode(), "expected OUT_OF_RANGE_STAT for non-numeric");
            assertEquals(24.0, proto.engine().statService().snapshot(p).dex(), 1e-4, "rejected edits must not mutate DEX");

            tools.setMode(p, "HUMANOID_PVP");
            UUID hum = tools.primaryHumanoidId();
            assertTrue(hum != null, "primary humanoid must be spawned");
            assertTrue(tools.setStat(hum, "REACTION", 22.0).ok(), "humanoid REACTION edit must succeed");
            assertEquals(22.0, proto.engine().statService().snapshot(hum).reaction(), 1e-4, "humanoid REACTION should be 22.0");

            assertTrue(tools.applyPreset(p, "control_below").ok(), "control_below preset must succeed");
            CombatStatSnapshot belowSnap = proto.engine().statService().snapshot(p);
            assertTrue(belowSnap.effectiveControl() < CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD,
                    "control_below must be strictly below CHOGOSOK threshold");

            assertTrue(tools.applyPreset(p, "control_at").ok(), "control_at preset must succeed");
            CombatStatSnapshot atSnap = proto.engine().statService().snapshot(p);
            assertTrue(atSnap.effectiveControl() >= CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD - 1e-9,
                    "control_at must reach CHOGOSOK threshold");

            assertTrue(tools.setControlOverride(p, 5.0).ok(), "control override must succeed");
            CombatStatSnapshot ovrSnap = proto.engine().statService().snapshot(p);
            assertTrue(ovrSnap.controlOverridden(), "controlOverridden flag must be true");
            assertEquals(5.0, ovrSnap.effectiveControl(), 1e-4, "overridden control must be 5.0");

            assertTrue(tools.clearControlOverride(p).ok(), "control clear must succeed");
            CombatStatSnapshot restoredSnap = proto.engine().statService().snapshot(p);
            assertFalse(restoredSnap.controlOverridden(), "controlOverridden must be cleared");
            assertEquals(restoredSnap.derivedControl(), restoredSnap.effectiveControl(), 1e-4,
                    "clearing override must restore derived Control formula value");
        }
    }

    private static void testGolemOptionsEditorAndTrialState() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_v1_2_golem_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);

            UUID p = UUID.randomUUID();
            assertTrue(tools.setMode(p, "GOLEM_PVE").ok(), "enter GOLEM_PVE");

            assertTrue(tools.setGolemOption("locked_pattern", 0, "HAMLET_GOLEM_BLADE_SLASH", false).ok(), "lock pattern");
            assertTrue(tools.setGolemOption("power_gear_override", 2, "", false).ok(), "power gear override");
            assertTrue(tools.setGolemOption("weaponed", 0, "true", true).ok(), "weaponed true");
            assertTrue(tools.setGolemOption("base_dodge_ai", 0, "false", false).ok(), "dodge ai false");
            assertTrue(tools.setGolemOption("shell_hardness", 0.70, "", false).ok(), "shell hardness 0.70");
            assertTrue(tools.setGolemOption("vital_mask", 5, "", false).ok(), "vital mask 5");
            assertTrue(tools.setGolemOption("seed", 4242, "", false).ok(), "seed 4242");

            GolemCombatOptions opts = proto.golemCombatService().options();
            assertEquals("HAMLET_GOLEM_BLADE_SLASH", opts.lockedPatternId(), "lockedPatternId");
            assertEquals(2, opts.golemPowerGearOverride(), "golemPowerGearOverride");
            assertTrue(opts.weaponedVariant(), "weaponedVariant");
            assertFalse(opts.baseFormDodgeAiEnabled(), "baseFormDodgeAiEnabled");
            assertEquals(0.70, opts.shellHardness(), 1e-4, "shellHardness");
            assertEquals(5, opts.exposedVitalMask(), "exposedVitalMask");
            assertEquals(4242L, proto.golemCombatService().patternSeed(), "patternSeed");

            S2cV1TrialState ts = tools.buildTrialStatePacket(p, true, true, "ok");
            assertTrue(ts.v1ToolsEnabled(), "ts.v1ToolsEnabled");
            assertTrue(ts.authorized(), "ts.authorized");
            assertEquals("GOLEM_PVE", ts.activeMode(), "ts.activeMode");
            assertEquals("HAMLET_GOLEM_BLADE_SLASH", ts.golemLockedPatternId(), "ts.golemLockedPatternId");
            assertEquals(2, ts.golemPowerGearOverride(), "ts.golemPowerGearOverride");
            assertTrue(ts.golemWeaponed(), "ts.golemWeaponed");
            assertEquals(0.70, ts.golemShellHardness(), 1e-4, "ts.golemShellHardness");
            assertEquals(5, ts.golemExposedVitalMask(), "ts.golemExposedVitalMask");
        }
    }

    private static void testResetsAtomicEpisodeAndUnemployed() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_v1_3_resets_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);

            UUID p = UUID.randomUUID();
            PlayerRpgProfile prof = rt.profileService().createOrLoad(p);
            assertTrue(tools.advanceSwordsman(p).ok(), "advance swordsman");
            assertEquals("SWORDSMAN", rt.profileService().createOrLoad(p).getActiveClassId(), "class is swordsman");

            assertTrue(tools.setStat(p, "STR", 35.0).ok(), "set custom STR=35");

            CombatEngineService engine = proto.engine();
            GearStaminaState gs = engine.gearService().getOrCreate(p, engine.statService().snapshot(p));
            prof.setCurrentHp(15.0);
            prof.setCurrentDefense(12.0);
            gs.setStamina(4.0);
            gs.setSpeedGear(3);
            gs.setPowerGear(2);

            assertTrue(tools.resetResources(p, List.of("hp")).ok(), "reset hp");
            assertEquals(prof.humanMaxHp(), rt.profileService().createOrLoad(p).getCurrentHp(), 1e-4, "hp restored");
            assertEquals(12.0, rt.profileService().createOrLoad(p).getCurrentDefense(), 1e-4, "defense stays 12");
            assertEquals(4.0, gs.stamina(), 1e-4, "stamina stays 4");

            assertTrue(tools.resetResources(p, List.of("speed_gear")).ok(), "reset speed_gear");
            assertEquals(0, gs.speedGear(), "speedGear reset to 0");
            assertEquals(2, gs.powerGear(), "powerGear stays 2");

            assertTrue(tools.resetResources(p, List.of("power_gear")).ok(), "reset power_gear");
            assertEquals(0, gs.powerGear(), "powerGear reset to 0");

            msg.setCurrentServerTick(100L);
            assertTrue(msg.handleHandshake(p, new C2sHandshake(
                    JointMotionSchema.SCHEMA_VERSION, "0.1.0", JointMotionSchema.JOINT_LAYOUT_HASH)).accepted(),
                    "handshake");
            long gBefore = msg.getCurrentEpisodeGenId();
            msg.validateInputFrame(p, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 8, 100L, 101L, gBefore,
                    0, 0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
            assertEquals(8, msg.getSession(p).getLastProcessedSeq(), "lastProcessedSeq is 8");

            assertTrue(tools.setGolemOption("seed", 777L, "", false).ok(), "set seed 777");
            ActionResult epRes = tools.resetEpisode(p);
            assertTrue(epRes.ok(), "episode reset succeeds");
            assertEquals(gBefore + 1, epRes.episodeGenId(), "episodeGenId incremented");
            assertEquals(-1, msg.getSession(p).getLastProcessedSeq(), "lastProcessedSeq reset to -1");
            assertEquals(prof.maxDefense(), rt.profileService().createOrLoad(p).getCurrentDefense(), 1e-4, "defense restored");
            assertEquals("SWORDSMAN", rt.profileService().createOrLoad(p).getActiveClassId(), "class preserved");
            assertEquals(35.0, rt.profileService().createOrLoad(p).getBaseStat(com.isekai.rpg.core.StatType.STR), 1e-4, "raw base STR=35 preserved");
            assertEquals(38.0, proto.engine().statService().snapshot(p).str(), 1e-4, "effective STR=38 (35 base + 3 swordsman) preserved");
            assertEquals(777L, proto.golemCombatService().patternSeed(), "seed preserved");

            assertTrue(tools.resetToUnemployed(p).ok(), "reset to unemployed");
            assertEquals("NONE", rt.profileService().createOrLoad(p).getActiveClassId(), "class reset to NONE");
        }
    }

    private static void testScenarioLauncherAndLogBatch() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_v1_4_scenario_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);

            UUID p = UUID.randomUUID();
            S2cV1ToolAck v2Denied = tools.handleToolAction(p, false, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 1L, "SCENARIO_CMD", null, "", 0.0, "3rd_join", false));
            assertFalse(v2Denied.ok(), "V2 OP must be blocked on 0x05");
            assertEquals(V1CombatGate.REASON_V1_DISABLED, v2Denied.errorCode(), "expected V1_TOOLS_DISABLED_ON_V2");

            S2cV1ToolAck unauthDenied = tools.handleToolAction(p, true, false, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 2L, "SCENARIO_CMD", null, "", 0.0, "3rd_join", false));
            assertFalse(unauthDenied.ok(), "missing dev perm must be blocked");
            assertEquals(V1CombatGate.REASON_MISSING_PERMISSION, unauthDenied.errorCode(), "expected MISSING_DEV_PERMISSION");

            msg.setCurrentServerTick(10L);
            assertTrue(tools.setMode(p, "HUMANOID_PVP").ok(), "enter HUMANOID_PVP");
            CombatCircleService circleSvc = proto.combatCircleService();
            circleSvc.recordCombatantPosition(p, V1TrialToolsService.PLAYER_PVP_PAD[0], V1TrialToolsService.PLAYER_PVP_PAD[1], V1TrialToolsService.PLAYER_PVP_PAD[2]);
            circleSvc.recordCombatantPosition(tools.primaryHumanoidId(), V1TrialToolsService.HUMANOID_PVP_PAD[0], V1TrialToolsService.HUMANOID_PVP_PAD[1], V1TrialToolsService.HUMANOID_PVP_PAD[2]);
            circleSvc.onPvpHitLanded(p, tools.primaryHumanoidId(), 10L, msg.getCurrentEpisodeGenId());
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circleSvc.circleStateFor(p), "circle is active");

            S2cV1ToolAck joinAck = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 3L, "SCENARIO_CMD", null, "", 0.0, "3rd_join", false));
            assertTrue(joinAck.ok(), "3rd_join succeeds");
            assertTrue(tools.thirdHumanoidId() != null, "3rd humanoid spawned");
            PvpCircleState c3 = circleSvc.getActiveCircleFor(p);
            assertTrue(c3 != null, "circle remains active after 3rd_join");
            assertEquals(3, c3.participantsView().size(), "circle must have all 3 participants");
            assertTrue(c3.hasParticipant(tools.thirdHumanoidId()), "3rd humanoid must remain in circle");
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, c3.state(), "circle state must be ACTIVE");
            double radiusBefore4t = c3.radius();
            circleSvc.tick(14L, msg.getCurrentEpisodeGenId());
            assertTrue(c3.radius() > radiusBefore4t && c3.radius() > 8.0,
                    "4-tick geometry cadence expands radius for 3 participants");

            assertTrue(tools.launchScenario(p, "3rd_leave", null, 0.0).ok(), "3rd_leave succeeds");
            assertTrue(tools.thirdHumanoidId() == null, "3rd humanoid despawned");

            assertTrue(tools.launchScenario(p, "golem_interrupt", null, 0.0).ok(), "golem_interrupt succeeds");
            assertTrue(proto.golemCombatService().activeGolemId() != null, "golem active");
            assertEquals(CombatChannelConstants.CIRCLE_PAUSED, circleSvc.circleStateFor(p), "circle paused on PvE interrupt");
            assertTrue(tools.launchScenario(p, "golem_resume", null, 0.0).ok(), "golem_resume succeeds");
            assertEquals(CombatChannelConstants.CIRCLE_ACTIVE, circleSvc.circleStateFor(p), "circle resumed");

            // Cold-start 3rd_join (when no circle existed yet)
            assertTrue(tools.launchScenario(p, "clear_scenario", null, 0.0).ok(), "clear_scenario");
            assertTrue(circleSvc.getActiveCircleFor(p) == null, "no active circle after clear");
            msg.setCurrentServerTick(20L);
            ActionResult coldJoin = tools.launchScenario(p, "3rd_join", null, 22.0);
            assertTrue(coldJoin.ok(), "cold-start 3rd_join succeeds");
            PvpCircleState coldCircle = circleSvc.getActiveCircleFor(p);
            assertTrue(coldCircle != null, "cold-start circle created");
            assertEquals(3, coldCircle.participantsView().size(), "cold-start 3rd_join has 3 participants");
            assertTrue(coldCircle.hasParticipant(tools.thirdHumanoidId()), "cold-start 3rd humanoid in circle");

            proto.judgmentLogService().record(
                    msg.getCurrentEpisodeGenId(), 200L, "TEST_EVENT", p, tools.primaryHumanoidId(),
                    CombatStatSnapshot.baseline(), CombatStatSnapshot.baseline(),
                    "ACTIVE", null, false, "NONE", false, 50.0, 50.0, 100.0, 100.0,
                    false, "NONE", 0L, 0, "v1_unit_test_entry");
            S2cV1JudgmentLogBatch unauthBatch = tools.buildJudgmentLogBatchPacket(true, false, 0L, 10, false);
            assertTrue(unauthBatch.entries().isEmpty(), "unauthorized batch must be empty");
            S2cV1JudgmentLogBatch authBatch = tools.buildJudgmentLogBatchPacket(true, true, 0L, 10, false);
            assertTrue(authBatch.entries().size() >= 1, "authorized batch has entries including real circle lifecycle events");
            assertEquals("TEST_EVENT", authBatch.entries().get(0).eventKind(), "most recent entry eventKind matches");
        }
    }

    private static void testRemediationPatternsIsolationPersistenceAndPagination() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_remediation_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);

            UUID p = UUID.randomUUID();
            rt.profileService().createOrLoad(p);

            // 1. Canonical golem patterns in presets & setGolemOption
            assertFalse(tools.presets().containsKey("golem_wide_quake"), "presets() exposes canonical IDs only");
            assertTrue(tools.presets().containsKey("golem_wide_shockwave"), "golem_wide_shockwave present");
            assertTrue(tools.presets().containsKey("golem_dual_overlap"), "golem_dual_overlap present");
            assertTrue(tools.setMode(p, "GOLEM_PVE").ok(), "enter GOLEM_PVE");
            for (V1TrialToolsService.ComparisonPreset preset : tools.presets().values()) {
                if (preset.patternId() != null) {
                    assertTrue(HamletIronGolemPattern.byId(preset.patternId()) != null,
                            "preset pattern must resolve: " + preset.patternId());
                    assertTrue(tools.applyPreset(p, preset.presetId()).ok(), "apply golem preset " + preset.presetId());
                    assertEquals(preset.patternId(), proto.golemCombatService().selectNextPattern().id(),
                            "selectNextPattern locked to " + preset.patternId());
                }
            }
            assertTrue(tools.applyPreset(p, "golem_wide_quake").ok(), "legacy alias golem_wide_quake maps cleanly");
            assertEquals("HAMLET_GOLEM_WIDE_SHOCKWAVE", proto.golemCombatService().options().lockedPatternId(),
                    "legacy alias resolves to HAMLET_GOLEM_WIDE_SHOCKWAVE");
            for (HamletIronGolemPattern pat : HamletIronGolemPattern.allPatterns()) {
                assertTrue(tools.setGolemOption("locked_pattern", 0, pat.id(), false).ok(),
                        "locked_pattern accepts " + pat.id());
                assertEquals(pat.id(), proto.golemCombatService().options().lockedPatternId(),
                        "lockedPatternId matches " + pat.id());
            }

            // 2. Single-variable preset isolation (no cross-preset carryover)
            assertTrue(tools.applyPreset(p, "armor_heavy").ok(), "apply armor_heavy");
            assertEquals(ArmorGrade.HEAVY, tools.getPresetArmor(p), "armor_heavy sets HEAVY");
            assertTrue(tools.applyPreset(p, "agi_high").ok(), "apply agi_high");
            assertEquals(ArmorGrade.LIGHT, tools.getPresetArmor(p), "agi_high resets armor back to LIGHT");
            assertEquals(24.0, proto.engine().statService().snapshot(p).agi(), 1e-4, "agi_high sets AGI=24");

            assertTrue(tools.applyPreset(p, "golem_blade_slash").ok(), "apply golem_blade_slash");
            assertEquals("HAMLET_GOLEM_BLADE_SLASH", proto.golemCombatService().options().lockedPatternId(), "locked slash");
            assertTrue(proto.golemCombatService().options().weaponedVariant(), "weaponed true");
            assertTrue(tools.applyPreset(p, "control_at").ok(), "apply control_at");
            assertTrue(proto.golemCombatService().options().lockedPatternId() == null, "golem pattern reset to AUTO");
            assertFalse(proto.golemCombatService().options().weaponedVariant(), "golem weaponed reset to false");
            assertEquals(10.0, proto.engine().statService().snapshot(p).agi(), 1e-4, "AGI reset to 10.0");

            assertTrue(tools.applyPreset(p, "armor_medium").ok(), "apply armor_medium");
            assertEquals(ArmorGrade.MEDIUM, tools.getPresetArmor(p), "armor_medium sets MEDIUM");
            assertEquals(10.0, proto.engine().statService().snapshot(p).dex(), 1e-4, "DEX reset to 10.0");

            // 3. Humanoid stat persistence across resetEpisode
            assertTrue(tools.setMode(p, "HUMANOID_PVP").ok(), "enter HUMANOID_PVP");
            UUID hum = tools.primaryHumanoidId();
            assertTrue(hum != null, "primary humanoid present");
            assertTrue(tools.setStat(hum, "STR", 26.0).ok(), "set humanoid STR=26");
            assertTrue(tools.setStat(hum, "DEF", 20.0).ok(), "set humanoid DEF=20");
            assertTrue(tools.resetEpisode(p).ok(), "resetEpisode succeeds");
            UUID newHum = tools.primaryHumanoidId();
            assertTrue(newHum != null, "respawned primary humanoid present");
            assertEquals(26.0, proto.engine().statService().snapshot(newHum).str(), 1e-4, "humanoid STR=26 retained across resetEpisode");
            assertEquals(20.0, proto.engine().statService().snapshot(newHum).def(), 1e-4, "humanoid DEF=20 retained across resetEpisode");
            assertEquals(150.0, proto.engine().targetDefenseRegistry().get(newHum).maxDefense(), 1e-4,
                    "humanoid maxDefense=150 scaled from DEF=20 retained");

            // 4. speed / power CLI aliases in resetResources
            GearStaminaState gs = proto.engine().gearService().getOrCreate(p, proto.engine().statService().snapshot(p));
            gs.setSpeedGear(2);
            gs.setPowerGear(3);
            assertTrue(tools.resetResources(p, List.of("speed")).ok(), "speed alias resets speedGear");
            assertEquals(0, gs.speedGear(), "speedGear reset to 0");
            assertEquals(3, gs.powerGear(), "powerGear untouched");
            assertTrue(tools.resetResources(p, List.of("power")).ok(), "power alias resets powerGear");
            assertEquals(0, gs.powerGear(), "powerGear reset to 0");

            // 5. Judgment log >32 gap-free forward & negative-sinceLogSeq backward pagination
            proto.judgmentLogService().clearAuthorized(true);
            for (int i = 1; i <= 60; i++) {
                proto.judgmentLogService().record(
                        msg.getCurrentEpisodeGenId(), 100L + i, "EVT_" + i, p, newHum,
                        CombatStatSnapshot.baseline(), CombatStatSnapshot.baseline(),
                        "ACTIVE", null, false, "NONE", false, 50.0, 50.0, 100.0, 100.0,
                        false, "NONE", 0L, 0, "entry_" + i);
            }
            S2cV1JudgmentLogBatch latest32 = tools.buildJudgmentLogBatchPacket(true, true, 0L, 32, false);
            assertEquals(32, latest32.entries().size(), "since=0 returns 32 newest entries");
            assertEquals(60, latest32.totalServerCount(), "totalServerCount=60");
            assertEquals("EVT_60", latest32.entries().get(0).eventKind(), "newest first at index 0");
            assertEquals("EVT_29", latest32.entries().get(31).eventKind(), "32nd newest at index 31");

            long seq10 = latest32.entries().get(0).entryId() - 50L; // entry 10
            S2cV1JudgmentLogBatch catchup1 = tools.buildJudgmentLogBatchPacket(true, true, seq10, 32, false);
            assertEquals(32, catchup1.entries().size(), "forward catchup slice returns 32 oldest unseen");
            assertEquals(seq10 + 32L, catchup1.entries().get(0).entryId(), "catchup1 newest unseen = seq10+32");
            assertEquals(seq10 + 1L, catchup1.entries().get(31).entryId(), "catchup1 oldest unseen = seq10+1");

            S2cV1JudgmentLogBatch catchup2 = tools.buildJudgmentLogBatchPacket(true, true, catchup1.entries().get(0).entryId(), 32, false);
            assertEquals(18, catchup2.entries().size(), "second forward catchup returns remaining 18 entries");
            assertEquals(seq10 + 50L, catchup2.entries().get(0).entryId(), "catchup2 ends at entry 60");

            long oldestNewestBatchId = latest32.entries().get(31).entryId(); // entry 29
            S2cV1JudgmentLogBatch olderPage = tools.buildJudgmentLogBatchPacket(true, true, -oldestNewestBatchId, 32, false);
            assertEquals(28, olderPage.entries().size(), "backward page returns remaining 28 older entries");
            assertEquals(oldestNewestBatchId - 1L, olderPage.entries().get(0).entryId(), "backward page starts at entry 28");
            assertEquals(oldestNewestBatchId - 28L, olderPage.entries().get(27).entryId(), "backward page ends at entry 1");
        }
    }

    private static void testQaInputResultUseItemOverlappingAoeAndScriptedHumanoid() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_qa_bridge_remed_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);
            UUID p = UUID.randomUUID();
            rt.profileService().createOrLoad(p);
            assertTrue(msg.handleHandshake(p, new C2sHandshake(
                    JointMotionSchema.SCHEMA_VERSION, "test-client", JointMotionSchema.JOINT_LAYOUT_HASH)).accepted(),
                    "handshake accepted");
            long gen = msg.getCurrentEpisodeGenId();

            // 1. Stale episode validation populates SessionSyncState + QA_QUERY_INPUT_RESULT
            msg.setCurrentServerTick(50L);
            InputValidationResult stale = msg.validateInputFrame(p, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 7, 50L, 50L, gen + 999L,
                    0, 0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0));
            assertFalse(stale.accepted(), "stale episode rejected");
            SessionSyncState sync = msg.getSession(p);
            assertEquals(CombatChannelConstants.REJECT_STALE_EPISODE, sync.getLastRejectedReason(), "sync tracks STALE_EPISODE");
            assertEquals(gen + 999L, sync.getLastRejectedEpisodeGenId(), "sync tracks rejected episodeGenId");

            S2cV1ToolAck staleQuery = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 1L, "QA_QUERY_INPUT_RESULT",
                    p, "player", 0.0,
                    "{\"target\":\"player\",\"action\":\"SLASH\",\"sentSeq\":7,\"sentEpisodeGenId\":" + (gen + 999L) + "}",
                    false));
            assertTrue(staleQuery.ok(), "QA_QUERY_INPUT_RESULT ok");
            assertTrue(staleQuery.detail().contains("\"rejectReason\":\"STALE_EPISODE_GEN_ID\""),
                    "stale query exposes STALE_EPISODE_GEN_ID: " + staleQuery.detail());

            // 2. Critical stagger -> CRITICAL_STAGGER_BLOCKED + QA_USE_ITEM still allowed
            proto.engine().staggerService().setThreshold(p, 50.0);
            proto.engine().staggerService().accumulateFromHit(
                    p, 100.0, 3, true, true, false,
                    CombatStatSnapshot.baseline(), CombatStatSnapshot.baseline(),
                    ArmorGrade.LIGHT, 1.5, 51L);
            assertTrue(proto.engine().isCriticallyStaggered(p), "player critically staggered");

            S2cV1ToolAck stagInputRes = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 2L, "QA_QUERY_INPUT_RESULT",
                    p, "player", 0.0, "{\"target\":\"player\",\"action\":\"SLASH\"}", false));
            assertTrue(stagInputRes.detail().contains("\"rejectReason\":\"CRITICAL_STAGGER_BLOCKED\""),
                    "critical stagger query reports CRITICAL_STAGGER_BLOCKED: " + stagInputRes.detail());
            assertTrue(stagInputRes.detail().contains("\"itemUseAllowed\":true"),
                    "critical stagger allows non-combat items: " + stagInputRes.detail());

            S2cV1ToolAck useItemRes = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 3L, "QA_USE_ITEM",
                    p, "player", 0.0, "{\"playerId\":\"player\",\"item\":\"BREAD\"}", false));
            assertTrue(useItemRes.ok() && useItemRes.detail().contains("\"itemUseAllowed\":true")
                            && useItemRes.detail().contains("\"consumed\":true"),
                    "QA_USE_ITEM succeeds during critical stagger: " + useItemRes.detail());

            // 3. Reset & QA_TRIGGER_GOLEM_PATTERN overlappingAoe -> OVERLAPPING_AOE_TRAPPED
            tools.resetEpisode(p);
            tools.resetResources(p, List.of("all"));
            proto.engine().staggerService().setThreshold(p, CombatBalanceConfig.STAGGER_THRESHOLD_BASE);
            tools.setStat(p, "REACTION", 20.0);
            gen = msg.getCurrentEpisodeGenId();
            msg.setCurrentServerTick(100L);
            tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 4L, "QA_SPAWN_GOLEM",
                    p, "golem", 0.0, "{\"consumeEgg\":false,\"gamemode\":\"SURVIVAL\"}", false));
            S2cV1ToolAck overlapRes = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 5L, "QA_TRIGGER_GOLEM_PATTERN",
                    p, "golem", 0.0,
                    "{\"patternId\":\"HAMLET_GOLEM_FRONT_SMASH\",\"autoDodgeAttempt\":true,\"overlappingAoe\":true,\"target\":\"player\"}",
                    false));
            assertTrue(overlapRes.ok() && overlapRes.detail().contains("\"autoDodgeReason\":\"OVERLAPPING_AOE_TRAPPED\""),
                    "overlappingAoe triggers OVERLAPPING_AOE_TRAPPED: " + overlapRes.detail());

            // 4. QA_SPAWN_HUMANOID with scriptedSequence + QA_ADVANCE_TICKS executes SLASH, THRUST, DEFLECT_BACK
            S2cV1ToolAck spawnHum = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 6L, "QA_SPAWN_HUMANOID",
                    p, "bot_seq", 0.0,
                    "{\"alias\":\"bot_seq\",\"scriptedSequence\":[{\"tick\":1,\"action\":\"SLASH\"},{\"tick\":16,\"action\":\"THRUST\"},{\"tick\":26,\"action\":\"DEFLECT_BACK\"}]}",
                    false));
            assertTrue(spawnHum.ok() && spawnHum.detail().contains("\"scriptedStepCount\":5"),
                    "QA_SPAWN_HUMANOID parses scriptedSequence steps: " + spawnHum.detail());

            tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 7L, "QA_ADVANCE_TICKS",
                    p, "", 1.0, "{\"ticks\":1}", false));
            S2cV1ToolAck botAt1 = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 8L, "QA_QUERY_FULL_STATE",
                    null, "bot_seq", 0.0, "{\"target\":\"bot_seq\"}", false));
            assertTrue(botAt1.detail().contains("BASIC_SLASH_HORIZ"), "tick 1 executed SLASH: " + botAt1.detail());

            tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 9L, "QA_ADVANCE_TICKS",
                    p, "", 15.0, "{\"ticks\":15}", false));
            S2cV1ToolAck botAt16 = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 10L, "QA_QUERY_FULL_STATE",
                    null, "bot_seq", 0.0, "{\"target\":\"bot_seq\"}", false));
            assertTrue(botAt16.detail().contains("FAST_THRUST"), "tick 16 executed THRUST: " + botAt16.detail());

            tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 11L, "QA_ADVANCE_TICKS",
                    p, "", 10.0, "{\"ticks\":10}", false));
            S2cV1ToolAck botAt26 = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 12L, "QA_QUERY_FULL_STATE",
                    null, "bot_seq", 0.0, "{\"target\":\"bot_seq\"}", false));
            assertTrue(botAt26.detail().contains("DEFLECT_BACK"), "tick 26 executed DEFLECT_BACK: " + botAt26.detail());
        }
    }

    private static void testPaperHuskTeleportPreventsSnapBack() throws Exception {
        Path dir = TestAssertions.createTempDir("m5_paper_husk_tp_");
        ClassLoader cl = M5V1TrialToolsTest.class.getClassLoader();
        Field serverField = Bukkit.class.getDeclaredField("server");
        serverField.setAccessible(true);
        Server prevServer = (Server) serverField.get(null);

        Map<UUID, Husk> husksById = new HashMap<>();
        Map<UUID, Location[]> huskLocById = new HashMap<>();
        Map<UUID, AtomicInteger> huskTeleportsById = new HashMap<>();

        World worldProxy = (World) Proxy.newProxyInstance(cl, new Class<?>[]{World.class}, (proxy, method, args) -> {
            if ("getName".equals(method.getName())) {
                return V1CombatGate.DEFAULT_V1_WORLD;
            }
            return defaultProxyValue(method.getReturnType());
        });

        Server serverProxy = (Server) Proxy.newProxyInstance(cl, new Class<?>[]{Server.class}, (proxy, method, args) -> {
            return switch (method.getName()) {
                case "getEntity" -> (args != null && args.length == 1 && args[0] instanceof UUID uid) ? husksById.get(uid) : null;
                case "getPlayer" -> null;
                case "getOnlinePlayers" -> List.of();
                case "getWorld" -> null;
                case "isPrimaryThread" -> true;
                case "getLogger" -> Logger.getLogger("M5PaperProxyTest");
                default -> defaultProxyValue(method.getReturnType());
            };
        });

        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            serverField.set(null, serverProxy);

            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            V1TrialToolsService tools = new V1TrialToolsService(rt, msg, proto);
            HumanoidPvpOpponentService oppSvc = proto.humanoidPvpOpponentService();
            CombatCircleService circleSvc = proto.combatCircleService();

            Field paperMapField = HumanoidPvpOpponentService.class.getDeclaredField("paperEntityToOpponent");
            paperMapField.setAccessible(true);
            @SuppressWarnings("unchecked")
            Map<UUID, UUID> paperEntityToOpponent = (Map<UUID, UUID>) paperMapField.get(oppSvc);

            tools.setPaperBridge(new PaperBridge() {
                @Override
                public HumanoidOpponentState spawnHumanoid(HumanoidOpponentConfig config) {
                    HumanoidOpponentState st = oppSvc.spawnHeadless(config);
                    UUID eid = st.opponentId();
                    Location[] locBox = new Location[]{new Location(worldProxy, config.startX(), config.startY(), config.startZ(), config.startYaw(), config.startPitch())};
                    AtomicInteger tpCount = new AtomicInteger(0);
                    Husk huskProxy = (Husk) Proxy.newProxyInstance(cl, new Class<?>[]{Husk.class}, (hp, hm, ha) -> {
                        return switch (hm.getName()) {
                            case "getUniqueId" -> eid;
                            case "getWorld" -> worldProxy;
                            case "getLocation" -> locBox[0];
                            case "isValid" -> true;
                            case "isDead" -> false;
                            case "teleport" -> {
                                if (ha != null && ha.length >= 1 && ha[0] instanceof Location targetLoc) {
                                    locBox[0] = new Location(worldProxy, targetLoc.getX(), targetLoc.getY(), targetLoc.getZ(), targetLoc.getYaw(), targetLoc.getPitch());
                                    tpCount.incrementAndGet();
                                }
                                yield true;
                            }
                            case "equals" -> ha != null && ha.length == 1 && hp == ha[0];
                            case "hashCode" -> System.identityHashCode(hp);
                            default -> defaultProxyValue(hm.getReturnType());
                        };
                    });
                    husksById.put(eid, huskProxy);
                    huskLocById.put(eid, locBox);
                    huskTeleportsById.put(eid, tpCount);
                    paperEntityToOpponent.put(eid, eid);
                    return st;
                }
                @Override
                public void despawnHumanoid(UUID opponentId) {
                    oppSvc.despawn(opponentId);
                }
                @Override
                public boolean spawnGolem(double x, double y, double z) { return false; }
                @Override
                public void despawnGolem() {}
                @Override
                public void restorePlayerAtPad(UUID playerId, double x, double y, double z, float yaw, float pitch, ArmorGrade armorGrade) {}
                @Override
                public void equipTrialArmor(UUID playerId, ArmorGrade armorGrade) {}
                @Override
                public void grantHubItem(UUID playerId, String itemKind) {}
                @Override
                public void clearArenaProjectiles() {}
                @Override
                public void broadcastTrialSync(long newEpisodeGenId) {}
            });

            UUID p = UUID.randomUUID();
            rt.profileService().createOrLoad(p);
            msg.setCurrentServerTick(10L);
            long gen = msg.getCurrentEpisodeGenId();

            // 1. Spawn primary_humanoid via QA_SPAWN_HUMANOID (Paper Husk backed)
            S2cV1ToolAck spawnDef = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 1L, "QA_SPAWN_HUMANOID",
                    p, "primary_humanoid", 0.0,
                    "{\"alias\":\"primary_humanoid\",\"role\":\"PRIMARY\",\"x\":800.5,\"y\":81.0,\"z\":650.5}", false));
            assertTrue(spawnDef.ok(), "primary_humanoid spawned");
            UUID defId = findOpponentIdByRole(oppSvc, "PRIMARY");
            assertTrue(defId != null && husksById.containsKey(defId), "primary Paper Husk registered");

            // 2. Start PvP circle with custom defenderX/Z -> teleports defender Husk
            S2cV1ToolAck startAck = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 2L, "QA_PVP_CIRCLE",
                    p, "start", 0.0,
                    "{\"op\":\"start\",\"attacker\":\"player\",\"defender\":\"primary_humanoid\",\"defenderX\":801.0,\"defenderZ\":651.0}", false));
            assertTrue(startAck.ok() && startAck.detail().contains("\"circleId\":"), "QA_PVP_CIRCLE start ok: " + startAck.detail());
            Location defLocAfterStart = huskLocById.get(defId)[0];
            assertEquals(801.0, defLocAfterStart.getX(), 1e-6, "start must teleport defender Husk X");
            assertEquals(651.0, defLocAfterStart.getZ(), 1e-6, "start must teleport defender Husk Z");

            // 3. Spawn joiner_x and join via positionForPvp -> teleports joiner Husk to (799.0, 81.0, 652.0)
            S2cV1ToolAck spawnJoiner = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 3L, "QA_SPAWN_HUMANOID",
                    p, "joiner_x", 0.0,
                    "{\"alias\":\"joiner_x\",\"role\":\"THIRD_PARTY\",\"x\":800.5,\"y\":81.0,\"z\":650.5}", false));
            assertTrue(spawnJoiner.ok(), "joiner_x spawned");
            UUID joinerId = findOpponentIdByRole(oppSvc, "THIRD_PARTY");
            assertTrue(joinerId != null && husksById.containsKey(joinerId), "joiner_x Paper Husk registered");

            S2cV1ToolAck joinAck = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 4L, "QA_PVP_CIRCLE",
                    p, "join", 0.0,
                    "{\"op\":\"join\",\"joiner\":\"joiner_x\",\"x\":799.0,\"y\":81.0,\"z\":652.0}", false));
            assertTrue(joinAck.ok() && joinAck.detail().contains("\"joined\":true"), "QA_PVP_CIRCLE join ok: " + joinAck.detail());
            Location joinLoc = huskLocById.get(joinerId)[0];
            assertEquals(799.0, joinLoc.getX(), 1e-6, "join must teleport joiner Husk X");
            assertEquals(652.0, joinLoc.getZ(), 1e-6, "join must teleport joiner Husk Z");
            PvpCircleState circle = circleSvc.getActiveCircleFor(p);
            assertTrue(circle != null && circle.hasParticipant(joinerId), "joiner_x is in active circle");

            // 4. Joiner leaves -> must physically teleport Husk to WAIT_RESET_PAD and never snap back after syncAllPaperPositions + tick
            int tpBeforeLeave = huskTeleportsById.get(joinerId).get();
            S2cV1ToolAck leaveAck = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 5L, "QA_PVP_CIRCLE",
                    p, "leave", 0.0,
                    "{\"op\":\"leave\",\"member\":\"joiner_x\"}", false));
            assertTrue(leaveAck.ok() && leaveAck.detail().contains("\"left\":true"), "QA_PVP_CIRCLE leave ok: " + leaveAck.detail());
            assertTrue(huskTeleportsById.get(joinerId).get() > tpBeforeLeave, "leave must call Husk.teleport");
            Location leaveLoc = huskLocById.get(joinerId)[0];
            assertEquals(V1TrialToolsService.WAIT_RESET_PAD[0], leaveLoc.getX(), 1e-6, "leave Husk X at WAIT_RESET_PAD");
            assertEquals(V1TrialToolsService.WAIT_RESET_PAD[1], leaveLoc.getY(), 1e-6, "leave Husk Y at WAIT_RESET_PAD");
            assertEquals(V1TrialToolsService.WAIT_RESET_PAD[2], leaveLoc.getZ(), 1e-6, "leave Husk Z at WAIT_RESET_PAD");
            assertFalse(circle.hasParticipant(joinerId), "joiner_x removed from circle immediately");

            // Simulate Paper 20Hz syncAllPaperPositions() + circleSvc.tick() + QA_ADVANCE_TICKS
            oppSvc.syncAllPaperPositions();
            circleSvc.tick(msg.advanceServerTick(), gen);
            assertFalse(circle.hasParticipant(joinerId), "syncAllPaperPositions + circleSvc.tick must NOT snap leaver back in circle");

            S2cV1ToolAck advAck = tools.handleToolAction(p, true, true, new C2sV1ToolAction(
                    JointMotionSchema.SCHEMA_VERSION, 6L, "QA_ADVANCE_TICKS",
                    p, "", 8.0, "{\"ticks\":8}", false));
            assertTrue(advAck.ok(), "QA_ADVANCE_TICKS ok");
            assertFalse(circle.hasParticipant(joinerId), "leaver remains outside circle after 8 Paper-synced ticks");
            HumanoidOpponentState joinerState = oppSvc.getOpponent(joinerId);
            assertEquals(V1TrialToolsService.WAIT_RESET_PAD[0], joinerState.x(), 1e-6, "leaver state X stays at WAIT_RESET_PAD");
            assertEquals(V1TrialToolsService.WAIT_RESET_PAD[2], joinerState.z(), 1e-6, "leaver state Z stays at WAIT_RESET_PAD");
        } finally {
            serverField.set(null, prevServer);
        }
    }

    private static UUID findOpponentIdByRole(HumanoidPvpOpponentService oppSvc, String role) {
        for (HumanoidOpponentState st : oppSvc.allOpponents()) {
            if (role.equals(st.role())) {
                return st.opponentId();
            }
        }
        return null;
    }

    private static Object defaultProxyValue(Class<?> returnType) {
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0f;
        if (returnType == double.class) return 0.0;
        if (returnType == char.class) return '\0';
        return null;
    }
}
