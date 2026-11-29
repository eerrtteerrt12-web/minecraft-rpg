package com.isekai.combat.shared.joint;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;

/**
 * Deterministic 4x4 forward kinematics evaluator shared 1:1 between server and client.
 */
public final class JointPoseEvaluator {

    public static final String CLIP_IDLE_STANCE = "IDLE_STANCE";
    public static final String CLIP_BASIC_SLASH_HORIZ = "BASIC_SLASH_HORIZ";
    public static final String CLIP_PELVIS_TEST = "PELVIS_TEST";
    public static final String CLIP_WRIST_TEST = "WRIST_TEST";

    public static final String CLIP_SLASH_WALK = "SLASH_WALK";
    public static final String CLIP_SLASH_POST_ROLL = "SLASH_POST_ROLL";
    public static final String CLIP_SLASH_RUN = "SLASH_RUN";
    public static final String CLIP_SLASH_POST_DASH = "SLASH_POST_DASH";
    public static final String CLIP_SLASH_POST_JUMP = "SLASH_POST_JUMP";
    public static final String CLIP_FAST_THRUST = "FAST_THRUST";
    public static final String CLIP_SKILL_CHOGOSOK_STRAIGHT = "SKILL_CHOGOSOK_STRAIGHT";
    public static final String CLIP_SKILL_CHOGOSOK_CURVED_L = "SKILL_CHOGOSOK_CURVED_L";
    public static final String CLIP_SKILL_CHOGOSOK_CURVED_R = "SKILL_CHOGOSOK_CURVED_R";
    public static final String CLIP_DASH = "DASH";
    public static final String CLIP_JUMP = "JUMP";
    public static final String CLIP_LINK = "LINK";
    public static final String CLIP_ROLL = "ROLL";
    public static final String CLIP_DRAW = "DRAW";
    public static final String CLIP_SHEATHE = "SHEATHE";

    public static final String CLIP_GOLEM_FRONT_SMASH = "GOLEM_FRONT_SMASH";
    public static final String CLIP_GOLEM_BLADE_SLASH = "GOLEM_BLADE_SLASH";
    public static final String CLIP_GOLEM_HEAVY_CLEAVE = "GOLEM_HEAVY_CLEAVE";
    public static final String CLIP_GOLEM_WIDE_SHOCKWAVE = "GOLEM_WIDE_SHOCKWAVE";
    public static final String CLIP_GOLEM_DUAL_OVERLAP = "GOLEM_DUAL_OVERLAP";

    public static final float SLASH_PREP_END = 4.0f;
    public static final float SLASH_ACTIVE_END = 8.0f;
    public static final float SLASH_TOTAL_TICKS = 14.0f;

    private JointPoseEvaluator() {
    }

    public static float clipTotalTicks(String clipId) {
        if (clipId == null) {
            return SLASH_TOTAL_TICKS;
        }
        return switch (clipId) {
            case CLIP_IDLE_STANCE -> 100.0f;
            case CLIP_PELVIS_TEST, CLIP_WRIST_TEST -> 10.0f;
            case CLIP_BASIC_SLASH_HORIZ -> SLASH_TOTAL_TICKS;
            case CLIP_SLASH_WALK -> 14.5f;
            case CLIP_SLASH_POST_ROLL -> 11.0f;
            case CLIP_SLASH_RUN -> 13.5f;
            case CLIP_SLASH_POST_DASH -> 13.0f;
            case CLIP_SLASH_POST_JUMP -> 16.0f;
            case CLIP_FAST_THRUST -> 9.0f;
            case CLIP_SKILL_CHOGOSOK_STRAIGHT, CLIP_SKILL_CHOGOSOK_CURVED_L, CLIP_SKILL_CHOGOSOK_CURVED_R -> 18.0f;
            case CLIP_DASH, CLIP_LINK, CLIP_ROLL, CLIP_DRAW, CLIP_SHEATHE -> 8.0f;
            case CLIP_JUMP -> 12.0f;
            case CLIP_GOLEM_FRONT_SMASH -> 37.0f;
            case CLIP_GOLEM_BLADE_SLASH -> 32.0f;
            case CLIP_GOLEM_HEAVY_CLEAVE -> 45.0f;
            case CLIP_GOLEM_WIDE_SHOCKWAVE -> 47.0f;
            case CLIP_GOLEM_DUAL_OVERLAP -> 44.0f;
            default -> SLASH_TOTAL_TICKS;
        };
    }

