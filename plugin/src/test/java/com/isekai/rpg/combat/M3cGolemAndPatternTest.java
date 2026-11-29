package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pve.GolemCombatOptions;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.GolemCombatService.ActiveGolemPatternAttack;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3c unit tests for D1 (Golem identity, arena bounds, Unemployed+Swordsman contact damage, zero mob YAML)
 * and D2 (5 repeatable patterns, weaponed SkeletonType.HAMLET_IRON_GOLEM blade clashes, Critical Stagger cancel).
 */
public final class M3cGolemAndPatternTest {

    private M3cGolemAndPatternTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3c.D1.golemRegistrationArenaBoundsAndZeroMobYamlLeak",
                M3cGolemAndPatternTest::testGolemRegistrationArenaBoundsAndZeroYaml);
        register(list, "M3c.D1.unemployedAndSwordsmanContactDamageThroughTargetDefense",
                M3cGolemAndPatternTest::testUnemployedAndSwordsmanContactDamage);
        register(list, "M3c.D2.repeatableFivePatternsAndJointLayoutHashPreserved",
                M3cGolemAndPatternTest::testRepeatableFivePatternsAndHash);
        register(list, "M3c.D2.weaponedGolemClashDeflectOverwhelmGrazeAndFastThrust",
                M3cGolemAndPatternTest::testWeaponedGolemBladeClashes);
        register(list, "M3c.D2.golemCriticalStaggerCancelsAttackAndTelegraphs",
                M3cGolemAndPatternTest::testGolemCriticalStaggerCancel);
        register(list, "M3c.D2.parryTierEnforcementAndCleanClashDeflectWithoutPriorBodyHit",
                M3cGolemAndPatternTest::testParryTierEnforcementAndCleanClashGeometry);
        return list;
    }

    private static void testGolemRegistrationArenaBoundsAndZeroYaml() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d1_reg_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();
            assertTrue(golemSvc != null, "GolemCombatService wired");

            UUID golemId = UUID.randomUUID();
            golemSvc.registerGolem(golemId, 794.0, 81.0, 650.0, 90.0f);

            TargetCombatProfile profile = engine.targetDefenseRegistry().get(golemId);
            assertTrue(profile != null && profile.hasDefensePool(), "TargetCombatProfile registered");
            assertEquals(120.0, profile.maxDefense(), 1e-9, "Golem default maxDefense=120");
            assertEquals(ArmorGrade.HEAVY, profile.armorGrade(), "Golem ArmorGrade.HEAVY");
            assertTrue(engine.statService().hasNpcStatSheet(golemId), "NpcCombatStats registered for Golem");
            assertFalse(rt.profileService().hasPersistedProfile(golemId), "No PlayerRpgProfile for Golem");
            assertFalse(Files.exists(dir.resolve("players").resolve(golemId + ".yml")),
                    "Zero players/<golem-uuid>.yml created on registration");

            // Tick stagger & verify pose snapshot
            golemSvc.tickGolemStatsAndStagger(golemId, 1L);
            var snap = golemSvc.buildPoseSnapshot(golemId, 1L, 90.0f);
            assertEquals(JointPoseEvaluator.CLIP_IDLE_STANCE, snap.clipId(), "Idle stance clip when not attacking");
            assertEquals(SkeletonType.HAMLET_IRON_GOLEM, engine.getEntitySkeletonType(golemId),
                    "SkeletonType.HAMLET_IRON_GOLEM assigned");

            // Default hamlet.iron-golem bounds (r=12.0, center=[794.5, 81.0, 650.5], headroom Y=86.0)
            assertTrue(GolemCombatService.isWithinArenaBounds(794.0, 81.0, 662.0, 794.5, 81.0, 650.5, 12.0, 4.0, false),
                    "Zone 2 inside_r12_marker is inside default r=12 bounds");
            assertFalse(GolemCombatService.isWithinArenaBounds(794.0, 81.0, 663.0, 794.5, 81.0, 650.5, 12.0, 4.0, false),
                    "Zone 2 outside_r12_marker is outside default r=12 bounds");
            assertTrue(GolemCombatService.isWithinArenaBounds(794.0, 85.5, 650.0, 794.5, 81.0, 650.5, 12.0, 4.0, false),
                    "Zone 3 max_y=86.0 headroom allows jumping on step_2");
            assertFalse(GolemCombatService.isWithinArenaBounds(777.0, 81.0, 646.0, 794.5, 81.0, 650.5, 12.0, 4.0, false),
                    "Zone 6 safe_waiting_bounds excluded in default bounds");

            // Extended pve_aggro_extended_bounds [782.0..818.5, 79.0..86.0, 639.0..661.5]
            assertTrue(GolemCombatService.isWithinArenaBounds(812.0, 81.0, 651.0, 794.5, 81.0, 650.5, 12.0, 4.0, true),
                    "East Court Zone 4 inside pve_aggro_extended_bounds");
            assertFalse(GolemCombatService.isWithinArenaBounds(781.5, 81.0, 645.0, 794.5, 81.0, 650.5, 12.0, 4.0, true),
                    "Zone 6 safe_waiting_bounds strictly excluded even with extendedBoundsEnabled");

            golemSvc.unregisterGolem(golemId);
            assertTrue(engine.targetDefenseRegistry().get(golemId) == null, "Golem defense cleaned up on unregister");
            assertFalse(engine.statService().hasNpcStatSheet(golemId), "Golem NpcCombatStats cleaned up on unregister");
            assertFalse(Files.exists(dir.resolve("players").resolve(golemId + ".yml")),
                    "Zero players/<golem-uuid>.yml after unregister");
        }
    }

    private static void testUnemployedAndSwordsmanContactDamage() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d1_dmg_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID golemId = UUID.randomUUID();
            golemSvc.registerGolem(golemId, 0.0, 0.0, 1.35, 180.0f);

            // 1. Unemployed (JobClass.NONE) player deals real contact damage through TargetDefenseRegistry
            UUID unemployed = UUID.randomUUID();
            var uProf = rt.profileService().createOrLoad(unemployed);
            assertTrue(uProf.getJobClass() == null, "Default class is null (Unemployed / 무직)");
            ActiveAttackState uAtk = engine.processInputFrame(unemployed, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertTrue(uAtk != null, "Unemployed player can initiate dedicated slash");
            uAtk.setClipTick(4.0f);

            ArticulatedTargetVolume golemVol = ArticulatedTargetVolume.fromFallbackAabb(
                    golemId, SkeletonType.HAMLET_IRON_GOLEM, ArmorGrade.HEAVY, true,
                    0.0, 0.0, 1.35, 0.70f, 2.70f);
            List<SweepTickEvent> uEvents = new ArrayList<>();
            for (int t = 0; t < 5 && engine.getActiveAttack(unemployed) != null; t++) {
                uEvents.addAll(engine.stepActiveAttackSweep(unemployed, t, 0.0, 0.0, 0.0, 0f, 0f,
                        List.of(golemVol), Integer.MAX_VALUE, null));
            }
            assertTrue(uEvents.stream().anyMatch(e -> !e.bladeClash() && golemId.equals(e.targetId())),
                    "Unemployed player hit Golem via BladeSweepEngine");
            double defAfterUnemployed = engine.targetDefenseRegistry().get(golemId).currentDefense();
            assertTrue(defAfterUnemployed < 120.0, "Golem defense drained by Unemployed contact hit");

            // 2. Swordsman (JobClass.SWORDSMAN) player also deals real contact damage
            UUID swordsman = UUID.randomUUID();
            rt.classService().selectStarterClass(swordsman, "SWORDSMAN");
            ActiveAttackState sAtk = engine.processInputFrame(swordsman, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            assertTrue(sAtk != null, "Swordsman can initiate dedicated slash");
            sAtk.setClipTick(4.0f);
            List<SweepTickEvent> sEvents = new ArrayList<>();
            for (int t = 0; t < 5 && engine.getActiveAttack(swordsman) != null; t++) {
                sEvents.addAll(engine.stepActiveAttackSweep(swordsman, 10L + t, 0.0, 0.0, 0.0, 0f, 0f,
                        List.of(golemVol), Integer.MAX_VALUE, null));
            }
            assertTrue(sEvents.stream().anyMatch(e -> !e.bladeClash() && golemId.equals(e.targetId())),
                    "Swordsman hit Golem via BladeSweepEngine");
            assertTrue(engine.targetDefenseRegistry().get(golemId).currentDefense() < defAfterUnemployed,
                    "Golem defense drained further by Swordsman contact hit");

            assertFalse(Files.exists(dir.resolve("players").resolve(golemId + ".yml")),
                    "Still zero players/<golem-uuid>.yml after hits");
        }
    }

    private static void testRepeatableFivePatternsAndHash() throws Exception {
        assertEquals(0x47d2dea5414d3125L, JointMotionSchema.JOINT_LAYOUT_HASH,
                "JOINT_LAYOUT_HASH must remain 0x47d2dea5414d3125L");
        List<HamletIronGolemPattern> table = GolemCombatOptions.patternTable();
        assertEquals(5, table.size(), "Pattern table contains all 5 Golem trial patterns");
        assertEquals(14, HamletIronGolemPattern.FRONT_SMASH.preparationTicks(), "FRONT_SMASH prep=14");
        assertEquals(1, HamletIronGolemPattern.FRONT_SMASH.activeTicks(), "FRONT_SMASH active=1");
        assertEquals(22, HamletIronGolemPattern.FRONT_SMASH.recoveryTicks(), "FRONT_SMASH rec=22");
        assertEquals(2.7, HamletIronGolemPattern.FRONT_SMASH.reach(), 1e-6, "FRONT_SMASH reach=2.7");
        assertEquals(4.0, HamletIronGolemPattern.FRONT_SMASH.damage(), 1e-6, "FRONT_SMASH dmg=4.0");
        assertTrue(HamletIronGolemPattern.BLADE_SLASH.weaponed() && HamletIronGolemPattern.BLADE_SLASH.parryable(),
                "BLADE_SLASH is weaponed and parryable");
        assertTrue(HamletIronGolemPattern.HEAVY_CLEAVE.weaponed() && HamletIronGolemPattern.HEAVY_CLEAVE.parryTierRequired() >= 2,
                "HEAVY_CLEAVE has elevated parry tier requirement");
        assertTrue(HamletIronGolemPattern.WIDE_SHOCKWAVE.reach() >= 4.0 && !HamletIronGolemPattern.WIDE_SHOCKWAVE.parryable(),
                "WIDE_SHOCKWAVE has wide >=4.0 reach and unparryable");
        assertEquals(CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP, HamletIronGolemPattern.DUAL_OVERLAP.shapeType(),
                "DUAL_OVERLAP uses TELEGRAPH_DUAL_OVERLAP");

        Path dir = TestAssertions.createTempDir("m3c_d2_pat_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            GolemCombatService golemSvc = proto.golemCombatService();

            // Natural cycle visits all 5 distinct pattern IDs
            List<String> cycled = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                cycled.add(golemSvc.selectNextPattern().id());
            }
            assertEquals(5, cycled.stream().distinct().count(), "Natural cycle visits all 5 distinct patterns");

            // Locked pattern repeats deterministically + heavy tier override
            golemSvc.options().setLockedPatternId(HamletIronGolemPattern.HEAVY_CLEAVE.id());
            golemSvc.options().setHeavyCleaveParryTierOverride(2);
            for (int i = 0; i < 3; i++) {
                HamletIronGolemPattern p = golemSvc.selectNextPattern();
                assertEquals("HAMLET_GOLEM_HEAVY_CLEAVE", p.id(), "Locked pattern repeats");
                assertEquals(2, p.parryTierRequired(), "Configurable heavy cleave parry tier=2");
            }
        }
    }

    private static void testWeaponedGolemBladeClashes() throws Exception {
        // Verify weaponed Golem BLADE_SLASH creates real SkeletonType.HAMLET_IRON_GOLEM blade sweep
        // and integrates with M3b BladeClashResolver for EQUAL_CLASH, POWER_OVERWHELM, DEFLECT -> Cross Counter,
        // FAST_THRUST_BYPASS, and GRAZE.
        Path dir = TestAssertions.createTempDir("m3c_d2_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            List<S2cCombatVfxEvent> vfxLog = new ArrayList<>();
            engine.setVfxEventSink(vfxLog::add);

            // Scenario 1: EQUAL_CLASH (Golem powerGear=1, Player STR=14 powerGear=1 -> <= 10% diff)
            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 14.0);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.AGI, 16.0);
            engine.gearService().requestTargetGears(playerId, 0, 1, false, false, 1L, engine.statService().snapshot(playerId));

            golemSvc.options().setStr(14.0);
            golemSvc.options().setGolemPowerGearOverride(1);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);

            ActiveGolemPatternAttack gAtk = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 0.0, 0.0, 0.0f, 10L, 1L);
            assertTrue(gAtk != null && gAtk.weaponed(), "Weaponed Golem BLADE_SLASH started");
            ActiveAttackState gWeaponAtk = engine.getActiveAttack(golemId);
            assertTrue(gWeaponAtk != null, "Golem ActiveAttackState registered in CombatEngineService");

            // Verify 0x84 pose snapshot reflects BLADE_SLASH & POSE_FLAG_COMBAT_DRAWN
            var prepSnap = golemSvc.buildPoseSnapshot(golemId, 10L, 0.0f);
            assertEquals(JointPoseEvaluator.CLIP_GOLEM_BLADE_SLASH, prepSnap.clipId(), "0x84 streams GOLEM_BLADE_SLASH");
            assertEquals(MotionPhase.PREP, prepSnap.phase(), "PREP phase at start");
            assertTrue((prepSnap.poseFlags() & CombatChannelConstants.POSE_FLAG_COMBAT_DRAWN) != 0,
                    "POSE_FLAG_COMBAT_DRAWN set for weaponed Golem");

            // Advance Golem to ACTIVE tick 12 (clipTick = 12) and player swings at tick 22 (clipTick = 4)
            gWeaponAtk.setClipTick(12.0f);
            ActiveAttackState pAtk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 22L, 22L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 22L, 1L);
            pAtk.setClipTick(4.0f);

            List<SweepTickEvent> clashEvents = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.20, 180.0f, 22L);
            assertTrue(clashEvents.stream().anyMatch(e -> e.bladeClash() && "EQUAL_CLASH".equals(e.clashOutcome().clashTypeTag())),
                    "Weaponed Golem and player triggered genuine EQUAL_CLASH via BladeSweepEngine");
            assertTrue(engine.getActionPauseTicks(playerId) > 0 && engine.getActionPauseTicks(golemId) > 0,
                    "EQUAL_CLASH paused both player and Golem");

            // Scenario 2: POWER_OVERWHELM (Golem HEAVY_CLEAVE PG=3 vs Player PG=0)
            engine.onEpisodeReset();
            vfxLog.clear();
            golemSvc.options().setStr(18.0);
            golemSvc.options().setGolemPowerGearOverride(3);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 10.0);
            engine.gearService().resetStaminaFull(playerId, engine.statService().snapshot(playerId));

            ActiveGolemPatternAttack heavyAtk = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.HEAVY_CLEAVE, playerId,
                    0.0, 0.0, 0.0, 0.0f, 40L, 1L);
            engine.getActiveAttack(golemId).setClipTick(18.0f);
            ActiveAttackState weakPlayerAtk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 59L, 59L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 59L, 1L);
            weakPlayerAtk.setClipTick(4.0f);
            List<SweepTickEvent> overwhelmEvents = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.00, 180.0f, 59L);
            assertTrue(overwhelmEvents.stream().anyMatch(e -> e.bladeClash() && "POWER_OVERWHELM".equals(e.clashOutcome().clashTypeTag())),
                    "HEAVY_CLEAVE PG=3 vs PG=0 triggered POWER_OVERWHELM");

            // Scenario 3: DEFLECT -> Cross Counter (Player downshifts Power Gear + back input <= 3t before Golem BLADE_SLASH)
            engine.onEpisodeReset();
            vfxLog.clear();
            golemSvc.options().setStr(14.0);
            golemSvc.options().setGolemPowerGearOverride(1);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
            var pStats = engine.statService().snapshot(playerId);
            engine.gearService().requestTargetGears(playerId, 0, 2, false, false, 1L, pStats, 100L);
            // Downshift Power Gear 2 -> 1 at tick 101 + back input + deflect swing
            engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 101L, 101L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -1,
                    CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_BACK_INPUT, 0), 101L, 1L);

            golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 0.0, 0.0, 0.0f, 90L, 1L);
            engine.getActiveAttack(golemId).setClipTick(12.0f);
            engine.getActiveAttack(playerId).setClipTick(4.0f);
            List<SweepTickEvent> deflectEvents = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.20, 180.0f, 101L);
            assertTrue(deflectEvents.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                    "Player deflect vs weaponed Golem resolved DEFLECT (events=" + deflectEvents + ")");
            assertTrue(engine.clashResolver().isCrossCounterWindowOpen(playerId, 104L),
                    "Deflecting Golem blade opened 6-tick Cross Counter window");

            // Scenario 4: FAST_THRUST_BYPASS vs Golem deflect
            engine.onEpisodeReset();
            golemSvc.options().setStr(16.0);
            golemSvc.options().setGolemPowerGearOverride(1);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.gearService().requestTargetGears(golemId, 0, 2, false, false, 1L, engine.statService().snapshot(golemId), 200L);
            engine.gearService().requestTargetGears(golemId, 0, 1, false, false, 1L, engine.statService().snapshot(golemId), 201L);
            golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 0.0, 0.0, 0.0f, 190L, 1L);
            ActiveAttackState gDeflAtk = new ActiveAttackState(
                    999L, 1L, ActiveAttackState.AttackKind.DEFLECT_BACK,
                    com.isekai.rpg.combat.movement.CombatMovementState.AttackPosture.STANDING,
                    JointPoseEvaluator.CLIP_GOLEM_BLADE_SLASH, JointPoseEvaluator.CLIP_GOLEM_BLADE_SLASH,
                    190L, 1.0f, 1.2f, 0, 1, 6.0, 0, 0f, 0f, 0f, 0f, 0f,
                    false, false, true, false, null, false, 0, null, null, null);
            gDeflAtk.setClipTick(13.0f);
            engine.registerNpcActiveAttack(golemId, SkeletonType.HAMLET_IRON_GOLEM, gDeflAtk);

            ActiveAttackState pThrust = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 201L, 201L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_THRUST, 0f, 0f, 0, 0, 0), 201L, 1L);
            pThrust.setClipTick(2.5f);
            List<SweepTickEvent> thrustEvents = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.20, 180.0f, 201L);
            assertTrue(thrustEvents.stream().anyMatch(e -> e.bladeClash() && "FAST_THRUST_BYPASS".equals(e.clashOutcome().clashTypeTag())),
                    "Fast thrust triggered FAST_THRUST_BYPASS against Golem deflect (events=" + thrustEvents + ")");

            // Scenario 5: GRAZE (outer tip glancing contact)
            engine.onEpisodeReset();
            vfxLog.clear();
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 0.0, 0.0, 0.0f, 250L, 1L);
            engine.getActiveAttack(golemId).setClipTick(14.0f);
            ActiveAttackState pGraze = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 5, 264L, 264L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 264L, 1L);
            pGraze.setClipTick(6.0f);
            // Position player slightly farther so blade tips graze at outer edge
            List<SweepTickEvent> grazeEvents = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.75, 180.0f, 264L);
            assertTrue(grazeEvents.stream().anyMatch(e -> e.bladeClash() && "GRAZE".equals(e.clashOutcome().clashTypeTag())),
                    "Outer-tip glancing contact against Golem blade resolved GRAZE");
        }
    }

    private static List<SweepTickEvent> stepMutualGolemAndPlayer(
            CombatEngineService engine,
            UUID golemId, double gx, double gy, double gz, float gyaw,
            UUID playerId, double px, double py, double pz, float pyaw,
            long tick
    ) {
        List<SweepTickEvent> out = new ArrayList<>();
        for (int step = 0; step < 5; step++) {
            ActiveAttackState gAtk = engine.getActiveAttack(golemId);
            ActiveAttackState pAtk = engine.getActiveAttack(playerId);
            if (gAtk == null || pAtk == null) {
                break;
            }
            JointPoseSample gSample = JointPoseEvaluator.evaluate(
                    SkeletonType.HAMLET_IRON_GOLEM, gAtk.clipId(),
                    JointPoseEvaluator.phaseForClip(gAtk.clipId(), gAtk.clipTick()),
                    gAtk.clipTick(), tick + step, gx, gy, gz, gyaw, 0f, 0f, 0f, null, null);
            JointPoseSample pSample = JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER, pAtk.clipId(),
                    JointPoseEvaluator.phaseForClip(pAtk.clipId(), pAtk.clipTick()),
                    pAtk.clipTick(), tick + step, px, py, pz, pyaw, 0f,
                    pAtk.curveYaw(), pAtk.curvePitch(), pAtk.pelvisOverride(), pAtk.wristOverride());

            ArticulatedTargetVolume gVol = ArticulatedTargetVolume.fromPoseSample(
                    golemId, gSample, ArmorGrade.HEAVY, true,
                    gSample.phase() == MotionPhase.ACTIVE,
                    gAtk.attackId(),
                    gAtk.prevBase() != null ? gAtk.prevBase() : gSample.bladeBase(),
                    gAtk.prevTip() != null ? gAtk.prevTip() : gSample.bladeTip(),
                    gSample.bladeBase(), gSample.bladeTip(),
                    gAtk.snapshotPowerGear(), gAtk.isBackInput());
            ArticulatedTargetVolume pVol = ArticulatedTargetVolume.fromPoseSample(
                    playerId, pSample, ArmorGrade.NONE_SHIRT, true,
                    pSample.phase() == MotionPhase.ACTIVE,
                    pAtk.attackId(),
                    pAtk.prevBase() != null ? pAtk.prevBase() : pSample.bladeBase(),
                    pAtk.prevTip() != null ? pAtk.prevTip() : pSample.bladeTip(),
                    pSample.bladeBase(), pSample.bladeTip(),
                    pAtk.snapshotPowerGear(), pAtk.isBackInput());

            out.addAll(engine.stepSimultaneousMutualSweeps(
                    golemId, gx, gy, gz, gyaw, 0f, List.of(pVol),
                    playerId, px, py, pz, pyaw, 0f, List.of(gVol),
                    tick + step));
        }
        return out;
    }

    private static void testGolemCriticalStaggerCancel() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d2_stag_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();
            TelegraphService teleSvc = proto.telegraphService();

            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);
            golemSvc.options().setStaggerThreshold(25.0);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);

            ActiveGolemPatternAttack atk = golemSvc.startPatternAttack(
                    golemId, HamletIronGolemPattern.BLADE_SLASH, playerId,
                    0.0, 0.0, 0.0, 0.0f, 10L, 1L);
            assertTrue(atk != null && !teleSvc.activeTelegraphs().isEmpty(), "Attack & telegraph active");

            // Drive Golem into Critical Stagger
            boolean staggeredNow = engine.staggerService().accumulateFromHit(
                    golemId, 50.0, 3, true, true, false,
                    engine.statService().snapshot(playerId),
                    engine.statService().snapshot(golemId),
                    ArmorGrade.HEAVY, 1.5, 12L);
            assertTrue(staggeredNow && engine.isCriticallyStaggered(golemId), "Golem entered Critical Stagger");
            assertTrue(golemSvc.activeAttack() == null, "Active Golem pattern attack cancelled immediately");
            assertTrue(engine.getActiveAttack(golemId) == null, "Active Golem weapon attack cancelled immediately");
            assertTrue(teleSvc.activeTelegraphs().isEmpty(), "Active telegraphs cleared immediately on stagger");

            List<S2cTelegraphEvent> cancelPkts = teleSvc.collectPacketsForObserver(20.0, 20.0, 12L);
            assertTrue(cancelPkts.stream().anyMatch(S2cTelegraphEvent::cancelled),
                    "S2cTelegraphEvent(cancelled=true) emitted immediately on Golem Critical Stagger");
            var snap = golemSvc.buildPoseSnapshot(golemId, 12L, 0.0f);
            assertTrue((snap.poseFlags() & CombatChannelConstants.POSE_FLAG_STAGGERED) != 0,
                    "POSE_FLAG_STAGGERED reflected in 0x84 pose snapshot");
        }
    }

    private static void testParryTierEnforcementAndCleanClashGeometry() throws Exception {
        Path dir = TestAssertions.createTempDir("m3c_d2_tier_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            GolemCombatService golemSvc = proto.golemCombatService();

            UUID golemId = UUID.randomUUID();
            UUID playerId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);

            // Case 1: STR=18, PG=2 (< reqTier 3) vs HEAVY_CLEAVE must fail as POWER_OVERWHELM
            golemSvc.options().setStr(22.0);
            golemSvc.options().setGolemPowerGearOverride(2);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 18.0);
            var pStats = engine.statService().snapshot(playerId);
            engine.gearService().requestTargetGears(playerId, 0, 2, false, false, 1L, pStats, 10L);
            golemSvc.startPatternAttack(golemId, HamletIronGolemPattern.HEAVY_CLEAVE, playerId, 0.0, 0.0, 0.0, 0.0f, 10L, 1L);
            engine.getActiveAttack(golemId).setClipTick(19.3f);
            ActiveAttackState pAtk2 = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0.0f, 0, 0, 0), 20L, 1L);
            pAtk2.setClipTick(5.3f);
            List<SweepTickEvent> tierFailEvs = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.50, 180.0f, 20L);
            assertTrue(tierFailEvs.stream().anyMatch(e -> e.bladeClash() && "POWER_OVERWHELM".equals(e.clashOutcome().clashTypeTag())),
                    "PG=2 vs HEAVY_CLEAVE (tier 3 required) must fail as POWER_OVERWHELM (events=" + tierFailEvs + ")");

            // Case 2: STR=24, PG=3 vs HEAVY_CLEAVE resolves clean EQUAL_CLASH with ZERO prior BodyHitOutcome
            engine.onEpisodeReset();
            golemSvc.options().setStr(22.0);
            golemSvc.options().setGolemPowerGearOverride(-1);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 24.0);
            pStats = engine.statService().snapshot(playerId);
            engine.gearService().requestTargetGears(playerId, 0, 3, false, false, 1L, pStats, 40L);
            golemSvc.startPatternAttack(golemId, HamletIronGolemPattern.HEAVY_CLEAVE, playerId, 0.0, 0.0, 0.0, 0.0f, 40L, 1L);
            engine.getActiveAttack(golemId).setClipTick(19.3f);
            ActiveAttackState pAtk3 = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 50L, 50L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0.0f, 0, 0, 0), 50L, 1L);
            pAtk3.setClipTick(5.3f);
            List<SweepTickEvent> heavyParryEvs = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.50, 180.0f, 50L);
            assertTrue(heavyParryEvs.stream().anyMatch(e -> e.bladeClash() && "EQUAL_CLASH".equals(e.clashOutcome().clashTypeTag())),
                    "HEAVY_CLEAVE PG=3 must resolve clean EQUAL_CLASH (events=" + heavyParryEvs + ")");
            int firstClashIdx = -1;
            for (int i = 0; i < heavyParryEvs.size(); i++) {
                if (heavyParryEvs.get(i).bladeClash()) {
                    firstClashIdx = i;
                    break;
                }
            }
            assertTrue(firstClashIdx >= 0, "Expected bladeClash event");
            for (int i = 0; i < firstClashIdx; i++) {
                assertFalse(!heavyParryEvs.get(i).bladeClash() && heavyParryEvs.get(i).bodyOutcome() != null,
                        "Clean HEAVY_CLEAVE parry must not emit prior BodyHitOutcome (events=" + heavyParryEvs + ")");
            }

            // Case 3: STR=8, PG=1 vs BLADE_SLASH resolves EQUAL_CLASH & DEFLECT cleanly without prior BodyHitOutcome
            engine.onEpisodeReset();
            golemSvc.options().setStr(10.0);
            golemSvc.options().setGolemPowerGearOverride(1);
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 8.0);
            pStats = engine.statService().snapshot(playerId);
            engine.gearService().requestTargetGears(playerId, 0, 1, false, false, 1L, pStats, 70L);
            golemSvc.startPatternAttack(golemId, HamletIronGolemPattern.BLADE_SLASH, playerId, 0.0, 0.0, 0.0, 0.0f, 70L, 1L);
            engine.getActiveAttack(golemId).setClipTick(12.0f);
            ActiveAttackState pLowParry = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 80L, 80L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 80L, 1L);
            pLowParry.setClipTick(5.0f);
            List<SweepTickEvent> lowParryEvs = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.20, 180.0f, 80L);
            assertTrue(lowParryEvs.stream().anyMatch(e -> e.bladeClash() && "EQUAL_CLASH".equals(e.clashOutcome().clashTypeTag())),
                    "STR=8 PG=1 vs BLADE_SLASH must resolve EQUAL_CLASH (events=" + lowParryEvs + ")");
            assertFalse(lowParryEvs.stream().anyMatch(e -> !e.bladeClash() && e.bodyOutcome() != null),
                    "STR=8 BLADE_SLASH parry must not leak prior BodyHitOutcome");

            engine.onEpisodeReset();
            golemSvc.registerGolem(golemId, 0.0, 0.0, 0.0, 0.0f);
            engine.statService().setTrialBaseStat(playerId, CombatStatType.STR, 16.0);
            pStats = engine.statService().snapshot(playerId);
            engine.gearService().requestTargetGears(playerId, 0, 1, false, false, 1L, pStats, 100L);
            engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 101L, 101L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -1,
                    CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_BACK_INPUT, 0), 101L, 1L);
            golemSvc.startPatternAttack(golemId, HamletIronGolemPattern.BLADE_SLASH, playerId, 0.0, 0.0, 0.0, 0.0f, 95L, 1L);
            engine.getActiveAttack(golemId).setClipTick(12.0f);
            engine.getActiveAttack(playerId).setClipTick(5.0f);
            List<SweepTickEvent> deflectCleanEvs = stepMutualGolemAndPlayer(
                    engine, golemId, 0.0, 0.0, 0.0, 0.0f,
                    playerId, 0.0, 0.0, 2.20, 180.0f, 101L);
            assertTrue(deflectCleanEvs.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                    "Clean DEFLECT vs BLADE_SLASH (events=" + deflectCleanEvs + ")");
            assertFalse(deflectCleanEvs.stream().anyMatch(e -> !e.bladeClash() && e.bodyOutcome() != null),
                    "Clean DEFLECT must not emit prior BodyHitOutcome");
        }
    }
}
