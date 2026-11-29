package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.CombatStateService;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.movement.CombatMovementState.Posture;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.BodySubVolume;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.Box3f;
import com.isekai.rpg.combat.sweep.BladeClashHook.BladeClashContext;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.HitLocation;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3b unit tests for Features C2 & C3:
 * - C2: Telegraph-free blade-first parry/clash, Graze, Equal-Power Clash (<=10% + 2t mutual pause + HITSTOP),
 *   Power Overwhelm (stronger wins, weaker pushed back + mitigated body hit once + clash stagger), sweep-order symmetry
 * - C3: Deflect (Power Gear downshift + back input <=3t before contact -> 6t single-use Cross Counter),
 *   retreat forfeit, Fast Thrust bypass, Mutual Hit, dodge Cross Counter hook, AGI+Control posture recovery,
 *   multiplicative Vital x Cross Counter stack
 */
public final class M3bClashDeflectAndCounterTest {

    private M3bClashDeflectAndCounterTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3b.C2.grazeEqualClashTwoTickPauseAndPowerOverwhelmWithoutTelegraph",
                M3bClashDeflectAndCounterTest::testGrazeEqualClashAndPowerOverwhelm);
        register(list, "M6.Trait.duelFootworkRecoversOnlyInActiveTwoFighterParry",
                M3bClashDeflectAndCounterTest::testDuelFootwork);
        register(list, "M3b.C3.deflectSixTickCrossCounterRetreatForfeitAndPostureRecovery",
                M3bClashDeflectAndCounterTest::testDeflectCrossCounterRetreatForfeitAndRecovery);
        register(list, "M3b.C3.fastThrustBypassMutualHitAndMultiplicativeVitalCrossCounter",
                M3bClashDeflectAndCounterTest::testFastThrustMutualHitAndMultiplicativeStack);
        register(list, "M3b.C2.pauseAndDeflectRecoveryBlockRollDashJumpDrawAndHoldGearBuffer",
                M3bClashDeflectAndCounterTest::testPauseAndDeflectRecoveryLock);
        register(list, "M3b.C2.bladeClashWithUnregisteredMobCreatesZeroYamlProfiles",
                M3bClashDeflectAndCounterTest::testBladeClashWithUnregisteredMobZeroYaml);
        register(list, "M3b.C3.deflectActionWithoutPowerDownshiftFailsToDeflect",
                M3bClashDeflectAndCounterTest::testDeflectActionWithoutPowerDownshiftFails);
        register(list, "M3b.C3.simultaneousMutualSweepNearCriticalStaggerIsOrderIndependent",
                M3bClashDeflectAndCounterTest::testSimultaneousMutualSweepNearCriticalStaggerOrderIndependent);
        return list;
    }

    private static void testDuelFootwork() throws Exception {
        Path dir = TestAssertions.createTempDir("m6_duel_footwork_");
        try (IsekaiRpgRuntime runtime = IsekaiRpgRuntime.create(dir)) {
            var proto = new Stage2CombatPrototypeService(runtime, new CombatMessengerService());
            var engine = proto.engine();
            var circles = proto.combatCircleService();
            UUID trainee = UUID.randomUUID();
            UUID opponent = UUID.randomUUID();
            runtime.profileService().createOrLoad(trainee).setActiveClassId("NRM_DUEL_INITIATE");
            runtime.profileService().createOrLoad(opponent);
            circles.recordCombatantPosition(trainee, 807, 81, 650);
            circles.recordCombatantPosition(opponent, 809, 81, 650);
            var circle = circles.onPvpHitLanded(trainee, opponent, 10, 1);
            assertTrue(circle != null, "active PvP circle");
            var parry = new BladeClashContext(10, trainee, 1, 0, false, false,
                    opponent, 2, 0, false, 0, new Vec3f(0, 1, 0));
            assertEquals("EQUAL_CLASH", engine.clashResolver().resolveBladeClash(parry).clashTypeTag(),
                    "a successful blade-first parry");
            assertEquals(1, engine.getActionPauseTicks(trainee), "only the trainee recovers one tick earlier");
            assertEquals(2, engine.getActionPauseTicks(opponent), "opponent keeps the standard pause");

            circle.setState(CombatChannelConstants.CIRCLE_PAUSED);
            engine.clashResolver().resolveBladeClash(parry);
            assertEquals(2, engine.getActionPauseTicks(trainee), "paused circle cannot activate footwork");
        }
    }

    private static void testGrazeEqualClashAndPowerOverwhelm() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c2_clash_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            UUID fighterA = UUID.randomUUID();
            UUID fighterB = UUID.randomUUID();
            rt.profileService().createOrLoad(fighterA);
            rt.profileService().createOrLoad(fighterB);
            // Low Reaction (no telegraph visible) — parry/clash still functions identically!
            engine.statService().setTrialBaseStat(fighterA, CombatStatType.REACTION, 4.0);
            engine.statService().setTrialBaseStat(fighterB, CombatStatType.REACTION, 4.0);
            engine.statService().setTrialBaseStat(fighterA, CombatStatType.STR, 22.0);
            engine.statService().setTrialBaseStat(fighterB, CombatStatType.STR, 22.0);

            // 1. GRAZE: tip/outer-radius contact (blade distance 0.12 > 0.14*0.72 = 0.1008)
            ActiveAttackState grazeA = engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            ActiveAttackState grazeB = engine.processInputFrame(fighterB, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            grazeA.setClipTick(5.0f);
            grazeB.setClipTick(5.0f);

            Vec3f gBaseA = new Vec3f(-0.4f, 1.2f, 0.5f);
            Vec3f gTipA = new Vec3f(-0.4f, 1.2f, 1.5f);
            Vec3f gCurrBaseA = new Vec3f(0.4f, 1.2f, 0.5f);
            Vec3f gCurrTipA = new Vec3f(0.4f, 1.2f, 1.5f);

            // Co-locate opponent blade 0.12m above attacker blade at x=0 -> inside 0.14m radius, outside 0.72*0.14=0.1008m -> GRAZE
            ArticulatedTargetVolume bodyB = ArticulatedTargetVolume.fromFallbackAabb(fighterB, 0.0, 0.0, 2.5, 0.30f, 1.80f);
            ArticulatedTargetVolume armedGrazeB = new ArticulatedTargetVolume(
                    fighterB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyB.broadphaseAabb(), bodyB.bodyParts(),
                    true, grazeB.attackId(),
                    new Vec3f(0.0f, 1.32f, 0.5f), new Vec3f(0.0f, 1.32f, 1.5f),
                    new Vec3f(0.0f, 1.32f, 0.5f), new Vec3f(0.0f, 1.32f, 1.5f),
                    0, false);

            List<SweepTickEvent> grazeEvs = engine.sweepEngine().sweepAndResolve(
                    10L, fighterA, fighterA, grazeA.attackId(), 0,
                    gBaseA, gTipA, gCurrBaseA, gCurrTipA,
                    6.0, 1.0f, 0, false, false,
                    List.of(armedGrazeB), Integer.MAX_VALUE,
                    engine.clashResolver(), ctx -> null
            );
            assertEquals(1, grazeEvs.size(), "Graze emits 1 clash event");
            assertEquals("GRAZE", grazeEvs.get(0).clashOutcome().clashTypeTag(), "Classified as GRAZE");
            assertFalse(grazeEvs.get(0).clashOutcome().blocksBodyPenetration(), "Graze does not full-stop penetration");
            assertEquals(0, engine.getActionPauseTicks(fighterA), "Graze imposes 0 clash pause ticks");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_GRAZE),
                    "VFX_GRAZE emitted");

            // 2. EQUAL-POWER CLASH: <=10% effective power diff -> mutual stop + 2-tick mutual pause + VFX_EQUAL_CLASH + VFX_HITSTOP
            engine.onEpisodeReset();
            vfxEvents.clear();
            engine.statService().setTrialBaseStat(fighterA, CombatStatType.STR, 22.0);
            engine.statService().setTrialBaseStat(fighterB, CombatStatType.STR, 22.0);
            engine.gearService().requestTargetGears(fighterA, 0, 2, false, false, 1L, engine.statService().snapshot(fighterA), 20L);
            engine.gearService().requestTargetGears(fighterB, 0, 2, false, false, 1L, engine.statService().snapshot(fighterB), 20L);

            ActiveAttackState eqA = engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            ActiveAttackState eqB = engine.processInputFrame(fighterB, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            eqA.setClipTick(5.0f);
            eqB.setClipTick(5.0f);

            var poseA = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, eqA.clipId(), MotionPhase.ACTIVE,
                    5.0f, 20L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume bodyBClose = ArticulatedTargetVolume.fromFallbackAabb(fighterB, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedEqB = new ArticulatedTargetVolume(
                    fighterB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyBClose.broadphaseAabb(), bodyBClose.bodyParts(),
                    true, eqB.attackId(),
                    poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(),
                    2, false);

            double defABefore = rt.defenseService().getDefense(fighterA);
            double defBBefore = rt.defenseService().getDefense(fighterB);
            List<SweepTickEvent> eqEvs = engine.stepActiveAttackSweep(
                    fighterA, 20L, 0, 0, 0, 0f, 0f, List.of(armedEqB), Integer.MAX_VALUE, null);
            assertTrue(eqEvs.stream().anyMatch(e -> e.bladeClash() && "EQUAL_CLASH".equals(e.clashOutcome().clashTypeTag())),
                    "Classified as EQUAL_CLASH");
            assertTrue(engine.getActiveAttack(fighterA) == null && engine.getActiveAttack(fighterB) == null,
                    "Both combatants' attacks stopped on EQUAL_CLASH");
            assertEquals(2, engine.getActionPauseTicks(fighterA), "Fighter A has 2-tick clash pause");
            assertEquals(2, engine.getActionPauseTicks(fighterB), "Fighter B has 2-tick clash pause");
            assertEquals(defABefore, rt.defenseService().getDefense(fighterA), 1e-6, "A took 0 damage");
            assertEquals(defBBefore, rt.defenseService().getDefense(fighterB), 1e-6, "B took 0 damage");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_EQUAL_CLASH),
                    "VFX_EQUAL_CLASH emitted");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_HITSTOP && e.hitstopTicks() == 2),
                    "VFX_HITSTOP(2) emitted");

            // Verify 2-tick pause blocks new swing on tick 20 and tick 21, then unlocks after 2 ticks
            ActiveAttackState blockedDuringPause = engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 21L, 21L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 21L, 1L);
            assertTrue(blockedDuringPause == null, "New attack blocked during 2-tick equal clash pause");
            engine.tickEntityState(fighterA, 21L, 1L, 0f);
            engine.tickEntityState(fighterA, 22L, 1L, 0f);
            assertEquals(0, engine.getActionPauseTicks(fighterA), "Pause expired after 2 ticks");
            ActiveAttackState unlockedAfterPause = engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 23L, 23L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 23L, 1L);
            assertTrue(unlockedAfterPause != null, "Attack allowed once 2-tick pause expires");

            // 3. POWER OVERWHELM: Power 3 (STR 24) vs Power 0 (STR 10) without deflect
            //    Test across BOTH sweep orders: weak sweeps first vs strong sweeps first
            for (int order = 0; order < 2; order++) {
                engine.onEpisodeReset();
                vfxEvents.clear();
                UUID strong = UUID.randomUUID();
                UUID weak = UUID.randomUUID();
                rt.profileService().createOrLoad(strong);
                rt.profileService().createOrLoad(weak);
                engine.statService().setTrialBaseStat(strong, CombatStatType.STR, 24.0);
                engine.statService().setTrialBaseStat(weak, CombatStatType.STR, 10.0);
                engine.gearService().requestTargetGears(strong, 0, 3, false, false, 1L, engine.statService().snapshot(strong), 30L);
                engine.gearService().requestTargetGears(weak, 0, 0, false, false, 1L, engine.statService().snapshot(weak), 30L);

                double strongDef0 = rt.defenseService().getDefense(strong);
                double weakDef0 = rt.defenseService().getDefense(weak);

                ActiveAttackState atkS = engine.processInputFrame(strong, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 1, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
                ActiveAttackState atkW = engine.processInputFrame(weak, new C2sInputFrame(
                        JointMotionSchema.SCHEMA_VERSION, 1, 30L, 30L, 1L, 0, 0, 0, 0, 0,
                        CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
                atkS.setClipTick(5.0f);
                atkW.setClipTick(5.0f);

                // Strong blade sweeps from x=-0.7 to +0.7 at z=1.0; Weak body at z=1.35; Weak blade meets at x=-0.35
                Vec3f sPrevB = new Vec3f(-0.7f, 1.2f, 0.5f), sPrevT = new Vec3f(-0.7f, 1.2f, 1.4f);
                Vec3f sCurrB = new Vec3f(0.7f, 1.2f, 0.5f), sCurrT = new Vec3f(0.7f, 1.2f, 1.4f);
                Vec3f wPrevB = new Vec3f(-0.35f, 1.2f, 0.5f), wPrevT = new Vec3f(-0.35f, 1.2f, 1.4f);
                Vec3f wCurrB = new Vec3f(-0.35f, 1.2f, 0.5f), wCurrT = new Vec3f(-0.35f, 1.2f, 1.4f);

                ArticulatedTargetVolume wBody = ArticulatedTargetVolume.fromFallbackAabb(weak, 0.0, 0.0, 1.35, 0.30f, 1.80f);
                ArticulatedTargetVolume sBody = ArticulatedTargetVolume.fromFallbackAabb(strong, 0.0, 0.0, -0.5, 0.30f, 1.80f);
                ArticulatedTargetVolume armedWeakForStrong = new ArticulatedTargetVolume(
                        weak, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        wBody.broadphaseAabb(), wBody.bodyParts(),
                        true, atkW.attackId(), wPrevB, wPrevT, wCurrB, wCurrT, 0, false);
                ArticulatedTargetVolume armedStrongForWeak = new ArticulatedTargetVolume(
                        strong, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                        sBody.broadphaseAabb(), sBody.bodyParts(),
                        true, atkS.attackId(), sPrevB, sPrevT, sCurrB, sCurrT, 3, false);

                if (order == 0) {
                    engine.sweepEngine().sweepAndResolve(30L, strong, strong, atkS.attackId(), 0,
                            sPrevB, sPrevT, sCurrB, sCurrT, atkS.baseDamage(), atkS.powerMultiplier(), 3, false, false,
                            List.of(armedWeakForStrong), Integer.MAX_VALUE, engine.clashResolver(),
                            engine.activeHitResolutionHook());
                    engine.sweepEngine().sweepAndResolve(30L, weak, weak, atkW.attackId(), 0,
                            wPrevB, wPrevT, wCurrB, wCurrT, atkW.baseDamage(), atkW.powerMultiplier(), 0, false, false,
                            List.of(armedStrongForWeak), Integer.MAX_VALUE, engine.clashResolver(),
                            engine.activeHitResolutionHook());
                } else {
                    engine.sweepEngine().sweepAndResolve(30L, weak, weak, atkW.attackId(), 0,
                            wPrevB, wPrevT, wCurrB, wCurrT, atkW.baseDamage(), atkW.powerMultiplier(), 0, false, false,
                            List.of(armedStrongForWeak), Integer.MAX_VALUE, engine.clashResolver(),
                            engine.activeHitResolutionHook());
                    engine.sweepEngine().sweepAndResolve(30L, strong, strong, atkS.attackId(), 0,
                            sPrevB, sPrevT, sCurrB, sCurrT, atkS.baseDamage(), atkS.powerMultiplier(), 3, false, false,
                            List.of(armedWeakForStrong), Integer.MAX_VALUE, engine.clashResolver(),
                            engine.activeHitResolutionHook());
                }

                assertEquals(strongDef0, rt.defenseService().getDefense(strong), 1e-6,
                        "Strong side took 0 damage in POWER_OVERWHELM (order=" + order + ")");
                double weakDefAfter = rt.defenseService().getDefense(weak);
                assertTrue(weakDefAfter < weakDef0,
                        "Weak side took mitigated body hit once in POWER_OVERWHELM (order=" + order + ")");
                assertTrue(engine.movementService().consumePendingPaperImpulse(weak) != null,
                        "Weak side received pushback impulse on POWER_OVERWHELM (order=" + order + ")");
                assertTrue(engine.staggerService().getStagger(weak) > 0.0,
                        "Weak side accumulated stagger from power mismatch clash (order=" + order + ")");
                assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_POWER_OVERWHELM),
                        "VFX_POWER_OVERWHELM emitted (order=" + order + ")");
            }
        }
    }

    private static void testDeflectCrossCounterRetreatForfeitAndRecovery() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c3_deflect_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            BladeClashResolver clashResolver = engine.clashResolver();
            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            UUID strongAttacker = UUID.randomUUID();
            UUID deflector = UUID.randomUUID();
            rt.profileService().createOrLoad(strongAttacker);
            rt.profileService().createOrLoad(deflector);
            engine.statService().setTrialBaseStat(strongAttacker, CombatStatType.STR, 24.0);
            engine.statService().setTrialBaseStat(deflector, CombatStatType.STR, 16.0);

            // Deflector raises Power Gear 0 -> 2, then lowers 2 -> 0 + back input <= 3 ticks before contact
            engine.gearService().requestTargetGears(strongAttacker, 0, 3, false, false, 1L,
                    engine.statService().snapshot(strongAttacker), 10L);
            engine.gearService().requestTargetGears(deflector, 0, 2, false, false, 1L,
                    engine.statService().snapshot(deflector), 10L);

            // Tick 12: lower Power Gear 2 -> 0 + hold MOVE_MASK_BACK
            engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 12L, 12L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -2,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, CombatChannelConstants.IN_FLAG_BACK_INPUT, 0),
                    12L, 1L);
            assertEquals(0, engine.gearService().get(deflector).powerGear(), "Power gear lowered to 0");
            assertEquals(12L, engine.gearService().get(deflector).lastPowerDownshiftTick(), "Downshift tick recorded");

            ActiveAttackState strongAtk = engine.processInputFrame(strongAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 12L, 12L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 12L, 1L);
            ActiveAttackState defAtk = engine.getActiveAttack(deflector);
            strongAtk.setClipTick(5.0f);
            defAtk.setClipTick(5.0f);

            // Tick 14 (<= 3 ticks after downshift & back input at 12): blades meet!
            var poseA = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, strongAtk.clipId(), MotionPhase.ACTIVE,
                    5.0f, 14L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume dBody = ArticulatedTargetVolume.fromFallbackAabb(deflector, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedDef = new ArticulatedTargetVolume(
                    deflector, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, defAtk.attackId(),
                    poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(),
                    0, true);

            double defBeforeDeflect = rt.defenseService().getDefense(deflector);
            List<SweepTickEvent> deflectEvs = engine.stepActiveAttackSweep(
                    strongAttacker, 14L, 0, 0, 0, 0f, 0f, List.of(armedDef), Integer.MAX_VALUE, null);

            assertTrue(deflectEvs.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                    "Valid DEFLECT resolved despite lower Power Gear");
            assertEquals(defBeforeDeflect, rt.defenseService().getDefense(deflector), 1e-6,
                    "Deflector took 0 damage");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_DEFLECT),
                    "VFX_DEFLECT emitted");
            assertTrue(clashResolver.isCrossCounterWindowOpen(deflector, 14L), "Cross Counter opened at tick 14");
            assertTrue(clashResolver.isCrossCounterWindowOpen(deflector, 19L), "Cross Counter still open at tick 19 (< 14+6)");
            assertFalse(clashResolver.isCrossCounterWindowOpen(deflector, 20L), "Cross Counter expired at tick 20 (14+6)");
            assertTrue(clashResolver.isCrossCounterUnavoidableAgainst(deflector, strongAttacker, 16L),
                    "Cross Counter unavoidable while deflected attacker has baseline recovery");

            // 2. Continuous backward retreat (>= 2 consecutive ticks without attacking) forfeits Cross Counter early!
            engine.tickEntityState(deflector, 15L, 1L, 0f);
            assertTrue(clashResolver.isCrossCounterWindowOpen(deflector, 15L),
                    "1 tick of retreat does not forfeit yet");
            engine.tickEntityState(deflector, 16L, 1L, 0f);
            assertFalse(clashResolver.isCrossCounterWindowOpen(deflector, 16L),
                    "2 consecutive ticks of continuous backward retreat forfeited Cross Counter early");

            // 3. Back input > 3 ticks before contact fails deflect -> POWER_OVERWHELM
            engine.onEpisodeReset();
            engine.gearService().requestTargetGears(strongAttacker, 0, 3, false, false, 1L,
                    engine.statService().snapshot(strongAttacker), 30L);
            engine.gearService().requestTargetGears(deflector, 0, 2, false, false, 1L,
                    engine.statService().snapshot(deflector), 30L);
            // Back input & downshift at tick 30
            engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 10, 30L, 30L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -2,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, CombatChannelConstants.IN_FLAG_BACK_INPUT, 0),
                    30L, 1L);
            // Wait 5 ticks -> swing at tick 35 (35 - 30 = 5 > 3 ticks)
            ActiveAttackState lateAtkS = engine.processInputFrame(strongAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 11, 35L, 35L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 35L, 1L);
            ActiveAttackState lateAtkD = engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 11, 35L, 35L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 35L, 1L);
            lateAtkS.setClipTick(5.0f);
            lateAtkD.setClipTick(5.0f);
            var poseLate = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, lateAtkS.clipId(), MotionPhase.ACTIVE,
                    5.0f, 35L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume lateArmedD = new ArticulatedTargetVolume(
                    deflector, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, lateAtkD.attackId(),
                    poseLate.bladeBase(), poseLate.bladeTip(), poseLate.bladeBase(), poseLate.bladeTip(),
                    0, false);
            List<SweepTickEvent> lateEvs = engine.stepActiveAttackSweep(
                    strongAttacker, 35L, 0, 0, 0, 0f, 0f, List.of(lateArmedD), Integer.MAX_VALUE, null);
            assertTrue(lateEvs.stream().anyMatch(e -> e.bladeClash() && "POWER_OVERWHELM".equals(e.clashOutcome().clashTypeTag())),
                    "Expired (>3t) downshift+back fails deflect and falls back to POWER_OVERWHELM");

            // 4. High AGI + Control deflected defender recovers posture quickly before Cross Counter hits
            engine.onEpisodeReset();
            UUID agileControlledAttacker = UUID.randomUUID();
            rt.profileService().createOrLoad(agileControlledAttacker);
            engine.statService().setTrialBaseStat(agileControlledAttacker, CombatStatType.STR, 24.0);
            engine.statService().setTrialBaseStat(agileControlledAttacker, CombatStatType.AGI, 24.0);
            engine.statService().setTrialBaseStat(agileControlledAttacker, CombatStatType.DEX, 24.0); // Control ~ 22.8, AGI+Ctrl ~ 46.8
            engine.gearService().requestTargetGears(agileControlledAttacker, 0, 3, false, false, 1L,
                    engine.statService().snapshot(agileControlledAttacker), 50L);
            engine.gearService().requestTargetGears(deflector, 0, 2, false, false, 1L,
                    engine.statService().snapshot(deflector), 50L);

            engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 20, 50L, 50L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -2,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, CombatChannelConstants.IN_FLAG_BACK_INPUT, 0),
                    50L, 1L);
            ActiveAttackState agiAtk = engine.processInputFrame(agileControlledAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 20, 50L, 50L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 50L, 1L);
            ActiveAttackState dAtk2 = engine.getActiveAttack(deflector);
            agiAtk.setClipTick(5.0f);
            dAtk2.setClipTick(5.0f);

            var poseAgi = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, agiAtk.clipId(), MotionPhase.ACTIVE,
                    5.0f, 51L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume armedD2 = new ArticulatedTargetVolume(
                    deflector, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, dAtk2.attackId(),
                    poseAgi.bladeBase(), poseAgi.bladeTip(), poseAgi.bladeBase(), poseAgi.bladeTip(),
                    0, true);
            engine.stepActiveAttackSweep(agileControlledAttacker, 51L, 0, 0, 0, 0f, 0f, List.of(armedD2), Integer.MAX_VALUE, null);

            int recTicks = engine.getDeflectedRecoveryTicks(agileControlledAttacker);
            assertTrue(recTicks <= 3, "High AGI+Control reduces deflected recovery ticks to <= 3 (got " + recTicks + ")");
            // After recTicks, high-AGI+Control defender recovered posture and counter is no longer unavoidable
            assertFalse(clashResolver.isCrossCounterUnavoidableAgainst(deflector, agileControlledAttacker, 51L + recTicks),
                    "Recovered high-AGI+Control defender can guard/parry after posture recovery");

            // 5. External dodge hook opens 6t Cross Counter window
            engine.onEpisodeReset();
            engine.openDodgeCrossCounterWindow(deflector, 70L);
            assertTrue(clashResolver.isCrossCounterWindowOpen(deflector, 75L), "Dodge Cross Counter open at 70+5");
            assertFalse(clashResolver.isCrossCounterWindowOpen(deflector, 76L), "Dodge Cross Counter expired at 70+6");
        }
    }

    private static void testFastThrustMutualHitAndMultiplicativeStack() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c3_thrust_stack_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            BladeClashResolver clashResolver = engine.clashResolver();
            List<S2cCombatVfxEvent> vfxEvents = new ArrayList<>();
            engine.setVfxEventSink(vfxEvents::add);

            // 1. Fast Thrust bypasses wide deflect -> defender takes full thrust hit, no Cross Counter
            UUID thruster = UUID.randomUUID();
            UUID deflector = UUID.randomUUID();
            rt.profileService().createOrLoad(thruster);
            rt.profileService().createOrLoad(deflector);
            engine.statService().setTrialBaseStat(deflector, CombatStatType.STR, 16.0);
            engine.gearService().requestTargetGears(deflector, 0, 2, false, false, 1L,
                    engine.statService().snapshot(deflector), 10L);

            // Deflector lowers Power Gear + back input -> deflect intent
            engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -2,
                    CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0, CombatChannelConstants.IN_FLAG_BACK_INPUT, 0),
                    10L, 1L);
            ActiveAttackState thrustAtk = engine.processInputFrame(thruster, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_THRUST, 0f, 0f, 0, 0, 0), 10L, 1L);
            ActiveAttackState defAtk = engine.getActiveAttack(deflector);
            thrustAtk.setClipTick(3.0f);
            defAtk.setClipTick(5.0f);

            var thrustPose = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, thrustAtk.clipId(), MotionPhase.ACTIVE,
                    3.0f, 11L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume dBody = ArticulatedTargetVolume.fromFallbackAabb(deflector, 0.0, 0.0, 1.3, 0.35f, 1.80f);
            ArticulatedTargetVolume armedD = new ArticulatedTargetVolume(
                    deflector, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, defAtk.attackId(),
                    thrustPose.bladeBase(), thrustPose.bladeTip(), thrustPose.bladeBase(), thrustPose.bladeTip(),
                    0, true);

            double defBeforeThrust = rt.defenseService().getDefense(deflector);
            engine.stepActiveAttackSweep(thruster, 11L, 0, 0, 0, 0f, 0f, List.of(armedD), Integer.MAX_VALUE, null);
            assertEquals(defBeforeThrust - CombatEngineService.BASE_THRUST_DAMAGE, rt.defenseService().getDefense(deflector), 0.1,
                    "Fast Thrust bypassed wide deflect and landed thrust damage");
            assertFalse(clashResolver.isCrossCounterWindowOpen(deflector, 11L),
                    "Deflector failed to open Cross Counter against Fast Thrust");

            // 2. Mutual Hit: blades miss each other, both bodies take damage cleanly once each, swings cancel
            engine.onEpisodeReset();
            UUID f1 = UUID.randomUUID();
            UUID f2 = UUID.randomUUID();
            rt.profileService().createOrLoad(f1);
            rt.profileService().createOrLoad(f2);
            double f1Def0 = rt.defenseService().getDefense(f1);
            double f2Def0 = rt.defenseService().getDefense(f2);

            ActiveAttackState mf1 = engine.processInputFrame(f1, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            ActiveAttackState mf2 = engine.processInputFrame(f2, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            mf1.setClipTick(4.0f);
            mf2.setClipTick(4.0f);

            // Position f1 at (0,0,0) yaw=0 (+Z) and f2 at (0,0,1.3) yaw=180 (-Z) with non-overlapping blades (hasActiveWeapon=false)
            ArticulatedTargetVolume volF2 = ArticulatedTargetVolume.fromFallbackAabb(f2, 0.0, 0.0, 1.35, 0.40f, 1.80f);
            ArticulatedTargetVolume volF1 = ArticulatedTargetVolume.fromFallbackAabb(f1, 0.0, 0.0, -0.05, 0.40f, 1.80f);

            for (int t = 0; t < 5 && (engine.getActiveAttack(f1) != null || engine.getActiveAttack(f2) != null); t++) {
                engine.stepSimultaneousMutualSweeps(
                        f1, 0.0, 0.0, 0.0, 0f, 0f, List.of(volF2),
                        f2, 0.0, 0.0, 1.3, 180f, 0f, List.of(volF1),
                        20L + t
                );
            }
            assertTrue(rt.defenseService().getDefense(f1) < f1Def0 && rt.defenseService().getDefense(f2) < f2Def0,
                    "Mutual Hit dealt body damage to both combatants");
            assertTrue(engine.getActiveAttack(f1) == null && engine.getActiveAttack(f2) == null,
                    "Both active swings cancelled after Mutual Hit");

            // 3. Multiplicative Vital x Cross Counter stack + single-use consumption
            engine.onEpisodeReset();
            vfxEvents.clear();
            UUID counterAttacker = UUID.randomUUID();
            UUID target = UUID.randomUUID();
            rt.profileService().createOrLoad(counterAttacker);
            rt.profileService().createOrLoad(target);
            double tDef0 = rt.defenseService().getDefense(target);

            // Open Cross Counter at tick 40 (DEX=10 -> vital=1.20, CC=1.25 -> multiplicative = 1.50x)
            engine.openDodgeCrossCounterWindow(counterAttacker, 40L);
            ActiveAttackState ccAtk = engine.processInputFrame(counterAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 41L, 41L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 41L, 1L);
            ccAtk.setClipTick(4.0f);

            Box3f vitalBox = new Box3f(-0.45f, 0.70f, 0.85f, 0.45f, 1.65f, 1.75f);
            ArticulatedTargetVolume vitalTarget = new ArticulatedTargetVolume(
                    target, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true,
                    vitalBox, List.of(new BodySubVolume(HitLocation.TORSO, true, vitalBox)),
                    false, 0L, null, null, null, null, 0, false);

            for (int t = 0; t < 4 && engine.getActiveAttack(counterAttacker) != null; t++) {
                engine.stepActiveAttackSweep(counterAttacker, 41L + t, 0, 0, 0, 0f, 0f,
                        List.of(vitalTarget), Integer.MAX_VALUE, null);
            }
            double expectedStacked = CombatEngineService.BASE_SLASH_DAMAGE
                    * CombatBalanceConfig.VITAL_BASE_MULTIPLIER
                    * CombatBalanceConfig.CROSS_COUNTER_MULTIPLIER; // 6.0 * 1.20 * 1.25 = 9.0
            assertEquals(tDef0 - expectedStacked, rt.defenseService().getDefense(target), 0.05,
                    "Multiplicative Vital x Cross Counter stack applied once (" + expectedStacked + ")");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_CROSS_COUNTER),
                    "VFX_CROSS_COUNTER emitted");
            assertTrue(vfxEvents.stream().anyMatch(e -> e.eventType() == CombatChannelConstants.VFX_VITAL_HIT),
                    "VFX_VITAL_HIT emitted alongside VFX_CROSS_COUNTER");
            assertFalse(clashResolver.isCrossCounterWindowOpen(counterAttacker, 42L),
                    "Cross Counter consumed after single strike");
        }
    }

    private static void testPauseAndDeflectRecoveryLock() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_lock_pause_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();

            UUID fighterA = UUID.randomUUID();
            UUID fighterB = UUID.randomUUID();
            rt.profileService().createOrLoad(fighterA);
            rt.profileService().createOrLoad(fighterB);
            engine.statService().setTrialBaseStat(fighterA, CombatStatType.AGI, 20.0);
            engine.statService().setTrialBaseStat(fighterA, CombatStatType.STR, 22.0);
            engine.statService().setTrialBaseStat(fighterB, CombatStatType.STR, 22.0);
            engine.combatStateService().requestDraw(fighterA, 20.0);
            engine.combatStateService().tickEntity(fighterA, 1L);
            for (long t = 2L; t <= 10L; t++) {
                engine.combatStateService().tickEntity(fighterA, t);
            }
            assertEquals(CombatStateService.CombatMode.DRAWN, engine.combatStateService().getOrCreate(fighterA).mode(),
                    "Fighter A drawn before equal clash");

            // Trigger EQUAL_CLASH -> 2-tick pause
            engine.gearService().requestTargetGears(fighterA, 0, 2, false, false, 1L, engine.statService().snapshot(fighterA), 10L);
            engine.gearService().requestTargetGears(fighterB, 0, 2, false, false, 1L, engine.statService().snapshot(fighterB), 10L);
            ActiveAttackState eqA = engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            ActiveAttackState eqB = engine.processInputFrame(fighterB, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            eqA.setClipTick(5.0f);
            eqB.setClipTick(5.0f);
            var poseA = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, eqA.clipId(), MotionPhase.ACTIVE,
                    5.0f, 10L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume bodyB = ArticulatedTargetVolume.fromFallbackAabb(fighterB, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedB = new ArticulatedTargetVolume(
                    fighterB, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    bodyB.broadphaseAabb(), bodyB.bodyParts(),
                    true, eqB.attackId(), poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(),
                    2, false);
            engine.stepActiveAttackSweep(fighterA, 10L, 0, 0, 0, 0f, 0f, List.of(armedB), Integer.MAX_VALUE, null);

            assertEquals(2, engine.getActionPauseTicks(fighterA), "2-tick EQUAL_CLASH pause active");
            assertTrue(engine.isActionLocked(fighterA), "isActionLocked true during EQUAL_CLASH pause");

            // Attempt ROLL + DASH + JUMP + SHEATHE + speed gear upshift during pause
            engine.processInputFrame(fighterA, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 10L, 10L, 1L,
                    CombatChannelConstants.MOVE_MASK_JUMP | CombatChannelConstants.MOVE_MASK_FORWARD,
                    CombatChannelConstants.DASH_FORWARD, 2, 1, 0,
                    CombatChannelConstants.ACTION_ROLL, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_SHEATHE | CombatChannelConstants.IN_FLAG_ROLL | CombatChannelConstants.IN_FLAG_JUMP, 0),
                    10L, 1L);

            assertEquals(Posture.GROUNDED, engine.movementService().getOrCreate(fighterA).posture(),
                    "ROLL/DASH/JUMP blocked during EQUAL_CLASH pause");
            assertEquals(CombatStateService.CombatMode.DRAWN, engine.combatStateService().getOrCreate(fighterA).mode(),
                    "Draw/Sheathe blocked during EQUAL_CLASH pause");
            assertEquals(0, engine.gearService().get(fighterA).speedGear(),
                    "Gear upshift buffered (not applied immediately) during EQUAL_CLASH pause");
            assertTrue(engine.gearService().get(fighterA).hasBufferedInput(),
                    "Gear upshift held in buffer during EQUAL_CLASH pause");

            // Tick 11 (pause 2 -> 1): buffer MUST stay held mid-pause
            engine.tickEntityState(fighterA, 11L, 1L, 0f);
            assertEquals(1, engine.getActionPauseTicks(fighterA), "Pause at 1 remaining tick");
            assertTrue(engine.isActionLocked(fighterA), "Still action-locked at 1 remaining pause tick");
            assertEquals(0, engine.gearService().get(fighterA).speedGear(),
                    "Buffered gear still held mid-pause at remaining=1");

            // Tick 12 (pause 1 -> 0): pause expires and buffered gear flushes
            engine.tickEntityState(fighterA, 12L, 1L, 0f);
            assertEquals(0, engine.getActionPauseTicks(fighterA), "Pause expired at tick 12");
            assertFalse(engine.isActionLocked(fighterA), "Action unlocked when pause expires");
            assertEquals(1, engine.gearService().get(fighterA).speedGear(),
                    "Buffered gear flushes cleanly once pause expires");

            // 2. DEFLECT recovery blocks ROLL/DASH/JUMP and attack initiation
            engine.onEpisodeReset();
            UUID attacker = UUID.randomUUID();
            UUID deflector = UUID.randomUUID();
            rt.profileService().createOrLoad(attacker);
            rt.profileService().createOrLoad(deflector);
            engine.statService().setTrialBaseStat(attacker, CombatStatType.STR, 24.0);
            engine.statService().setTrialBaseStat(deflector, CombatStatType.STR, 16.0);
            engine.gearService().requestTargetGears(attacker, 0, 3, false, false, 1L, engine.statService().snapshot(attacker), 20L);
            engine.gearService().requestTargetGears(deflector, 0, 2, false, false, 1L, engine.statService().snapshot(deflector), 20L);

            engine.processInputFrame(deflector, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 21L, 21L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, -2,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, CombatChannelConstants.IN_FLAG_BACK_INPUT, 0),
                    21L, 1L);
            ActiveAttackState atk = engine.processInputFrame(attacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 21L, 21L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 21L, 1L);
            ActiveAttackState defAtk = engine.getActiveAttack(deflector);
            atk.setClipTick(5.0f);
            defAtk.setClipTick(5.0f);
            var poseDef = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, atk.clipId(), MotionPhase.ACTIVE,
                    5.0f, 22L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume dBody = ArticulatedTargetVolume.fromFallbackAabb(deflector, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedD = new ArticulatedTargetVolume(
                    deflector, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, defAtk.attackId(), poseDef.bladeBase(), poseDef.bladeTip(), poseDef.bladeBase(), poseDef.bladeTip(),
                    0, true);
            List<SweepTickEvent> defEvs = engine.stepActiveAttackSweep(
                    attacker, 22L, 0, 0, 0, 0f, 0f, List.of(armedD), Integer.MAX_VALUE, null);
            assertTrue(defEvs.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                    "DEFLECT resolved");
            int recTicks = engine.getDeflectedRecoveryTicks(attacker);
            assertTrue(recTicks > 0, "Deflected attacker enters posture recovery");
            assertTrue(engine.isActionLocked(attacker), "isActionLocked true during DEFLECT recovery");

            ActiveAttackState counterAttempt = engine.processInputFrame(attacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 22L, 22L, 1L,
                    CombatChannelConstants.MOVE_MASK_JUMP | CombatChannelConstants.MOVE_MASK_FORWARD,
                    CombatChannelConstants.DASH_FORWARD, 2, 0, 0,
                    CombatChannelConstants.ACTION_ROLL, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_ROLL | CombatChannelConstants.IN_FLAG_JUMP, 0),
                    22L, 1L);
            assertTrue(counterAttempt == null, "Attack blocked during DEFLECT recovery");
            assertEquals(Posture.GROUNDED, engine.movementService().getOrCreate(attacker).posture(),
                    "ROLL/DASH/JUMP blocked during DEFLECT recovery so Cross Counter remains undodgeable");

            ActiveAttackState slashAttempt = engine.processInputFrame(attacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 22L, 22L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 22L, 1L);
            assertTrue(slashAttempt == null, "Slash blocked during DEFLECT recovery");

            for (int i = 0; i < recTicks; i++) {
                engine.tickEntityState(attacker, 23L + i, 1L, 0f);
            }
            assertEquals(0, engine.getDeflectedRecoveryTicks(attacker), "Deflect recovery expired");
            assertFalse(engine.isActionLocked(attacker), "Unlocked after deflect recovery expires");
        }
    }

    private static void testBladeClashWithUnregisteredMobZeroYaml() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_clash_mob_yaml_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();

            UUID playerId = UUID.randomUUID();
            UUID unregisteredMobId = UUID.randomUUID();
            rt.profileService().createOrLoad(playerId);

            // Player clashes blades against an unregistered non-player entity UUID (no ProfileService, no NpcStatSheet)
            ActiveAttackState playerAtk = engine.processInputFrame(playerId, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 10L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            playerAtk.setClipTick(5.0f);
            var poseA = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, playerAtk.clipId(), MotionPhase.ACTIVE,
                    5.0f, 10L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);

            ArticulatedTargetVolume mobBody = ArticulatedTargetVolume.fromFallbackAabb(
                    unregisteredMobId, SkeletonType.HAMLET_IRON_GOLEM, ArmorGrade.HEAVY, true,
                    0.0, 0.0, 1.3, 0.50f, 2.0f);
            ArticulatedTargetVolume armedMob = new ArticulatedTargetVolume(
                    unregisteredMobId, SkeletonType.HAMLET_IRON_GOLEM, ArmorGrade.HEAVY, true,
                    mobBody.broadphaseAabb(), mobBody.bodyParts(),
                    true, 999L,
                    poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(),
                    1, false);

            List<SweepTickEvent> events = engine.stepActiveAttackSweep(
                    playerId, 10L, 0, 0, 0, 0f, 0f, List.of(armedMob), Integer.MAX_VALUE, null);
            assertTrue(events.stream().anyMatch(SweepTickEvent::bladeClash),
                    "Blade clash resolved against unregistered armed mob");
            assertFalse(rt.profileService().hasPersistedProfile(unregisteredMobId),
                    "Zero in-memory PlayerRpgProfile created for unregistered mob on blade clash");
            assertFalse(Files.exists(dir.resolve("players").resolve(unregisteredMobId + ".yml")),
                    "Zero players/<mob-uuid>.yml created on disk on blade clash");
        }
    }

    private static void testDeflectActionWithoutPowerDownshiftFails() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c32_no_downshift_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();
            BladeClashResolver clashResolver = engine.clashResolver();

            UUID strongAttacker = UUID.randomUUID();
            UUID defender = UUID.randomUUID();
            rt.profileService().createOrLoad(strongAttacker);
            rt.profileService().createOrLoad(defender);
            engine.statService().setTrialBaseStat(strongAttacker, CombatStatType.STR, 24.0);
            engine.statService().setTrialBaseStat(defender, CombatStatType.STR, 16.0);

            engine.gearService().requestTargetGears(strongAttacker, 0, 3, false, false, 1L,
                    engine.statService().snapshot(strongAttacker), 10L);
            // Defender stays at powerGear = 0 with NO prior Power Gear downshift
            assertEquals(0, engine.gearService().getOrCreate(defender, engine.statService().snapshot(defender)).powerGear(),
                    "Defender starts at powerGear=0");
            assertTrue(engine.gearService().get(defender).lastPowerDownshiftTick() < 0L,
                    "No Power Gear downshift recorded");

            ActiveAttackState strongAtk = engine.processInputFrame(strongAttacker, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 12L, 12L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 12L, 1L);
            ActiveAttackState defBackAtk = engine.processInputFrame(defender, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 12L, 12L, 1L,
                    CombatChannelConstants.MOVE_MASK_BACK, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_DEFLECT_BACK, 0f, 0f, 0,
                    CombatChannelConstants.IN_FLAG_BACK_INPUT, 0), 12L, 1L);
            strongAtk.setClipTick(5.0f);
            defBackAtk.setClipTick(5.0f);

            var poseA = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, strongAtk.clipId(), MotionPhase.ACTIVE,
                    5.0f, 13L, 0, 0, 0, 0f, 0f, 0f, 0f, null, null);
            ArticulatedTargetVolume dBody = ArticulatedTargetVolume.fromFallbackAabb(defender, 0.0, 0.0, 1.3, 0.30f, 1.80f);
            ArticulatedTargetVolume armedDef = new ArticulatedTargetVolume(
                    defender, SkeletonType.PLAYER, ArmorGrade.NONE_SHIRT, true,
                    dBody.broadphaseAabb(), dBody.bodyParts(),
                    true, defBackAtk.attackId(),
                    poseA.bladeBase(), poseA.bladeTip(), poseA.bladeBase(), poseA.bladeTip(),
                    0, true);

            List<SweepTickEvent> evs = engine.stepActiveAttackSweep(
                    strongAttacker, 13L, 0, 0, 0, 0f, 0f, List.of(armedDef), Integer.MAX_VALUE, null);
            assertTrue(evs.stream().anyMatch(SweepTickEvent::bladeClash), "Blade clash occurred");
            assertFalse(evs.stream().anyMatch(e -> e.bladeClash() && "DEFLECT".equals(e.clashOutcome().clashTypeTag())),
                    "ACTION_DEFLECT_BACK at powerGear=0 without Power Gear downshift MUST NOT trigger DEFLECT");
            assertTrue(evs.stream().anyMatch(e -> e.bladeClash() && "POWER_OVERWHELM".equals(e.clashOutcome().clashTypeTag())),
                    "Without Power Gear downshift, stronger strike resolves as POWER_OVERWHELM");
            assertFalse(clashResolver.isCrossCounterWindowOpen(defender, 13L),
                    "Cross Counter window MUST NOT open without Power Gear downshift");
        }
    }

    private static void testSimultaneousMutualSweepNearCriticalStaggerOrderIndependent() throws Exception {
        Path dir = TestAssertions.createTempDir("m3b_c37_order_stagger_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            CombatEngineService engine = proto.engine();

            double[] dmgOrderAB = runMutualSweepNearStagger(rt, engine, true);
            double[] dmgOrderBA = runMutualSweepNearStagger(rt, engine, false);

            assertTrue(dmgOrderAB[0] > 0.0 && dmgOrderAB[1] > 0.0,
                    "Both fighters deal simultaneous mutual damage in (A,B) order: A_taken=" + dmgOrderAB[0]
                            + ", B_taken=" + dmgOrderAB[1]);
            assertEquals(dmgOrderAB[0], dmgOrderBA[0], 1e-6,
                    "Fighter A defense damage identical across (A,B) and (B,A) orders");
            assertEquals(dmgOrderAB[1], dmgOrderBA[1], 1e-6,
                    "Fighter B defense damage identical across (A,B) and (B,A) orders");
            assertEquals(dmgOrderAB[2], dmgOrderBA[2], 1e-6,
                    "Fighter A stagger identical across (A,B) and (B,A) orders");
            assertEquals(dmgOrderAB[3], dmgOrderBA[3], 1e-6,
                    "Fighter B stagger identical across (A,B) and (B,A) orders");
        }
    }

    private static double[] runMutualSweepNearStagger(
            IsekaiRpgRuntime rt,
            CombatEngineService engine,
            boolean orderAFirst
    ) {
        engine.onEpisodeReset();
        UUID fighterA = UUID.nameUUIDFromBytes("fighter-A".getBytes());
        UUID fighterB = UUID.nameUUIDFromBytes("fighter-B".getBytes());
        rt.profileService().createOrLoad(fighterA);
        rt.profileService().createOrLoad(fighterB);
        rt.profileService().createOrLoad(fighterA).setCurrentDefense(50.0);
        rt.profileService().createOrLoad(fighterB).setCurrentDefense(50.0);

        // Pre-load fighterB to 93.6 stagger (1 hit of 6.0 dmg -> +10.8 stagger >= 100.0 Critical Stagger)
        engine.staggerService().accumulateFromHit(
                fighterB, 52.0, 0, false, false, false,
                engine.statService().snapshot(fighterA),
                engine.statService().snapshot(fighterB),
                ArmorGrade.NONE_SHIRT, 1.0, 10L
        );
        assertFalse(engine.isCriticallyStaggered(fighterB), "B starts just below Critical Stagger threshold");

        ActiveAttackState atkA = engine.processInputFrame(fighterA, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
        ActiveAttackState atkB = engine.processInputFrame(fighterB, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 1, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
        atkA.setClipTick(5.0f);
        atkB.setClipTick(5.0f);

        ArticulatedTargetVolume volB = ArticulatedTargetVolume.fromFallbackAabb(fighterB, 0.0, 0.0, 1.35, 0.45f, 1.80f);
        ArticulatedTargetVolume volA = ArticulatedTargetVolume.fromFallbackAabb(fighterA, 0.0, 0.0, -0.05, 0.45f, 1.80f);

        // Step tick 20 with empty targets to establish prevBlade at clipTick 5.0 -> 6.0
        engine.stepSimultaneousMutualSweeps(
                fighterA, 0.0, 0.0, 0.0, 0f, 0f, List.of(),
                fighterB, 0.0, 0.0, 1.3, 180f, 0f, List.of(),
                20L
        );

        // Now on tick 21 both sweep 5.0 -> 6.0 simultaneously while B is near Critical Stagger
        if (orderAFirst) {
            engine.stepSimultaneousMutualSweeps(
                    fighterA, 0.0, 0.0, 0.0, 0f, 0f, List.of(volB),
                    fighterB, 0.0, 0.0, 1.3, 180f, 0f, List.of(volA),
                    21L
            );
        } else {
            engine.stepSimultaneousMutualSweeps(
                    fighterB, 0.0, 0.0, 1.3, 180f, 0f, List.of(volA),
                    fighterA, 0.0, 0.0, 0.0, 0f, 0f, List.of(volB),
                    21L
            );
        }

        assertTrue(engine.isCriticallyStaggered(fighterB),
                "Fighter B enters Critical Stagger after simultaneous mutual tick");
        assertTrue(engine.getActiveAttack(fighterA) == null && engine.getActiveAttack(fighterB) == null,
                "Both mutual attacks cleared after batch finishes");
        assertTrue(engine.processInputFrame(fighterB, new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION, 2, 22L, 22L, 1L, 0, 0, 0, 0, 0,
                CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 22L, 1L) == null,
                "Fighter B blocked on subsequent tick T+1");

        double aTaken = 50.0 - rt.defenseService().getDefense(fighterA);
        double bTaken = 50.0 - rt.defenseService().getDefense(fighterB);
        double aStag = engine.staggerService().getStagger(fighterA);
        double bStag = engine.staggerService().getStagger(fighterB);
        return new double[]{aTaken, bTaken, aStag, bStag};
    }
}