    public static MotionPhase phaseForClip(String clipId, float clipTick) {
        if (clipId == null) {
            return MotionPhase.RECOVERY;
        }
        return switch (clipId) {
            case CLIP_BASIC_SLASH_HORIZ -> phaseByWindows(clipTick, SLASH_PREP_END, SLASH_ACTIVE_END);
            case CLIP_SLASH_WALK -> phaseByWindows(clipTick, 4.0f, 8.0f);
            case CLIP_SLASH_POST_ROLL -> phaseByWindows(clipTick, 3.0f, 6.0f);
            case CLIP_SLASH_RUN -> phaseByWindows(clipTick, 3.5f, 7.5f);
            case CLIP_SLASH_POST_DASH -> phaseByWindows(clipTick, 2.5f, 6.5f);
            case CLIP_SLASH_POST_JUMP -> phaseByWindows(clipTick, 4.0f, 8.0f);
            case CLIP_FAST_THRUST -> phaseByWindows(clipTick, 2.0f, 5.0f);
            case CLIP_SKILL_CHOGOSOK_STRAIGHT, CLIP_SKILL_CHOGOSOK_CURVED_L, CLIP_SKILL_CHOGOSOK_CURVED_R ->
                    phaseByWindows(clipTick, 4.0f, 8.0f);
            case CLIP_DASH, CLIP_LINK, CLIP_ROLL -> phaseByWindows(clipTick, 1.0f, 5.0f);
            case CLIP_JUMP -> phaseByWindows(clipTick, 1.0f, 8.0f);
            case CLIP_DRAW, CLIP_SHEATHE -> phaseByWindows(clipTick, 5.0f, 6.0f);
            case CLIP_GOLEM_FRONT_SMASH -> phaseByWindows(clipTick, 14.0f, 15.0f);
            case CLIP_GOLEM_BLADE_SLASH -> phaseByWindows(clipTick, 12.0f, 16.0f);
            case CLIP_GOLEM_HEAVY_CLEAVE -> phaseByWindows(clipTick, 18.0f, 21.0f);
            case CLIP_GOLEM_WIDE_SHOCKWAVE -> phaseByWindows(clipTick, 20.0f, 23.0f);
            case CLIP_GOLEM_DUAL_OVERLAP -> phaseByWindows(clipTick, 18.0f, 22.0f);
            default -> MotionPhase.RECOVERY;
        };
    }

    private static MotionPhase phaseByWindows(float clipTick, float prepEnd, float activeEnd) {
        if (clipTick < prepEnd) {
            return MotionPhase.PREP;
        }
        if (clipTick < activeEnd) {
            return MotionPhase.ACTIVE;
        }
        return MotionPhase.RECOVERY;
    }

    public static JointPoseSample evaluate(
            SkeletonType skeletonType,
            String clipId,
            MotionPhase phase,
            float clipTick,
            long serverTick,
            double wx,
            double wy,
            double wz,
            float bodyYaw,
            float bodyPitch,
            float curveYaw,
            float curvePitch
    ) {
        return evaluate(
                skeletonType,
                clipId,
                phase,
                clipTick,
                serverTick,
                wx,
                wy,
                wz,
                bodyYaw,
                bodyPitch,
                curveYaw,
                curvePitch,
                null,
                null
        );
    }

    public static JointPoseSample evaluate(
            SkeletonType skeletonType,
            String clipId,
            MotionPhase phase,
            float clipTick,
            long serverTick,
            double wx,
            double wy,
            double wz,
            float bodyYaw,
            float bodyPitch,
            float curveYaw,
            float curvePitch,
            float[] pelvisQuatOverride,
            float[] rightWristQuatOverride
    ) {
        String effectiveClip = clipId == null ? CLIP_IDLE_STANCE : clipId;
        MotionPhase effectivePhase = phase != null ? phase : phaseForClip(effectiveClip, clipTick);

        JointTransform[] locals = new JointTransform[JointId.COUNT];
        for (JointId j : JointId.values()) {
            Vec3f off = JointMotionSchema.canonicalOffset(skeletonType, j);
            locals[j.index()] = JointTransform.translation(off.x(), off.y(), off.z());
        }

        // Apply clip kinematics
        if (effectivePhase != MotionPhase.CANCELLED) {
            switch (effectiveClip) {
                case CLIP_BASIC_SLASH_HORIZ -> applyBasicSlashHoriz(locals, clipTick, curveYaw, curvePitch);
                case CLIP_IDLE_STANCE -> applyIdleStance(locals, clipTick);
                case CLIP_SLASH_WALK -> applySlashWalk(locals, clipTick, curveYaw, curvePitch);
                case CLIP_SLASH_POST_ROLL -> applySlashPostRoll(locals, clipTick, curveYaw, curvePitch);
                case CLIP_SLASH_RUN -> applySlashRun(locals, clipTick, curveYaw, curvePitch);
                case CLIP_SLASH_POST_DASH -> applySlashPostDash(locals, clipTick, curveYaw, curvePitch);
                case CLIP_SLASH_POST_JUMP -> applySlashPostJump(locals, clipTick, curveYaw, curvePitch);
                case CLIP_FAST_THRUST -> applyFastThrust(locals, clipTick, curveYaw, curvePitch);
                case CLIP_SKILL_CHOGOSOK_STRAIGHT -> applyChogosokSkill(locals, clipTick, curveYaw, curvePitch, 0);
                case CLIP_SKILL_CHOGOSOK_CURVED_L -> applyChogosokSkill(locals, clipTick, curveYaw, curvePitch, 1);
                case CLIP_SKILL_CHOGOSOK_CURVED_R -> applyChogosokSkill(locals, clipTick, curveYaw, curvePitch, -1);
                case CLIP_DASH -> applyDashClip(locals, clipTick);
                case CLIP_JUMP -> applyJumpClip(locals, clipTick);
                case CLIP_LINK -> applyLinkClip(locals, clipTick);
                case CLIP_ROLL -> applyRollClip(locals, clipTick);
                case CLIP_DRAW -> applyDrawClip(locals, clipTick, true);
                case CLIP_SHEATHE -> applyDrawClip(locals, clipTick, false);
                case CLIP_GOLEM_FRONT_SMASH -> applyGolemFrontSmash(locals, clipTick);
                case CLIP_GOLEM_BLADE_SLASH -> applyGolemBladeSlash(locals, clipTick);
                case CLIP_GOLEM_HEAVY_CLEAVE -> applyGolemHeavyCleave(locals, clipTick);
                case CLIP_GOLEM_WIDE_SHOCKWAVE -> applyGolemWideShockwave(locals, clipTick);
                case CLIP_GOLEM_DUAL_OVERLAP -> applyGolemDualOverlap(locals, clipTick);
                default -> {
                }
            }
        }

        // Apply isolated joint overrides if supplied (e.g. Stage 2 pelvis-only & wrist-only verification)
        if (pelvisQuatOverride != null && pelvisQuatOverride.length == 4 && isNonIdentityQuat(pelvisQuatOverride)) {
            JointTransform p = locals[JointId.PELVIS.index()];
            locals[JointId.PELVIS.index()] = p.multiplyRotation(
                    pelvisQuatOverride[0], pelvisQuatOverride[1], pelvisQuatOverride[2], pelvisQuatOverride[3]
            );
        }
        if (rightWristQuatOverride != null && rightWristQuatOverride.length == 4 && isNonIdentityQuat(rightWristQuatOverride)) {
            JointTransform rw = locals[JointId.RIGHT_WRIST.index()];
            locals[JointId.RIGHT_WRIST.index()] = rw.multiplyRotation(
                    rightWristQuatOverride[0], rightWristQuatOverride[1], rightWristQuatOverride[2], rightWristQuatOverride[3]
            );
        }

        // Root matrix: world translation + MC bodyYaw rotation around +Y
        // In MC: yaw=0 -> +Z, yaw=90 -> -X, yaw=-90 -> +X => theta = -yaw
        float[] rootMatrix = new float[16];
        JointTransform rootTf = JointTransform.fromAxisAngle(
                0.0f, 0.0f, 0.0f,
                0.0f, 1.0f, 0.0f,
                (float) Math.toRadians(-bodyYaw)
        );
        rootTf.toMatrix4x4(rootMatrix, 0);

        float[][] worldMatrices = new float[JointId.COUNT][16];
        Vec3f[] worldPositions = new Vec3f[JointId.COUNT];
        float[] localMat = new float[16];

        for (JointId j : JointId.values()) {
            int idx = j.index();
            locals[idx].toMatrix4x4(localMat, 0);
            float[] parentMat = j.parent() == null ? rootMatrix : worldMatrices[j.parent().index()];
            mulMat4(parentMat, localMat, worldMatrices[idx]);
            worldPositions[idx] = new Vec3f(
                    (float) wx + worldMatrices[idx][12],
                    (float) wy + worldMatrices[idx][13],
                    (float) wz + worldMatrices[idx][14]
            );
        }

        return new JointPoseSample(
                skeletonType,
                effectiveClip,
                effectivePhase,
                clipTick,
                serverTick,
                wx,
                wy,
                wz,
                bodyYaw,
                bodyPitch,
                locals,
                worldMatrices,
                worldPositions
        );
    }

