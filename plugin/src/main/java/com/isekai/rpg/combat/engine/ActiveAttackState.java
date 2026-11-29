package com.isekai.rpg.combat.engine;

import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointTransform;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.rpg.combat.movement.CombatMovementState.AttackPosture;
import com.isekai.rpg.combat.skill.SkillDefinition;
import com.isekai.rpg.combat.skill.SkillDefinition.SkillForm;

import java.util.UUID;

/**
 * Immutable-gear snapshot active attack state (B4, B5, B6) driving JointPoseEvaluator & BladeSweepEngine.
 */
public final class ActiveAttackState {

    public enum AttackKind {
        SLASH,
        THRUST,
        SKILL,
        DEFLECT_BACK,
        TEST_PELVIS,
        TEST_WRIST
    }

    private final long attackId;
    private final long episodeGenId;
    private final AttackKind kind;
    private final AttackPosture posture;
    private String clipId;
    private final String predictedBaseFormClipId;
    private final long startServerTick;
    private float clipTick;

    private final float speedScale;
    private final float powerMultiplier;
    private final int snapshotSpeedGear;
    private final int snapshotPowerGear;
    private final double baseDamage;

    private final int curveWindowTicks;
    private final float maxCurveYaw;
    private final float maxCurvePitch;
    private float curveYaw;
    private float curvePitch;

    private final float wobbleAmpDeg;
    private float wobbleYaw;
    private float wobblePitch;

    private final boolean fastThrust;
    private final boolean bypassesWideDeflect;
    private final boolean backInput;
    private final boolean stationary;

    private final SkillDefinition skillDef;
    private boolean awaitingGesture;
    private int gestureWindowRemaining;
    private SkillForm resolvedSkillForm;

    private final float[] pelvisOverride;
    private float[] wristOverride;
    private final boolean fixedTestWristOverride;

    private Vec3f prevBase;
    private Vec3f prevTip;
    private long confirmedAtTick = -1L;
    private Vec3f lastContactPoint;
    private UUID lastTargetUuid;

    public ActiveAttackState(
            long attackId,
            long episodeGenId,
            AttackKind kind,
            AttackPosture posture,
            String clipId,
            String predictedBaseFormClipId,
            long startServerTick,
            float speedScale,
            float powerMultiplier,
            int snapshotSpeedGear,
            int snapshotPowerGear,
            double baseDamage,
            int curveWindowTicks,
            float maxCurveYaw,
            float maxCurvePitch,
            float initialCurveYaw,
            float initialCurvePitch,
            float wobbleAmpDeg,
            boolean fastThrust,
            boolean bypassesWideDeflect,
            boolean backInput,
            boolean stationary,
            SkillDefinition skillDef,
            boolean awaitingGesture,
            int gestureWindowRemaining,
            SkillForm resolvedSkillForm,
            float[] pelvisOverride,
            float[] wristOverride
    ) {
        this.attackId = attackId;
        this.episodeGenId = episodeGenId;
        this.kind = kind;
        this.posture = posture;
        this.clipId = clipId;
        this.predictedBaseFormClipId = predictedBaseFormClipId != null ? predictedBaseFormClipId : clipId;
        this.startServerTick = startServerTick;
        this.clipTick = 0.0f;
        this.speedScale = (Float.isFinite(speedScale) && speedScale > 0f) ? speedScale : 1.0f;
        this.powerMultiplier = (Float.isFinite(powerMultiplier) && powerMultiplier > 0f) ? powerMultiplier : 1.0f;
        this.snapshotSpeedGear = snapshotSpeedGear;
        this.snapshotPowerGear = snapshotPowerGear;
        this.baseDamage = baseDamage;
        this.curveWindowTicks = Math.max(0, curveWindowTicks);
        this.maxCurveYaw = Math.max(0f, maxCurveYaw);
        this.maxCurvePitch = Math.max(0f, maxCurvePitch);
        this.curveYaw = clamp(initialCurveYaw, -this.maxCurveYaw, this.maxCurveYaw);
        this.curvePitch = clamp(initialCurvePitch, -this.maxCurvePitch, this.maxCurvePitch);
        this.wobbleAmpDeg = Math.max(0f, wobbleAmpDeg);
        this.fastThrust = fastThrust;
        this.bypassesWideDeflect = bypassesWideDeflect;
        this.backInput = backInput;
        this.stationary = stationary;
        this.skillDef = skillDef;
        this.awaitingGesture = awaitingGesture;
        this.gestureWindowRemaining = Math.max(0, gestureWindowRemaining);
        this.resolvedSkillForm = resolvedSkillForm;
        this.pelvisOverride = pelvisOverride;
        this.wristOverride = wristOverride;
        this.fixedTestWristOverride = (kind == AttackKind.TEST_WRIST && wristOverride != null);
        updateWobbleForTick();
    }

    public boolean applyCurveDelta(float dYaw, float dPitch) {
        if (curveWindowTicks <= 0 || clipTick >= curveWindowTicks) {
            return false;
        }
        float sy = Float.isFinite(dYaw) ? dYaw : 0f;
        float sp = Float.isFinite(dPitch) ? dPitch : 0f;
        this.curveYaw = clamp(this.curveYaw + sy, -maxCurveYaw, maxCurveYaw);
        this.curvePitch = clamp(this.curvePitch + sp, -maxCurvePitch, maxCurvePitch);
        return true;
    }

