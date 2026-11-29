package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.movement.CombatMovementService.ActionOutcome;
import com.isekai.rpg.combat.movement.CombatMovementState;
import com.isekai.rpg.combat.movement.CombatMovementState.Posture;
import com.isekai.rpg.combat.skill.SkillDefinition.SkillForm;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.core.IsekaiRpgRuntime;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3a unit tests for B3 (directional movement, tap/hold jump, dash -1 gear, dash<->jump links),
 * B4 (mouse curve window, 6 posture variations, wobble in pose + hitbox, Swordsman 0 wobble),
 * B5 (fast thrust with zero delay on basic slash), and B6 (Chogosok straight vs Control curved skill).
 */
public final class M3aMovementAndAttackTest {

    private M3aMovementAndAttackTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3a.Movement.tapHoldJumpDirectionalDashAndBidirectionalLinks",
                M3aMovementAndAttackTest::testMovementJumpDashAndLinks);
        register(list, "M3a.Attack.curveWindowSixVariationsAndWobbleInPoseAndHitbox",
                M3aMovementAndAttackTest::testCurveVariationsAndWobble);
        register(list, "M3a.Attack.fastThrustNoSlashDelayAndBypassFlag",
                M3aMovementAndAttackTest::testFastThrustNoDelay);
        register(list, "M3a.Skill.stationaryLockControlThresholdGestureWindowAndFallback",
                M3aMovementAndAttackTest::testChogosokSkillAndDerivative);
        register(list, "M3a.Skill.stationaryLockBlocksDashRollJumpAndMoveMaskUntilUnlocked",
                M3aMovementAndAttackTest::testStationarySkillDodgeAndMoveLock);
        register(list, "M3a.Movement.pendingPaperImpulseSurvivesTickAndConsumedOnce",
                M3aMovementAndAttackTest::testPendingPaperImpulseSurvivesTickAndConsumedOnce);
        return list;
    }

    private static CombatEngineService createEngine(IsekaiRpgRuntime rt) {
        CombatResolverService resolver = (CombatResolverService) rt.combatService();
        return new CombatEngineService(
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
    }

    private static void testMovementJumpDashAndLinks() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_move_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);
            UUID pid = UUID.randomUUID();
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 24.0);
            engine.statService().setTrialBaseStat(pid, CombatStatType.VIT, 20.0);

            var stats = engine.statService().snapshot(pid);
            GearStaminaService gearSvc = engine.gearService();
            CombatMovementService mvSvc = engine.movementService();

            // 1. Tap jump vs Hold jump
            ActionOutcome tap = mvSvc.tryStartJump(pid, CombatChannelConstants.MOVE_MASK_FORWARD, 1, 0f, stats, gearSvc, false);
            assertTrue(tap.accepted(), "Tap jump accepted");
            double tapVy = mvSvc.getOrCreate(pid).vy();
            double tapHoriz = mvSvc.getOrCreate(pid).horizontalSpeed();
            mvSvc.resetForEpisode(pid);

            ActionOutcome hold = mvSvc.tryStartJump(pid, CombatChannelConstants.MOVE_MASK_FORWARD, 5, 0f, stats, gearSvc, false);
            assertTrue(hold.accepted(), "Hold jump accepted");
            double holdVy = mvSvc.getOrCreate(pid).vy();
            double holdHoriz = mvSvc.getOrCreate(pid).horizontalSpeed();
            assertTrue(holdVy > tapVy, "Hold jump has higher vertical velocity than tap jump");
            assertTrue(tapHoriz > holdHoriz, "Tap jump preserves higher horizontal burst than hold jump");
            mvSvc.resetForEpisode(pid);

            // 2. Directional dash speeds & -1 speed gear + -12 stamina
            gearSvc.requestTargetGears(pid, 3, 0, false, false, 1L, stats);
            GearStaminaState gs = gearSvc.get(pid);
            double stamBefore = gs.stamina();
            ActionOutcome fwdDash = mvSvc.tryStartDash(pid, CombatChannelConstants.DASH_FORWARD, 0f, 0, stats, gearSvc, false);
            assertTrue(fwdDash.accepted(), "Forward dash accepted");
            assertEquals(2, gs.speedGear(), "Dash lowered speedGear by 1 (3 -> 2)");
            assertEquals(stamBefore - 12.0, gs.stamina(), 1e-6, "Dash consumed 12.0 stamina");
            double fwdSpeed = mvSvc.get(pid).horizontalSpeed();

            // Consecutive dash blocked during DASH_BURST / push-off cooldown
            ActionOutcome secondImmediate = mvSvc.tryStartDash(pid, CombatChannelConstants.DASH_LEFT, 0f, 0, stats, gearSvc, false);
            assertFalse(secondImmediate.accepted(), "Consecutive dash blocked while dashing");

            // 3. Dash -> Jump link preserves 100% dash horizontal momentum
            ActionOutcome dashJump = mvSvc.tryStartJump(pid, CombatChannelConstants.MOVE_MASK_FORWARD, 1, 0f, stats, gearSvc, false);
            assertTrue(dashJump.accepted(), "Dash -> Jump link accepted");
            assertEquals(Posture.DASH_TO_JUMP_LINK, dashJump.posture(), "Entered DASH_TO_JUMP_LINK posture");
            assertEquals(fwdSpeed, mvSvc.get(pid).horizontalSpeed(), 1e-6, "Dash->Jump preserved dash horizontal speed");

            // 4. Jump -> Dash link queues while airborne and triggers upon landing
            ActionOutcome jumpDash = mvSvc.tryStartDash(pid, CombatChannelConstants.DASH_BACK, 0f, 0, stats, gearSvc, false);
            assertTrue(jumpDash.accepted(), "Airborne Jump -> Dash queued");
            assertEquals(Posture.JUMP_TO_DASH_QUEUED, jumpDash.posture(), "Entered JUMP_TO_DASH_QUEUED posture");
            double backExpectedSpeed = -1.0;
            for (int t = 0; t < 20; t++) {
                mvSvc.tickMovement(pid, 0, 0f, gearSvc, stats, false);
                if (mvSvc.get(pid).posture() == Posture.DASH_BURST) {
                    backExpectedSpeed = mvSvc.get(pid).horizontalSpeed();
                    break;
                }
            }
            assertTrue(backExpectedSpeed > 0.0 && backExpectedSpeed < fwdSpeed,
                    "Jump->Dash fired on landing with back dash speed < forward dash speed");

            // 5. Decelerate dash to lowered speed gear & 0-stamina/stagger rejection
            for (int t = 0; t < 15; t++) {
                mvSvc.tickMovement(pid, CombatChannelConstants.MOVE_MASK_FORWARD, 0f, gearSvc, stats, false);
            }
            assertFalse(mvSvc.tryStartDash(pid, CombatChannelConstants.DASH_FORWARD, 0f, 0, stats, gearSvc, true).accepted(),
                    "Dash rejected when staggered");
            gs.setStamina(5.0);
            assertFalse(mvSvc.tryStartDash(pid, CombatChannelConstants.DASH_FORWARD, 0f, 0, stats, gearSvc, false).accepted(),
                    "Dash rejected with < 12 stamina");
        }
    }

    private static void testCurveVariationsAndWobble() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_atk_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);
            UUID swordsman = UUID.randomUUID();
            rt.classService().selectStarterClass(swordsman, "SWORDSMAN"); // STR=13, AGI=10, DEX=10, Ctrl=10.45

            // 1. Lv.1 SWORDSMAN standing wobble == 0.0 (Stage 2 safe) + curve window (ticks < curveWindowTicks applied, >= ignored)
            engine.processInputFrame(swordsman, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 5f, 0f, 0, 0, 0), 0L, 1L);
            ActiveAttackState atk = engine.getActiveAttack(swordsman);
            assertTrue(atk != null, "Standing slash started");
            assertEquals(JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ, atk.clipId(), "Standing clip");
            assertEquals(0.0f, atk.wobbleAmpDeg(), 1e-6f, "Lv.1 SWORDSMAN standing wobble MUST be 0.0");
            assertTrue(atk.wristOverride() == null, "Zero wobble leaves wristOverride null");

            // Curve delta at clipTick=1 (< curveWindowTicks=3) applies; at clipTick=5 (>= 3) ignored
            atk.setClipTick(1.0f);
            assertTrue(atk.applyCurveDelta(8.0f, 2.0f), "Curve within window accepted");
            assertEquals(13.0f, atk.curveYaw(), 1e-5f, "Curve yaw accumulated");
            atk.setClipTick(5.0f);
            assertFalse(atk.applyCurveDelta(20.0f, 10.0f), "Post-window curve delta ignored");
            assertEquals(13.0f, atk.curveYaw(), 1e-5f, "Post-window yaw unchanged");

            // 2. All 6 movement variations trigger distinct clips
            UUID mover = UUID.randomUUID();
            engine.statService().setTrialBaseStat(mover, CombatStatType.AGI, 22.0);
            engine.statService().setTrialBaseStat(mover, CombatStatType.DEX, 22.0);

            // Walking
            engine.onEpisodeReset();
            engine.processInputFrame(mover, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 10, 0L, 0L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SLASH_WALK, engine.getActiveAttack(mover).clipId(), "Walking slash clip");

            // Running
            engine.onEpisodeReset();
            engine.processInputFrame(mover, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 11, 0L, 0L, 1L,
                    CombatChannelConstants.MOVE_MASK_FORWARD | CombatChannelConstants.MOVE_MASK_SPRINT,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SLASH_RUN, engine.getActiveAttack(mover).clipId(), "Running slash clip");

            // Post-Roll
            engine.onEpisodeReset();
            engine.movementService().tryStartRoll(mover, CombatChannelConstants.MOVE_MASK_FORWARD, 0f, false);
            for (int t = 0; t < 6; t++) {
                engine.movementService().tickMovement(mover, 0, 0f, engine.gearService(), engine.statService().snapshot(mover), false);
            }
            engine.processInputFrame(mover, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 12, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 6L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SLASH_POST_ROLL, engine.getActiveAttack(mover).clipId(), "Post-Roll slash clip");

            // Post-Dash
            engine.onEpisodeReset();
            engine.processInputFrame(mover, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 13, 0L, 0L, 1L, 0, CombatChannelConstants.DASH_FORWARD,
                    0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 10L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SLASH_POST_DASH, engine.getActiveAttack(mover).clipId(), "Post-Dash slash clip");

            // Post-Jump
            engine.onEpisodeReset();
            engine.processInputFrame(mover, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 14, 0L, 0L, 1L, CombatChannelConstants.MOVE_MASK_JUMP,
                    0, 2, 0, 0, CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 20L, 1L);
            assertEquals(JointPoseEvaluator.CLIP_SLASH_POST_JUMP, engine.getActiveAttack(mover).clipId(), "Post-Jump slash clip");

            // 3. High STR / Low DEX wobble reflected in BOTH wristOverride (pose stream) AND BladeSweepEngine hitbox
            UUID brute = UUID.randomUUID();
            UUID dexFighter = UUID.randomUUID();
            engine.statService().setTrialBaseStat(brute, CombatStatType.STR, 32.0);
            engine.statService().setTrialBaseStat(brute, CombatStatType.DEX, 8.0);
            engine.statService().setTrialBaseStat(dexFighter, CombatStatType.STR, 10.0);
            engine.statService().setTrialBaseStat(dexFighter, CombatStatType.DEX, 20.0);

            engine.processInputFrame(brute, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
            ActiveAttackState bruteAtk = engine.getActiveAttack(brute);
            assertTrue(bruteAtk.wobbleAmpDeg() > 10.0f, "Brute excess STR over DEX creates significant wobble");
            assertTrue(bruteAtk.wristOverride() != null, "Brute wobble populates wristOverride for S2cPoseStream");

            // Verify wobble alters swept blade tip position vs non-wobbling baseline
            engine.processInputFrame(dexFighter, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 30L, 1L);
            bruteAtk.setClipTick(5.0f);
            bruteAtk.updateWobbleForTick();
            ActiveAttackState dexAtk = engine.getActiveAttack(dexFighter);
            dexAtk.setClipTick(5.0f);
            dexAtk.updateWobbleForTick();

            var brutePose = JointPoseEvaluator.evaluate(
                    com.isekai.combat.shared.joint.SkeletonType.PLAYER, bruteAtk.clipId(),
                    com.isekai.combat.shared.joint.MotionPhase.ACTIVE, 5.0f, 35L,
                    0, 0, 0, 0, 0, 0, 0, null, bruteAtk.wristOverride());
            var cleanPose = JointPoseEvaluator.evaluate(
                    com.isekai.combat.shared.joint.SkeletonType.PLAYER, dexAtk.clipId(),
                    com.isekai.combat.shared.joint.MotionPhase.ACTIVE, 5.0f, 35L,
                    0, 0, 0, 0, 0, 0, 0, null, dexAtk.wristOverride());
            assertTrue(brutePose.bladeTip().distanceTo(cleanPose.bladeTip()) > 0.10f,
                    "Wobble shifts swept blade tip significantly in server sweep evaluation");
        }
    }

    private static void testFastThrustNoDelay() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_thrust_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);
            UUID pid = UUID.randomUUID();

            // Basic slash starts on tick 0 with zero delay
            ActiveAttackState slash = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SLASH, 0f, 0f, 0, 0, 0), 0L, 1L);
            assertTrue(slash != null && !slash.isFastThrust() && !slash.bypassesWideDeflect(),
                    "Basic slash started immediately at tick 0");

            engine.onEpisodeReset();
            ActiveAttackState thrust = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 1L, 1L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_THRUST, 0f, 0f, 0, 0, 0), 1L, 1L);
            assertTrue(thrust != null && thrust.isFastThrust() && thrust.bypassesWideDeflect(),
                    "Fast thrust starts immediately with fastThrust=true & bypassesWideDeflect=true");
            assertEquals(JointPoseEvaluator.CLIP_FAST_THRUST, thrust.clipId(), "Uses CLIP_FAST_THRUST");
        }
    }

    private static void testChogosokSkillAndDerivative() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_skill_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);

            // 1. Control < 16 -> immediate straight base form + stationary lock
            UUID lowCtrl = UUID.randomUUID(); // baseline Control = 10.0 < 16.0
            ActiveAttackState s1 = engine.processInputFrame(lowCtrl, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_LEFT, 0, 0), 0L, 1L);
            assertTrue(s1 != null && s1.isStationary(), "Skill locks movement (stationary)");
            assertFalse(s1.awaitingGesture(), "Low Control skips gesture window");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, s1.actualClipId(),
                    "Low Control falls back to STRAIGHT even if gesture sent");

            // 2. Control >= 16 -> opens configurable 10/15/20t gesture window -> mouse gesture commits CURVED_L
            UUID highCtrl = UUID.randomUUID();
            engine.statService().setTrialBaseStat(highCtrl, CombatStatType.DEX, 20.0); // Control = 17.0 >= 16.0
            engine.skillRegistry().setGestureWindowTicks(highCtrl, 10);
            ActiveAttackState s2 = engine.processInputFrame(highCtrl, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 0L, 1L);
            assertTrue(s2 != null && s2.awaitingGesture(), "High Control opens gesture window");
            assertEquals(10, s2.gestureWindowRemaining(), "Configured 10-tick gesture window");

            // Mouse yaw delta (-12 deg <= -8) selects CURVED_L
            engine.processInputFrame(highCtrl, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 2L, 2L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_NONE, -12.0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 2L, 1L);
            assertFalse(s2.awaitingGesture(), "Gesture committed curved derivative");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L, s2.actualClipId(), "Curved L committed");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, s2.predictedBaseFormClipId(),
                    "Predicted base form stays STRAIGHT for Golem dodge AI (D5 boundary)");

            // Verify per-skill windows (parry/dodge/cancel/move)
            s2.setClipTick(5.0f);
            assertTrue(s2.canParry() && !s2.canDodge() && !s2.canMove(), "At 5t: parry open, dodge/move locked");
            s2.setClipTick(14.0f);
            assertTrue(s2.canDodge() && s2.canCancel() && s2.canMove(), "At 14t: dodge/cancel/move unlocked");

            // 3. Window expiry falls back cleanly to configured default (e.g. 20t -> STRAIGHT)
            engine.onEpisodeReset();
            engine.skillRegistry().setGestureWindowTicks(highCtrl, 20);
            engine.skillRegistry().setDefaultSkillForm(highCtrl, SkillForm.STRAIGHT);
            ActiveAttackState s3 = engine.processInputFrame(highCtrl, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 20L, 20L, 1L, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 20L, 1L);
            assertEquals(20, s3.gestureWindowRemaining(), "Configured 20-tick gesture window");
            for (int t = 1; t <= 20; t++) {
                engine.tickEntityState(highCtrl, 20L + t, 1L, 0f);
            }
            assertFalse(s3.awaitingGesture(), "Window expired after 20 ticks");
            assertEquals(JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT, s3.actualClipId(),
                    "Expired window fell back cleanly to STRAIGHT");
        }
    }

    private static void testStationarySkillDodgeAndMoveLock() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_skill_lock_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);
            UUID pid = UUID.randomUUID();
            engine.statService().setTrialBaseStat(pid, CombatStatType.DEX, 20.0); // Control = 17.0 >= 16.0
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 20.0);

            // Start CHOGOSOK_SLASH -> awaitingGesture = true (canDodge=false, canMove=false)
            ActiveAttackState skill = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 0L, 1L);
            assertTrue(skill != null && skill.awaitingGesture() && !skill.canDodge(), "Skill awaiting gesture has canDodge=false");

            double stamInit = engine.gearService().getOrCreate(pid, engine.statService().snapshot(pid)).stamina();

            // Attempt dash, roll, and jump while awaitingGesture == true -> all rejected
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 1L, 1L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    CombatChannelConstants.DASH_FORWARD, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 1L, 1L);
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 1L, 1L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_ROLL, 0f, 0f, 0, 0, 0), 1L, 1L);
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 4, 1L, 1L, 1L, CombatChannelConstants.MOVE_MASK_JUMP,
                    0, 2, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 1L, 1L);
            engine.tickEntityState(pid, 1L, 1L, 0f);
            CombatMovementState mv = engine.movementService().getOrCreate(pid);
            assertEquals(Posture.GROUNDED, mv.posture(), "Dash/Roll/Jump rejected during awaitingGesture");
            assertEquals(0.0, mv.horizontalSpeed(), 1e-6, "moveMask suppressed during stationary skill");
            assertEquals(stamInit, engine.gearService().get(pid).stamina(), 1e-6, "Dash stamina not spent when rejected");
            assertTrue(engine.getActiveAttack(pid) == skill, "Skill remains active");

            // Commit gesture -> clipTick < 11.0 (e.g. 5.0): dash/roll/jump still rejected
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 5, 2L, 2L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_NONE, -12.0f, 0f, CombatChannelConstants.GESTURE_NONE, 0, 0), 2L, 1L);
            assertFalse(skill.awaitingGesture(), "Gesture committed");
            skill.setClipTick(5.0f);
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 6, 3L, 3L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    CombatChannelConstants.DASH_FORWARD, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 3L, 1L);
            engine.tickEntityState(pid, 3L, 1L, 0f);
            assertEquals(Posture.GROUNDED, mv.posture(), "Dash rejected at clipTick=5.0 (< 11.0)");
            assertEquals(0.0, mv.horizontalSpeed(), 1e-6, "Movement locked at clipTick=5.0 (< 14.0)");

            // At clipTick=11.5 (>= 11.0 dodgeUnlockTick, < 14.0 moveUnlockTick): moveMask still 0, but dash allowed & cancels skill
            skill.setClipTick(11.5f);
            engine.tickEntityState(pid, 4L, 1L, 0f);
            assertEquals(0.0, mv.horizontalSpeed(), 1e-6, "moveMask still locked at clipTick=11.5 (< 14.0)");
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 7, 5L, 5L, 1L, 0,
                    CombatChannelConstants.DASH_FORWARD, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 5L, 1L);
            assertEquals(Posture.DASH_BURST, mv.posture(), "Dash allowed once clipTick >= 11.0");
            assertTrue(engine.getActiveAttack(pid) == null, "Dodge/dash cleanly canceled active skill");

            // At clipTick >= 14.0: moveMask movement resumes
            engine.onEpisodeReset();
            ActiveAttackState skill2 = engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 8, 10L, 10L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_DEFAULT, 0, 0), 10L, 1L);
            assertTrue(skill2 != null, "Second skill started");
            skill2.setClipTick(14.0f);
            engine.tickEntityState(pid, 11L, 1L, 0f);
            assertTrue(engine.movementService().get(pid).horizontalSpeed() > 0.1,
                    "Movement unlocked once clipTick >= 14.0");
        }
    }

    private static void testPendingPaperImpulseSurvivesTickAndConsumedOnce() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_impulse_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatEngineService engine = createEngine(rt);
            UUID pid = UUID.randomUUID();
            engine.statService().setTrialBaseStat(pid, CombatStatType.AGI, 22.0);

            // 1. Ground dash -> tickEntityState decrements dashBurstRemaining 4 -> 3 -> pending impulse still consumed once
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 0L, 0L, 1L, 0,
                    CombatChannelConstants.DASH_FORWARD, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 0L, 1L);
            engine.tickEntityState(pid, 1L, 1L, 0f);
            assertEquals(3, engine.movementService().get(pid).dashBurstRemaining(), "dashBurstRemaining decremented 4 -> 3");
            CombatMovementState.PaperImpulse dashImp = engine.movementService().consumePendingPaperImpulse(pid);
            assertTrue(dashImp != null, "Pending dash impulse survived tickEntityState");
            assertEquals(Posture.DASH_BURST, dashImp.posture(), "Impulse posture is DASH_BURST");
            assertTrue(Math.hypot(dashImp.vx(), dashImp.vz()) > 0.5, "Dash impulse carries horizontal burst");
            assertTrue(engine.movementService().consumePendingPaperImpulse(pid) == null, "Second consume returns null");

            // 2. Dash -> Jump link -> tickEntityState -> link impulse consumed once
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 2L, 2L, 1L, CombatChannelConstants.MOVE_MASK_JUMP,
                    0, 2, 0, 0, CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0), 2L, 1L);
            engine.tickEntityState(pid, 3L, 1L, 0f);
            CombatMovementState.PaperImpulse linkImp = engine.movementService().consumePendingPaperImpulse(pid);
            assertTrue(linkImp != null && linkImp.posture() == Posture.DASH_TO_JUMP_LINK && linkImp.vy() > 0.3,
                    "Dash->Jump link impulse survived tick with upward vy");
            assertTrue(engine.movementService().consumePendingPaperImpulse(pid) == null, "Link impulse consumed once");

            // 3. Roll -> tickEntityState -> roll impulse consumed once
            engine.onEpisodeReset();
            engine.processInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 10L, 10L, 1L, CombatChannelConstants.MOVE_MASK_FORWARD,
                    0, 0, 0, 0, CombatChannelConstants.ACTION_ROLL, 0f, 0f, 0, 0, 0), 10L, 1L);
            engine.tickEntityState(pid, 11L, 1L, 0f);
            CombatMovementState.PaperImpulse rollImp = engine.movementService().consumePendingPaperImpulse(pid);
            assertTrue(rollImp != null && rollImp.posture() == Posture.ROLLING && Math.hypot(rollImp.vx(), rollImp.vz()) > 0.3,
                    "Roll impulse survived tick");
            assertTrue(engine.movementService().consumePendingPaperImpulse(pid) == null, "Roll impulse consumed once");
        }
    }
}