    private static void applyIdleStance(JointTransform[] locals, float clipTick) {
        float breath = (float) Math.sin(clipTick * 0.12f) * 1.5f;
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], -28.0f + breath, -8.0f, 6.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], -10.0f, 0.0f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -12.0f - breath, 8.0f, -6.0f);
    }

    private static void applyBasicSlashHoriz(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clampedTick = Math.max(0.0f, Math.min(SLASH_TOTAL_TICKS, clipTick));
        float torsoYaw;
        float armYaw;
        float armPitch;
        float armRoll;
        float wristYaw;
        float wristPitch;

        if (clampedTick < SLASH_PREP_END) {
            // PREP: 0..4 ticks -> wind up to right (-65 deg)
            float u = smoothstep(clampedTick / SLASH_PREP_END);
            torsoYaw = lerp(0.0f, -18.0f, u);
            armYaw = lerp(-8.0f, -65.0f, u);
            armPitch = lerp(-28.0f, -72.0f, u);
            armRoll = lerp(6.0f, -20.0f, u);
            wristYaw = lerp(0.0f, -12.0f, u);
            wristPitch = lerp(18.0f, 72.0f, u);
        } else if (clampedTick < SLASH_ACTIVE_END) {
            // ACTIVE: 4..8 ticks -> sweep horizontally right-to-left (-65 -> +75 deg) at chest height
            float u = (clampedTick - SLASH_PREP_END) / (SLASH_ACTIVE_END - SLASH_PREP_END);
            torsoYaw = lerp(-18.0f, 22.0f, u);
            armYaw = lerp(-65.0f, 75.0f, u);
            armPitch = lerp(-72.0f, -82.0f, (float) Math.sin(u * Math.PI));
            armRoll = lerp(-20.0f, 20.0f, u);
            wristYaw = lerp(-12.0f, 18.0f, u);
            wristPitch = -armPitch;
        } else {
            // RECOVERY: 8..14 ticks -> return to idle stance
            float u = smoothstep((clampedTick - SLASH_ACTIVE_END) / (SLASH_TOTAL_TICKS - SLASH_ACTIVE_END));
            torsoYaw = lerp(22.0f, 0.0f, u);
            armYaw = lerp(75.0f, -8.0f, u);
            armPitch = lerp(-72.0f, -28.0f, u);
            armRoll = lerp(20.0f, 6.0f, u);
            wristYaw = lerp(18.0f, 0.0f, u);
            wristPitch = lerp(72.0f, 18.0f, u);
        }

        float clampedCurveYaw = Math.max(-45.0f, Math.min(45.0f, curveYaw));
        float clampedCurvePitch = Math.max(-35.0f, Math.min(35.0f, curvePitch));

        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 0.0f, torsoYaw, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(
                locals[JointId.RIGHT_ARM.index()],
                armPitch + clampedCurvePitch * 0.6f,
                armYaw + clampedCurveYaw * 0.7f,
                armRoll
        );
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(
                locals[JointId.RIGHT_WRIST.index()],
                wristPitch + clampedCurvePitch * 0.4f,
                wristYaw + clampedCurveYaw * 0.3f,
                0.0f
        );
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -18.0f, 12.0f, -10.0f);
    }

    private static void applySlashWalk(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        applyBasicSlashHoriz(locals, clipTick, curveYaw, curvePitch);
        float stride = (float) Math.sin(clipTick * 0.65f) * 18.0f;
        JointTransform lean = JointTransform.fromEulerDeg(0f, 0f, 0f, 8.0f, 0.0f, 0.0f);
        locals[JointId.TORSO.index()] = locals[JointId.TORSO.index()].multiplyRotation(lean.qx(), lean.qy(), lean.qz(), lean.qw());
        locals[JointId.LEFT_LEG.index()] = applyEulerOffset(locals[JointId.LEFT_LEG.index()], stride, 0.0f, 0.0f);
        locals[JointId.RIGHT_LEG.index()] = applyEulerOffset(locals[JointId.RIGHT_LEG.index()], -stride, 0.0f, 0.0f);
    }

    private static void applySlashPostRoll(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clamped = Math.max(0.0f, Math.min(11.0f, clipTick));
        float torsoPitch;
        float torsoYaw;
        float armYaw;
        float armPitch;
        float wristPitch;
        if (clamped < 3.0f) {
            float u = smoothstep(clamped / 3.0f);
            torsoPitch = lerp(22.0f, 14.0f, u);
            torsoYaw = lerp(-12.0f, -24.0f, u);
            armYaw = lerp(-15.0f, -52.0f, u);
            armPitch = lerp(-20.0f, -48.0f, u);
            wristPitch = lerp(12.0f, 52.0f, u);
        } else if (clamped < 6.0f) {
            float u = (clamped - 3.0f) / 3.0f;
            torsoPitch = lerp(14.0f, 4.0f, u);
            torsoYaw = lerp(-24.0f, 28.0f, u);
            armYaw = lerp(-52.0f, 64.0f, u);
            armPitch = lerp(-48.0f, -92.0f, u);
            wristPitch = lerp(52.0f, 76.0f, u);
        } else {
            float u = smoothstep((clamped - 6.0f) / 5.0f);
            torsoPitch = lerp(4.0f, 0.0f, u);
            torsoYaw = lerp(28.0f, 0.0f, u);
            armYaw = lerp(64.0f, -8.0f, u);
            armPitch = lerp(-92.0f, -28.0f, u);
            wristPitch = lerp(76.0f, 18.0f, u);
        }
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.25f, p.lz() + 0.10f, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], torsoPitch, torsoYaw, 0.0f);
        float cYaw = clampRange(curveYaw, -45.0f, 45.0f);
        float cPitch = clampRange(curvePitch, -35.0f, 35.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch + cPitch * 0.6f, armYaw + cYaw * 0.7f, -10.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.4f, cYaw * 0.3f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -22.0f, 18.0f, -14.0f);
    }

    private static void applySlashRun(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clamped = Math.max(0.0f, Math.min(13.5f, clipTick));
        float torsoYaw;
        float armYaw;
        float armPitch;
        float wristPitch;
        if (clamped < 3.5f) {
            float u = smoothstep(clamped / 3.5f);
            torsoYaw = lerp(-6.0f, -24.0f, u);
            armYaw = lerp(-10.0f, -72.0f, u);
            armPitch = lerp(-32.0f, -78.0f, u);
            wristPitch = lerp(18.0f, 76.0f, u);
        } else if (clamped < 7.5f) {
            float u = (clamped - 3.5f) / 4.0f;
            torsoYaw = lerp(-24.0f, 28.0f, u);
            armYaw = lerp(-72.0f, 82.0f, u);
            armPitch = lerp(-78.0f, -86.0f, (float) Math.sin(u * Math.PI));
            wristPitch = -armPitch;
        } else {
            float u = smoothstep((clamped - 7.5f) / 6.0f);
            torsoYaw = lerp(28.0f, 0.0f, u);
            armYaw = lerp(82.0f, -8.0f, u);
            armPitch = lerp(-78.0f, -28.0f, u);
            wristPitch = lerp(76.0f, 18.0f, u);
        }
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.06f, p.lz() + 0.18f, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 14.0f, torsoYaw, 0.0f);
        float cYaw = clampRange(curveYaw, -45.0f, 45.0f);
        float cPitch = clampRange(curvePitch, -35.0f, 35.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch + cPitch * 0.6f, armYaw + cYaw * 0.7f, 8.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.4f, cYaw * 0.3f, 0.0f);
        locals[JointId.LEFT_LEG.index()] = applyEulerOffset(locals[JointId.LEFT_LEG.index()], 30.0f, 0.0f, 0.0f);
        locals[JointId.RIGHT_LEG.index()] = applyEulerOffset(locals[JointId.RIGHT_LEG.index()], -30.0f, 0.0f, 0.0f);
    }

    private static void applySlashPostDash(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clamped = Math.max(0.0f, Math.min(13.0f, clipTick));
        float torsoYaw;
        float armYaw;
        float armPitch;
        float wristPitch;
        if (clamped < 2.5f) {
            float u = smoothstep(clamped / 2.5f);
            torsoYaw = lerp(-10.0f, -28.0f, u);
            armYaw = lerp(-12.0f, -58.0f, u);
            armPitch = lerp(-38.0f, -84.0f, u);
            wristPitch = lerp(24.0f, 82.0f, u);
        } else if (clamped < 6.5f) {
            float u = (clamped - 2.5f) / 4.0f;
            torsoYaw = lerp(-28.0f, 24.0f, u);
            armYaw = lerp(-58.0f, 70.0f, u);
            armPitch = lerp(-84.0f, -88.0f, (float) Math.sin(u * Math.PI));
            wristPitch = -armPitch;
        } else {
            float u = smoothstep((clamped - 6.5f) / 6.5f);
            torsoYaw = lerp(24.0f, 0.0f, u);
            armYaw = lerp(70.0f, -8.0f, u);
            armPitch = lerp(-84.0f, -28.0f, u);
            wristPitch = lerp(82.0f, 18.0f, u);
        }
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.14f, p.lz() + 0.25f, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 18.0f, torsoYaw, 0.0f);
        float cYaw = clampRange(curveYaw, -34.0f, 34.0f);
        float cPitch = clampRange(curvePitch, -26.0f, 26.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch + cPitch * 0.6f, armYaw + cYaw * 0.7f, 0.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.4f, cYaw * 0.3f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], 18.0f, 16.0f, -12.0f);
    }

    private static void applySlashPostJump(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clamped = Math.max(0.0f, Math.min(16.0f, clipTick));
        float torsoPitch;
        float armPitch;
        float wristPitch;
        if (clamped < 4.0f) {
            float u = smoothstep(clamped / 4.0f);
            torsoPitch = lerp(-8.0f, -18.0f, u);
            armPitch = lerp(-40.0f, -145.0f, u);
            wristPitch = lerp(20.0f, 55.0f, u);
        } else if (clamped < 8.0f) {
            float u = (clamped - 4.0f) / 4.0f;
            torsoPitch = lerp(-18.0f, 20.0f, u);
            armPitch = lerp(-145.0f, -20.0f, u);
            wristPitch = lerp(55.0f, 88.0f, u);
        } else {
            float u = smoothstep((clamped - 8.0f) / 8.0f);
            torsoPitch = lerp(20.0f, 0.0f, u);
            armPitch = lerp(-20.0f, -28.0f, u);
            wristPitch = lerp(88.0f, 18.0f, u);
        }
        float cYaw = clampRange(curveYaw, -45.0f, 45.0f);
        float cPitch = clampRange(curvePitch, -35.0f, 35.0f);
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], torsoPitch, 0.0f, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch + cPitch * 0.6f, cYaw * 0.7f, 0.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.4f, cYaw * 0.3f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -35.0f, 14.0f, -12.0f);
    }

    private static void applyFastThrust(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch) {
        float clamped = Math.max(0.0f, Math.min(9.0f, clipTick));
        float zOffset;
        float armPitch;
        float wristPitch;
        if (clamped < 2.0f) {
            float u = smoothstep(clamped / 2.0f);
            zOffset = lerp(0.0f, -0.14f, u);
            armPitch = lerp(-28.0f, -55.0f, u);
            wristPitch = lerp(18.0f, 70.0f, u);
        } else if (clamped < 5.0f) {
            float u = (clamped - 2.0f) / 3.0f;
            zOffset = lerp(-0.14f, 0.28f, u);
            armPitch = lerp(-55.0f, -90.0f, u);
            wristPitch = lerp(70.0f, 90.0f, u);
        } else {
            float u = smoothstep((clamped - 5.0f) / 4.0f);
            zOffset = lerp(0.28f, 0.0f, u);
            armPitch = lerp(-90.0f, -28.0f, u);
            wristPitch = lerp(90.0f, 18.0f, u);
        }
        float cYaw = clampRange(curveYaw, -12.0f, 12.0f);
        float cPitch = clampRange(curvePitch, -10.0f, 10.0f);
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly(), p.lz() + zOffset * 0.5f, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 6.0f, 0.0f, 0.0f);
        JointTransform ra = locals[JointId.RIGHT_ARM.index()];
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(
                new JointTransform(ra.lx(), ra.ly(), ra.lz() + zOffset * 0.5f, ra.qx(), ra.qy(), ra.qz(), ra.qw()),
                armPitch + cPitch * 0.5f, cYaw * 0.5f, 0.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.3f, cYaw * 0.3f, 0.0f);
    }

    private static void applyChogosokSkill(JointTransform[] locals, float clipTick, float curveYaw, float curvePitch, int lateralSign) {
        float clamped = Math.max(0.0f, Math.min(18.0f, clipTick));
        float torsoYaw;
        float armYaw;
        float armPitch;
        float wristYaw;
        float wristPitch;
        float lungeZ;
        if (lateralSign == 0) {
            // CHOGOSOK_STRAIGHT: centered straight-line windup and forward lunge (misses both +-1.45m lateral evades)
            if (clamped < 4.0f) {
                float u = smoothstep(clamped / 4.0f);
                torsoYaw = 0.0f;
                armYaw = lerp(-8.0f, 8.0f, u);
                armPitch = lerp(-28.0f, -88.0f, u);
                wristYaw = 0.0f;
                wristPitch = lerp(18.0f, 88.0f, u);
                lungeZ = lerp(0.0f, -0.10f, u);
            } else if (clamped < 8.0f) {
                float u = (clamped - 4.0f) / 4.0f;
                torsoYaw = 0.0f;
                armYaw = 8.0f;
                armPitch = lerp(-88.0f, -90.0f, (float) Math.sin(u * Math.PI));
                wristYaw = 0.0f;
                wristPitch = -armPitch;
                lungeZ = lerp(-0.10f, 1.55f, u);
            } else {
                float u = smoothstep((clamped - 8.0f) / 10.0f);
                torsoYaw = 0.0f;
                armYaw = lerp(8.0f, -8.0f, u);
                armPitch = lerp(-88.0f, -28.0f, u);
                wristYaw = 0.0f;
                wristPitch = lerp(88.0f, 18.0f, u);
                lungeZ = lerp(1.55f, 0.0f, u);
            }
        } else {
            // CURVED_L (lateralSign=+1 -> +X left of attacker) / CURVED_R (lateralSign=-1 -> -X right of attacker)
            // Compensate right-shoulder (-0.32m) offset and lunge to 2.05m so both sides sweep cleanly across +-1.45m over the full 1.0..2.75m corridor
            float prepTorsoEnd = lateralSign > 0 ? 14.0f : -10.0f;
            float actTorsoEnd = lateralSign > 0 ? 26.0f : -20.0f;
            float prepArmEnd = lateralSign > 0 ? 48.0f : -38.0f;
            float actArmEnd = lateralSign > 0 ? 32.0f : -26.0f;
            float prepWristEnd = lateralSign > 0 ? 12.0f : -10.0f;
            float actWristEnd = lateralSign > 0 ? 8.0f : -6.0f;
            if (clamped < 4.0f) {
                float u = smoothstep(clamped / 4.0f);
                torsoYaw = lerp(0.0f, prepTorsoEnd, u);
                armYaw = lerp(-8.0f, prepArmEnd, u);
                armPitch = lerp(-28.0f, -88.0f, u);
                wristYaw = lerp(0.0f, prepWristEnd, u);
                wristPitch = lerp(18.0f, 88.0f, u);
                lungeZ = lerp(0.0f, -0.10f, u);
            } else if (clamped < 8.0f) {
                float u = (clamped - 4.0f) / 4.0f;
                float lungeU = Math.min(1.0f, (clamped - 4.0f) / 2.5f);
                torsoYaw = lerp(prepTorsoEnd, actTorsoEnd, u);
                armYaw = lerp(prepArmEnd, actArmEnd, u);
                armPitch = lerp(-88.0f, -90.0f, (float) Math.sin(u * Math.PI));
                wristYaw = lerp(prepWristEnd, actWristEnd, u);
                wristPitch = -armPitch;
                lungeZ = lerp(-0.10f, 2.05f, lungeU);
            } else {
                float u = smoothstep((clamped - 8.0f) / 10.0f);
                torsoYaw = lerp(actTorsoEnd, 0.0f, u);
                armYaw = lerp(actArmEnd, -8.0f, u);
                armPitch = lerp(-88.0f, -28.0f, u);
                wristYaw = lerp(actWristEnd, 0.0f, u);
                wristPitch = lerp(88.0f, 18.0f, u);
                lungeZ = lerp(2.05f, 0.0f, u);
            }
        }
        float cYaw = clampRange(curveYaw, -45.0f, 45.0f);
        float cPitch = clampRange(curvePitch, -35.0f, 35.0f);
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.12f, p.lz() + lungeZ, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 10.0f, torsoYaw, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch + cPitch * 0.5f, armYaw + cYaw * 0.6f, 0.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch + cPitch * 0.3f, wristYaw + cYaw * 0.3f, 0.0f);
    }

    private static void applyDashClip(JointTransform[] locals, float clipTick) {
        float u = smoothstep(Math.min(1.0f, Math.max(0.0f, clipTick / 4.0f)));
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.10f * u, p.lz() + 0.15f * u, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 18.0f * u, 0.0f, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], -18.0f, -15.0f, 10.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], 22.0f * u, 12.0f, -12.0f);
    }

    private static void applyJumpClip(JointTransform[] locals, float clipTick) {
        float u = (float) Math.sin(Math.min(1.0f, Math.max(0.0f, clipTick / 12.0f)) * Math.PI);
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], -8.0f * u, 0.0f, 0.0f);
        locals[JointId.LEFT_LEG.index()] = applyEulerOffset(locals[JointId.LEFT_LEG.index()], -24.0f * u, 0.0f, 0.0f);
        locals[JointId.RIGHT_LEG.index()] = applyEulerOffset(locals[JointId.RIGHT_LEG.index()], 16.0f * u, 0.0f, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], -36.0f, -10.0f, 8.0f);
    }

    private static void applyLinkClip(JointTransform[] locals, float clipTick) {
        float u = (float) Math.sin(Math.min(1.0f, Math.max(0.0f, clipTick / 8.0f)) * Math.PI);
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.08f * u, p.lz() + 0.12f * u, p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 12.0f * u, 0.0f, 0.0f);
        locals[JointId.LEFT_LEG.index()] = applyEulerOffset(locals[JointId.LEFT_LEG.index()], -28.0f * u, 0.0f, 0.0f);
        locals[JointId.RIGHT_LEG.index()] = applyEulerOffset(locals[JointId.RIGHT_LEG.index()], 22.0f * u, 0.0f, 0.0f);
    }

    private static void applyRollClip(JointTransform[] locals, float clipTick) {
        float u = Math.min(1.0f, Math.max(0.0f, clipTick / 8.0f));
        JointTransform p = locals[JointId.PELVIS.index()];
        locals[JointId.PELVIS.index()] = new JointTransform(p.lx(), p.ly() - 0.35f * (float) Math.sin(u * Math.PI), p.lz(), p.qx(), p.qy(), p.qz(), p.qw());
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 45.0f * (float) Math.sin(u * Math.PI), 0.0f, 0.0f);
    }

    private static void applyDrawClip(JointTransform[] locals, float clipTick, boolean drawing) {
        float u = smoothstep(Math.min(1.0f, Math.max(0.0f, clipTick / 8.0f)));
        float armPitch = drawing ? lerp(-5.0f, -28.0f, u) : lerp(-28.0f, -5.0f, u);
        float armYaw = drawing ? lerp(28.0f, -8.0f, u) : lerp(-8.0f, 28.0f, u);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, armYaw, 6.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], lerp(0.0f, -10.0f, drawing ? u : 1.0f - u), 0.0f, 0.0f);
    }

    private static void applyGolemFrontSmash(JointTransform[] locals, float clipTick) {
        float clamped = Math.max(0.0f, Math.min(37.0f, clipTick));
        float torsoPitch;
        float armPitch;
        if (clamped < 14.0f) {
            float u = smoothstep(clamped / 14.0f);
            torsoPitch = lerp(0.0f, -16.0f, u);
            armPitch = lerp(-15.0f, -148.0f, u);
        } else if (clamped < 15.0f) {
            float u = (clamped - 14.0f);
            torsoPitch = lerp(-16.0f, 22.0f, u);
            armPitch = lerp(-148.0f, -32.0f, u);
        } else {
            float u = smoothstep((clamped - 15.0f) / 22.0f);
            torsoPitch = lerp(22.0f, 0.0f, u);
            armPitch = lerp(-32.0f, -15.0f, u);
        }
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], torsoPitch, 0.0f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], armPitch, 8.0f, -8.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, -8.0f, 8.0f);
    }

    private static void applyGolemBladeSlash(JointTransform[] locals, float clipTick) {
        float clamped = Math.max(0.0f, Math.min(32.0f, clipTick));
        float torsoYaw;
        float armYaw;
        float armPitch;
        float wristYaw;
        float wristPitch;
        if (clamped < 12.0f) {
            float u = smoothstep(clamped / 12.0f);
            torsoYaw = lerp(0.0f, -24.0f, u);
            armYaw = lerp(-8.0f, -72.0f, u);
            armPitch = lerp(-18.0f, -44.0f, u);
            wristYaw = lerp(0.0f, -14.0f, u);
            wristPitch = lerp(10.0f, 44.0f, u);
        } else if (clamped < 16.0f) {
            float u = (clamped - 12.0f) / 4.0f;
            torsoYaw = lerp(-24.0f, 26.0f, u);
            armYaw = lerp(-72.0f, 78.0f, u);
            armPitch = -42.0f;
            wristYaw = lerp(-14.0f, 18.0f, u);
            wristPitch = 42.0f;
        } else {
            float u = smoothstep((clamped - 16.0f) / 16.0f);
            torsoYaw = lerp(26.0f, 0.0f, u);
            armYaw = lerp(78.0f, -8.0f, u);
            armPitch = lerp(-42.0f, -18.0f, u);
            wristYaw = lerp(18.0f, 0.0f, u);
            wristPitch = lerp(42.0f, 10.0f, u);
        }
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 6.0f, torsoYaw, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, armYaw, 8.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch, wristYaw, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -22.0f, 16.0f, -12.0f);
    }

    private static void applyGolemHeavyCleave(JointTransform[] locals, float clipTick) {
        float clamped = Math.max(0.0f, Math.min(45.0f, clipTick));
        float torsoPitch;
        float torsoYaw;
        float armPitch;
        float armYaw;
        float wristPitch;
        if (clamped < 18.0f) {
            float u = smoothstep(clamped / 18.0f);
            torsoPitch = lerp(0.0f, -14.0f, u);
            torsoYaw = lerp(0.0f, -14.0f, u);
            armPitch = lerp(-22.0f, -95.0f, u);
            armYaw = lerp(-8.0f, -14.0f, u);
            wristPitch = lerp(12.0f, 102.0f, u);
        } else if (clamped < 21.0f) {
            float u = (clamped - 18.0f) / 3.0f;
            torsoPitch = lerp(-14.0f, 16.0f, u);
            torsoYaw = lerp(-14.0f, 24.0f, u);
            armPitch = lerp(-95.0f, -22.0f, u);
            armYaw = lerp(-14.0f, 36.0f, u);
            wristPitch = lerp(102.0f, 24.0f, u);
        } else {
            float u = smoothstep((clamped - 21.0f) / 24.0f);
            torsoPitch = lerp(16.0f, 0.0f, u);
            torsoYaw = lerp(24.0f, 0.0f, u);
            armPitch = -22.0f;
            armYaw = lerp(36.0f, -8.0f, u);
            wristPitch = lerp(24.0f, 12.0f, u);
        }
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], torsoPitch, torsoYaw, 0.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, armYaw, 10.0f);
        locals[JointId.RIGHT_WRIST.index()] = applyEulerOffset(locals[JointId.RIGHT_WRIST.index()], wristPitch, 0.0f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], -30.0f, 20.0f, -14.0f);
    }

    private static void applyGolemWideShockwave(JointTransform[] locals, float clipTick) {
        float clamped = Math.max(0.0f, Math.min(47.0f, clipTick));
        float torsoPitch;
        float armPitch;
        float armRoll;
        if (clamped < 20.0f) {
            float u = smoothstep(clamped / 20.0f);
            torsoPitch = lerp(0.0f, -20.0f, u);
            armPitch = lerp(-18.0f, -152.0f, u);
            armRoll = lerp(8.0f, 28.0f, u);
        } else if (clamped < 23.0f) {
            float u = (clamped - 20.0f) / 3.0f;
            torsoPitch = lerp(-20.0f, 28.0f, u);
            armPitch = lerp(-152.0f, -12.0f, u);
            armRoll = lerp(28.0f, 10.0f, u);
        } else {
            float u = smoothstep((clamped - 23.0f) / 24.0f);
            torsoPitch = lerp(28.0f, 0.0f, u);
            armPitch = lerp(-12.0f, -18.0f, u);
            armRoll = lerp(10.0f, 8.0f, u);
        }
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], torsoPitch, 0.0f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], armPitch, 14.0f, -armRoll);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, -14.0f, armRoll);
    }

    private static void applyGolemDualOverlap(JointTransform[] locals, float clipTick) {
        float clamped = Math.max(0.0f, Math.min(44.0f, clipTick));
        float armPitch;
        float lYaw;
        float rYaw;
        if (clamped < 18.0f) {
            float u = smoothstep(clamped / 18.0f);
            armPitch = lerp(-20.0f, -68.0f, u);
            lYaw = lerp(12.0f, 68.0f, u);
            rYaw = lerp(-12.0f, -68.0f, u);
        } else if (clamped < 22.0f) {
            float u = (clamped - 18.0f) / 4.0f;
            armPitch = -68.0f;
            lYaw = lerp(68.0f, -35.0f, u);
            rYaw = lerp(-68.0f, 35.0f, u);
        } else {
            float u = smoothstep((clamped - 22.0f) / 22.0f);
            armPitch = lerp(-68.0f, -20.0f, u);
            lYaw = lerp(-35.0f, 12.0f, u);
            rYaw = lerp(35.0f, -12.0f, u);
        }
        locals[JointId.TORSO.index()] = applyEulerOffset(locals[JointId.TORSO.index()], 10.0f, 0.0f, 0.0f);
        locals[JointId.LEFT_ARM.index()] = applyEulerOffset(locals[JointId.LEFT_ARM.index()], armPitch, lYaw, -18.0f);
        locals[JointId.RIGHT_ARM.index()] = applyEulerOffset(locals[JointId.RIGHT_ARM.index()], armPitch, rYaw, 18.0f);
    }

    private static float clampRange(float v, float min, float max) {
        return Float.isFinite(v) ? Math.max(min, Math.min(max, v)) : 0.0f;
    }

    private static JointTransform applyEulerOffset(JointTransform base, float rxDeg, float ryDeg, float rzDeg) {
        JointTransform rot = JointTransform.fromEulerDeg(base.lx(), base.ly(), base.lz(), rxDeg, ryDeg, rzDeg);
        return new JointTransform(base.lx(), base.ly(), base.lz(), rot.qx(), rot.qy(), rot.qz(), rot.qw());
    }

    private static boolean isNonIdentityQuat(float[] q) {
        if (!Float.isFinite(q[0]) || !Float.isFinite(q[1]) || !Float.isFinite(q[2]) || !Float.isFinite(q[3])) {
            return false;
        }
        float normSq = q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3];
        if (normSq < 1e-10f) {
            return false;
        }
        return Math.abs(q[0]) > 1e-5f || Math.abs(q[1]) > 1e-5f || Math.abs(q[2]) > 1e-5f || Math.abs(q[3] - 1.0f) > 1e-5f;
    }

    private static float lerp(float a, float b, float t) {
        return a + (b - a) * t;
    }

    private static float smoothstep(float t) {
        float c = Math.max(0.0f, Math.min(1.0f, t));
        return c * c * (3.0f - 2.0f * c);
    }

    private static void mulMat4(float[] a, float[] b, float[] out) {
        for (int col = 0; col < 4; col++) {
            int c4 = col * 4;
            float b0 = b[c4];
            float b1 = b[c4 + 1];
            float b2 = b[c4 + 2];
            float b3 = b[c4 + 3];
            out[c4 + 0] = a[0] * b0 + a[4] * b1 + a[8] * b2 + a[12] * b3;
            out[c4 + 1] = a[1] * b0 + a[5] * b1 + a[9] * b2 + a[13] * b3;
            out[c4 + 2] = a[2] * b0 + a[6] * b1 + a[10] * b2 + a[14] * b3;
            out[c4 + 3] = a[3] * b0 + a[7] * b1 + a[11] * b2 + a[15] * b3;
        }
    }
}
