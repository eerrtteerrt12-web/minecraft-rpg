package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPoseStream;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.BodySubVolume;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.Box3f;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3b unit tests for Feature C1:
 * - Unified Defense Pool conservation/exhaustion parity for players and non-player armored entities (HAMLET_IRON_GOLEM)
 * - Zero players/<mob-uuid>.yml leak when hitting non-player armored targets
 * - 0x88 VFX_DEFENSE_SHATTER & VFX_VITAL_HIT emission
 * - Per-observer Insight vitalMask filtering in S2C_POSE_STREAM
 * - Physical vital sub-volume contact + DEX precision required (visual Insight reveal alone gives 0 vital bonus)
 */
public final class M3bDefenseAndVitalsTest {

    private M3bDefenseAndVitalsTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3b.C1.unifiedDefenseParityGolemShatterAndZeroMobYamlLeak",
                M3bDefenseAndVitalsTest::testDefenseParityGolemShatterAndZeroYamlLeak);
        register(list, "M3b.C1.insightVitalMaskPerViewerIsolationAndZeroBonusWithoutPhysicalHit",
                M3bDefenseAndVitalsTest::testInsightVitalMaskIsolationAndPhysicalHitRequirement);
        register(list, "M3b.C1.dexPrecisionAndWobbleRealVitalHitDivergence",
                M3bDefenseAndVitalsTest::testDexPrecisionAndWobbleRealVitalHit);
        return list;
    }

    private static void testDefenseParityGolemShatterAndZeroYamlLeak() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c1_def_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            TargetDefenseRegistry targetReg = engine.targetDefenseRegistry();
            assertTrue(targetReg != null, "TargetDefenseRegistry wired into CombatEngineService");

            // 1. Player defense parity check (W_loc HEAD 1.50 / TORSO 1.00 / LIMBS 0.75 + conservation)
            UUID playerVictim = UUID.randomUUID();
            rt.profileService().createOrLoad(playerVictim);
            double maxDef = rt.defenseService().getMaxDefense(playerVictim);
            assertEquals(50.0, maxDef, 1e-9, "Baseline player maxDefense=50");

            DefenseHitResult headRes = rt.defenseService().applyHit(
                    new DefenseHitRequest(playerVictim, 20.0, HitLocation.HEAD, "TEST"), ArmorGrade.NONE_SHIRT);
            assertEquals(20.0, headRes.absorbedByDefense() + headRes.overflowHpDamage(), 1e-9,
                    "HEAD conservation exact");
            assertEquals(20.0, headRes.maxDefense() - headRes.remainingDefense() - 10.0, 1e-6,
                    "HEAD W_loc=1.50 drains 30.0 from 50.0 -> 20.0 remaining");

            // 2. Non-player HAMLET_IRON_GOLEM routed via TargetDefenseRegistry without creating players/<uuid>.yml
            UUID golemId = UUID.randomUUID();
            UUID attackerId = UUID.randomUUID();
            rt.profileService().createOrLoad(attackerId);
            engine.statService().setTrialBaseStat(attackerId, CombatStatType.STR, 24.0);
            engine.gearService().requestTargetGears(attackerId, 0, 3, false, false, 1L, engine.statService().snapshot(attackerId));

            // Use 18.0 golem pool so modHit leaves 8.0 and a heavy strike shatters defense cleanly
            targetReg.register(TargetCombatProfile.ironGolem(golemId, 18.0, 0.45,
                    VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO));

            // First moderate direct hit via TargetDefenseRegistry: verify exact conservation & no shatter yet
            var modHit = targetReg.applyHit(golemId, 24.0, HitLocation.TORSO, ArmorGrade.HEAVY, true);
            assertEquals(24.0, modHit.defenseResult().absorbedByDefense() + modHit.defenseResult().overflowHpDamage(), 1e-9,
                    "Golem defense conservation exact");
            assertEquals(8.0, modHit.defenseResult().remainingDefense(), 1e-6,
                    "24 * 1.0 / 2.40 = 10 drained -> 8.0 remaining");
            assertFalse(modHit.shatteredThisHit(), "Not shattered yet at 8.0 remaining");
            assertFalse(rt.profileService().hasPersistedProfile(golemId), "No profile in memory for Golem");
            assertFalse(Files.exists(dir.resolve("players").resolve(golemId + ".yml")),
                    "Zero players/<golem-uuid>.yml created on disk");

            // Shattering sweep via CombatEngineService -> emits VFX_DEFENSE_SHATTER
            List<S2cCombatVfxEvent> vfxSeen = new ArrayList<>();
            engine.setVfxEventSink(vfxSeen::add);

            ActiveAttackState atk = engine.processInputFrame(attackerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            assertTrue(atk != null, "Attacker swing started");
            atk.setClipTick(4.0f);

            ArticulatedTargetVolume golemVol = ArticulatedTargetVolume.fromFallbackAabb(
                    golemId, SkeletonType.HAMLET_IRON_GOLEM, ArmorGrade.HEAVY, true,
                    0.0, 0.0, 1.35, 0.65f, 2.2f);
            List<SweepTickEvent> events = new ArrayList<>();
            for (int t = 0; t < 5 && engine.getActiveAttack(attackerId) != null; t++) {
                events.addAll(engine.stepActiveAttackSweep(
                        attackerId, 10L + t, 0.0, 0.0, 0.0, 0f, 0f,
                        List.of(golemVol), Integer.MAX_VALUE, null));
            }
            assertTrue(events.stream().anyMatch(e -> !e.bladeClash() && golemId.equals(e.targetId())),
                    "Golem hit resolved by sweep");

            TargetCombatProfile afterGolem = targetReg.get(golemId);
            assertEquals(0.0, afterGolem.currentDefense(), 1e-9, "Golem defense exhausted to 0.0");
            assertTrue(vfxSeen.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_DEFENSE_SHATTER
                            && golemId.equals(e.targetUuid())),
                    "VFX_DEFENSE_SHATTER emitted on >0 -> 0 transition");
            assertFalse(rt.profileService().hasPersistedProfile(golemId),
                    "Still zero PlayerRpgProfile for Golem after engine sweep");
            assertFalse(Files.exists(dir.resolve("players").resolve(golemId + ".yml")),
                    "Still zero players/<golem-uuid>.yml on disk after engine sweep");
        }
    }

    private static void testInsightVitalMaskIsolationAndPhysicalHitRequirement() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c1_insight_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();

            UUID lowInsightViewer = UUID.randomUUID();
            UUID midInsightViewer = UUID.randomUUID();
            UUID highInsightViewer = UUID.randomUUID();
            UUID targetId = UUID.randomUUID();

            rt.profileService().createOrLoad(lowInsightViewer);
            rt.profileService().createOrLoad(midInsightViewer);
            rt.profileService().createOrLoad(highInsightViewer);
            engine.statService().setTrialBaseStat(lowInsightViewer, CombatStatType.INSIGHT, 8.0);
            engine.statService().setTrialBaseStat(midInsightViewer, CombatStatType.INSIGHT, 14.0);
            engine.statService().setTrialBaseStat(highInsightViewer, CombatStatType.INSIGHT, 22.0);

            engine.targetDefenseRegistry().register(TargetCombatProfile.ironGolem(
                    targetId, 120.0, 0.45, VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO));

            // 1. Per-viewer S2C_POSE_STREAM vitalMask filtering (zero leak across observers)
            List<PoseEntityEntry> baseEntries = List.of(new PoseEntityEntry(
                    targetId, SkeletonType.HAMLET_IRON_GOLEM, JointPoseEvaluator.CLIP_IDLE_STANCE,
                    0f, MotionPhase.RECOVERY, 0.0, 0.0, 2.0, 0f, 0f, 0f, 0f,
                    CombatChannelConstants.POSE_FLAG_VISIBLE, 0,
                    0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f
            ));

            S2cPoseStream lowStream = proto.buildPerViewerPoseStream(lowInsightViewer, baseEntries, 10L);
            S2cPoseStream midStream = proto.buildPerViewerPoseStream(midInsightViewer, baseEntries, 10L);
            S2cPoseStream highStream = proto.buildPerViewerPoseStream(highInsightViewer, baseEntries, 10L);

            assertEquals(0, lowStream.entries().get(0).vitalMask(),
                    "Low Insight (<12) observer sees vitalMask=0");
            assertEquals(VitalZoneResolver.VITAL_BIT_HEAD, midStream.entries().get(0).vitalMask(),
                    "Mid Insight (14) observer sees partial HEAD vitalMask=0x01");
            assertEquals(VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO,
                    highStream.entries().get(0).vitalMask(),
                    "High Insight (22) observer sees full HEAD|TORSO vitalMask=0x03");

            // 2. High Insight viewer hitting NON-vital box gets ZERO vital bonus (exact 1.0 multiplier)
            assertEquals(1.0, VitalZoneResolver.computeVitalMultiplier(false, 25.0), 1e-9,
                    "Non-vital physical hit MUST return 1.0 even with high stats");

            UUID nonVitalDummy = UUID.randomUUID();
            UUID vitalDummy = UUID.randomUUID();
            rt.profileService().createOrLoad(nonVitalDummy);
            rt.profileService().createOrLoad(vitalDummy);
            double initDefA = rt.defenseService().getDefense(nonVitalDummy);
            double initDefB = rt.defenseService().getDefense(vitalDummy);

            List<S2cCombatVfxEvent> vfxNonVital = new ArrayList<>();
            engine.setVfxEventSink(vfxNonVital::add);
            ActiveAttackState atkNonVital = engine.processInputFrame(highInsightViewer, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            atkNonVital.setClipTick(4.0f);

            // Target has ONLY a non-vital TORSO box (vitalZone=false) across the slash path
            Box3f hitBox = new Box3f(-0.45f, 0.70f, 0.90f, 0.45f, 1.55f, 1.80f);
            ArticulatedTargetVolume nonVitalVol = new ArticulatedTargetVolume(
                    nonVitalDummy, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    hitBox, List.of(new BodySubVolume(HitLocation.TORSO, false, hitBox)),
                    false, 0L, null, null, null, null, 0, false);
            for (int t = 0; t < 5 && engine.getActiveAttack(highInsightViewer) != null; t++) {
                engine.stepActiveAttackSweep(highInsightViewer, 20L + t, 0, 0, 0, 0f, 0f,
                        List.of(nonVitalVol), Integer.MAX_VALUE, null);
            }

            double drainNonVital = initDefA - rt.defenseService().getDefense(nonVitalDummy);
            assertEquals(CombatEngineService.BASE_SLASH_DAMAGE, drainNonVital, 0.05,
                    "High Insight with non-vital contact deals exact baseline 6.0 (0 vital bonus)");
            assertFalse(vfxNonVital.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_VITAL_HIT),
                    "No VFX_VITAL_HIT when blade misses vital sub-volume");

            // 3. Same high Insight attacker physically intersecting vitalZone=true gets vital bonus + VFX_VITAL_HIT
            engine.onEpisodeReset();
            List<S2cCombatVfxEvent> vfxVital = new ArrayList<>();
            engine.setVfxEventSink(vfxVital::add);
            ActiveAttackState atkVital = engine.processInputFrame(highInsightViewer, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
            atkVital.setClipTick(4.0f);

            ArticulatedTargetVolume vitalVol = new ArticulatedTargetVolume(
                    vitalDummy, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    hitBox, List.of(new BodySubVolume(HitLocation.TORSO, true, hitBox)),
                    false, 0L, null, null, null, null, 0, false);
            for (int t = 0; t < 5 && engine.getActiveAttack(highInsightViewer) != null; t++) {
                engine.stepActiveAttackSweep(highInsightViewer, 30L + t, 0, 0, 0, 0f, 0f,
                        List.of(vitalVol), Integer.MAX_VALUE, null);
            }

            double drainVital = initDefB - rt.defenseService().getDefense(vitalDummy);
            assertTrue(drainVital > drainNonVital + 1.0,
                    "Physical vital hit increases damage (" + drainVital + " > " + drainNonVital + ")");
            assertTrue(vfxVital.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_VITAL_HIT
                            && vitalDummy.equals(e.targetUuid())),
                    "VFX_VITAL_HIT emitted on physical vital sub-volume intersection");
        }
    }

    private static void testDexPrecisionAndWobbleRealVitalHit() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c1_dex_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();

            // Verify DEX multiplier scaling
            double multDex10 = VitalZoneResolver.computeVitalMultiplier(true, 10.0);
            double multDex24 = VitalZoneResolver.computeVitalMultiplier(true, 24.0);
            assertTrue(multDex24 > multDex10, "Higher DEX increases vital precision multiplier");

            // High-DEX fighter vs low-DEX excess-STR brute aiming at a small vital sub-volume
            UUID dexArcher = UUID.randomUUID();
            UUID lowDexBrute = UUID.randomUUID();
            rt.profileService().createOrLoad(dexArcher);
            rt.profileService().createOrLoad(lowDexBrute);
            engine.statService().setTrialBaseStat(dexArcher, CombatStatType.DEX, 24.0);
            engine.statService().setTrialBaseStat(dexArcher, CombatStatType.STR, 10.0);
            engine.statService().setTrialBaseStat(lowDexBrute, CombatStatType.STR, 32.0);
            engine.statService().setTrialBaseStat(lowDexBrute, CombatStatType.DEX, 6.0);

            ActiveAttackState dexAtk = engine.processInputFrame(dexArcher, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            ActiveAttackState bruteAtk = engine.processInputFrame(lowDexBrute, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);

            assertEquals(0.0f, dexAtk.wobbleAmpDeg(), 1e-6f, "High DEX fighter has 0 blade wobble");
            assertTrue(bruteAtk.wobbleAmpDeg() > 15.0f, "Low DEX + high STR brute has severe blade wobble");

            // Place a tiny vital target at exact server sweep tip at clipTick 6.0f
            dexAtk.setClipTick(4.0f);
            bruteAtk.setClipTick(4.0f);
            var cleanPose = JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER, dexAtk.clipId(), MotionPhase.ACTIVE, 6.0f, 0L,
                    0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            Vec3f pt = cleanPose.bladeTip();
            Box3f tinyVital = new Box3f(pt.x() - 0.05f, pt.y() - 0.05f, pt.z() - 0.05f,
                    pt.x() + 0.05f, pt.y() + 0.05f, pt.z() + 0.05f);

            UUID t1 = UUID.randomUUID();
            UUID t2 = UUID.randomUUID();
            ArticulatedTargetVolume vol1 = new ArticulatedTargetVolume(
                    t1, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, false,
                    tinyVital, List.of(new BodySubVolume(HitLocation.HEAD, true, tinyVital)),
                    false, 0L, null, null, null, null, 0, false);
            ArticulatedTargetVolume vol2 = new ArticulatedTargetVolume(
                    t2, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, false,
                    tinyVital, List.of(new BodySubVolume(HitLocation.HEAD, true, tinyVital)),
                    false, 0L, null, null, null, null, 0, false);

            // Sweep across ACTIVE phase (clipTick 4 -> 8)
            List<SweepTickEvent> dexEvents = new ArrayList<>();
            List<SweepTickEvent> bruteEvents = new ArrayList<>();
            for (int step = 0; step < 5; step++) {
                dexEvents.addAll(engine.stepActiveAttackSweep(dexArcher, step, 0, 0, 0, 0f, 0f, List.of(vol1), Integer.MAX_VALUE, null));
                bruteEvents.addAll(engine.stepActiveAttackSweep(lowDexBrute, step, 0, 0, 0, 0f, 0f, List.of(vol2), Integer.MAX_VALUE, null));
            }
            assertTrue(dexEvents.stream().anyMatch(e -> !e.bladeClash() && e.vitalHit()),
                    "Precision DEX slash hits tiny vital box accurately");
            boolean bruteHitVital = bruteEvents.stream().anyMatch(e -> !e.bladeClash() && e.vitalHit());
            assertFalse(bruteHitVital, "Severe low-DEX wobble physically misses tiny vital sub-volume");
        }
    }
}
