package com.isekai.combat.shared.joint;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;

/**
 * Immutable evaluated pose snapshot containing all 11 joints in world space.
 */
public final class JointPoseSample {

    private final SkeletonType skeletonType;
    private final String clipId;
    private final MotionPhase phase;
    private final float clipTick;
    private final long serverTick;
    private final double wx;
    private final double wy;
    private final double wz;
    private final float bodyYaw;
    private final float bodyPitch;
    private final JointTransform[] localTransforms;
    private final float[][] worldMatrices;
    private final Vec3f[] worldPositions;

    public JointPoseSample(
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
            JointTransform[] localTransforms,
            float[][] worldMatrices,
            Vec3f[] worldPositions
    ) {
        this.skeletonType = skeletonType;
        this.clipId = clipId;
        this.phase = phase;
        this.clipTick = clipTick;
        this.serverTick = serverTick;
        this.wx = wx;
        this.wy = wy;
        this.wz = wz;
        this.bodyYaw = bodyYaw;
        this.bodyPitch = bodyPitch;
        this.localTransforms = localTransforms;
        this.worldMatrices = worldMatrices;
        this.worldPositions = worldPositions;
    }

    public SkeletonType skeletonType() {
        return skeletonType;
    }

    public String clipId() {
        return clipId;
    }

    public MotionPhase phase() {
        return phase;
    }

    public float clipTick() {
        return clipTick;
    }

    public long serverTick() {
        return serverTick;
    }

    public double wx() {
        return wx;
    }

    public double wy() {
        return wy;
    }

    public double wz() {
        return wz;
    }

    public float bodyYaw() {
        return bodyYaw;
    }

    public float bodyPitch() {
        return bodyPitch;
    }

    public JointTransform localTransform(JointId id) {
        return localTransforms[id.index()];
    }

    public Vec3f worldPosition(JointId id) {
        return worldPositions[id.index()];
    }

    public float[] worldMatrixCopy(JointId id) {
        float[] src = worldMatrices[id.index()];
        float[] copy = new float[16];
        System.arraycopy(src, 0, copy, 0, 16);
        return copy;
    }

    public Vec3f bladeBase() {
        return worldPosition(JointId.WEAPON_BASE);
    }

    public Vec3f bladeTip() {
        return worldPosition(JointId.WEAPON_TIP);
    }
}