    public void updateWobbleForTick() {
        if (fixedTestWristOverride) {
            return;
        }
        if (wobbleAmpDeg <= 1e-5f) {
            this.wobbleYaw = 0.0f;
            this.wobblePitch = 0.0f;
            this.wristOverride = null;
            return;
        }
        double phaseA = attackId * 1.7 + clipTick * 0.9 + 0.4;
        double phaseB = attackId * 2.3 + clipTick * 1.1 + 0.2;
        this.wobbleYaw = (float) (wobbleAmpDeg * Math.sin(phaseA));
        this.wobblePitch = (float) (wobbleAmpDeg * 0.65 * Math.cos(phaseB));
        JointTransform jt = JointTransform.fromEulerDeg(0f, 0f, 0f, wobblePitch, wobbleYaw, 0f);
        this.wristOverride = new float[]{jt.qx(), jt.qy(), jt.qz(), jt.qw()};
    }

    public void commitSkillForm(SkillForm form, String newClipId) {
        this.resolvedSkillForm = form;
        this.clipId = newClipId;
        this.awaitingGesture = false;
        this.gestureWindowRemaining = 0;
        this.clipTick = Math.max(this.clipTick, 1.0f);
    }

    public boolean tickGestureCountdown() {
        if (!awaitingGesture) {
            return false;
        }
        gestureWindowRemaining--;
        return gestureWindowRemaining <= 0;
    }

    public long attackId() { return attackId; }
    public long episodeGenId() { return episodeGenId; }
    public AttackKind kind() { return kind; }
    public AttackPosture posture() { return posture; }
    public String clipId() { return clipId; }
    public String actualClipId() { return clipId; }
    public String predictedBaseFormClipId() { return predictedBaseFormClipId; }
    public long startServerTick() { return startServerTick; }
    public float clipTick() { return clipTick; }
    public void setClipTick(float clipTick) { this.clipTick = clipTick; }
    public float speedScale() { return speedScale; }
    public float powerMultiplier() { return powerMultiplier; }
    public int snapshotSpeedGear() { return snapshotSpeedGear; }
    public int snapshotPowerGear() { return snapshotPowerGear; }
    public double baseDamage() { return baseDamage; }
    public int curveWindowTicks() { return curveWindowTicks; }
    public float curveYaw() { return curveYaw; }
    public float curvePitch() { return curvePitch; }
    public float wobbleAmpDeg() { return wobbleAmpDeg; }
    public float wobbleYaw() { return wobbleYaw; }
    public float wobblePitch() { return wobblePitch; }
    public boolean isFastThrust() { return fastThrust; }
    public boolean bypassesWideDeflect() { return bypassesWideDeflect; }
    public boolean isBackInput() { return backInput; }
    public boolean isStationary() { return stationary && (skillDef == null || !skillDef.canMoveAt(clipTick)); }
    public SkillDefinition skillDef() { return skillDef; }
    public boolean awaitingGesture() { return awaitingGesture; }
    public int gestureWindowRemaining() { return gestureWindowRemaining; }
    public SkillForm resolvedSkillForm() { return resolvedSkillForm; }
    public float[] pelvisOverride() { return pelvisOverride; }
    public float[] wristOverride() { return wristOverride; }
    public Vec3f prevBase() { return prevBase; }
    public Vec3f prevTip() { return prevTip; }
    public void setPrevBlade(Vec3f base, Vec3f tip) { this.prevBase = base; this.prevTip = tip; }
    public long confirmedAtTick() { return confirmedAtTick; }
    public Vec3f lastContactPoint() { return lastContactPoint; }
    public UUID lastTargetUuid() { return lastTargetUuid; }
    public void recordConfirmation(long tick, Vec3f pt, UUID target) {
        this.confirmedAtTick = tick;
        this.lastContactPoint = pt;
        this.lastTargetUuid = target;
    }

    public boolean canMove() {
        return skillDef == null || (!awaitingGesture && skillDef.canMoveAt(clipTick));
    }

    public boolean canDodge() {
        return skillDef == null || (!awaitingGesture && skillDef.canDodgeAt(clipTick));
    }

    public boolean canParry() {
        return skillDef != null && !awaitingGesture && skillDef.canParryAt(clipTick);
    }

    public boolean canCancel() {
        return skillDef == null || (!awaitingGesture && skillDef.canCancelAt(clipTick));
    }

    public boolean isFinished() {
        if (awaitingGesture) {
            return false;
        }
        if (JointPoseEvaluator.CLIP_PELVIS_TEST.equals(clipId) || JointPoseEvaluator.CLIP_WRIST_TEST.equals(clipId)) {
            return clipTick >= 10.0f;
        }
        return clipTick > JointPoseEvaluator.clipTotalTicks(clipId);
    }

    private static float clamp(float v, float min, float max) {
        return Float.isFinite(v) ? Math.max(min, Math.min(max, v)) : 0f;
    }
}
