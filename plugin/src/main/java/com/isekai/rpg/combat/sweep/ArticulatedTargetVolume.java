package com.isekai.rpg.combat.sweep;

import com.isekai.combat.shared.joint.JointId;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.HitLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Articulated target collision volume constructed from 11-joint JointPoseSample or fallback AABB,
 * exposing HEAD/TORSO/LIMBS body sub-volumes, vital sub-boxes, and optional active opponent weapon sweep (A2).
 */
public final class ArticulatedTargetVolume {

    public record Box3f(
            float minX, float minY, float minZ,
            float maxX, float maxY, float maxZ
    ) {
        public boolean isFinite() {
            return Float.isFinite(minX) && Float.isFinite(minY) && Float.isFinite(minZ)
                    && Float.isFinite(maxX) && Float.isFinite(maxY) && Float.isFinite(maxZ);
        }

        public float height() {
            return Math.max(0.01f, maxY - minY);
        }
    }

    public record BodySubVolume(
            HitLocation location,
            boolean vitalZone,
            Box3f bounds
    ) {
    }

    private final UUID targetId;
    private final SkeletonType skeletonType;
    private final ArmorGrade armorGrade;
    private final boolean hasDefensePool;
    private final Box3f broadphaseAabb;
    private final List<BodySubVolume> bodyParts;

    private final boolean hasActiveWeapon;
    private final long oppAttackId;
    private final Vec3f oppPrevBase;
    private final Vec3f oppPrevTip;
    private final Vec3f oppCurrBase;
    private final Vec3f oppCurrTip;
    private final int oppPowerGear;
    private final boolean oppBackInput;

    public ArticulatedTargetVolume(
            UUID targetId,
            SkeletonType skeletonType,
            ArmorGrade armorGrade,
            boolean hasDefensePool,
            Box3f broadphaseAabb,
            List<BodySubVolume> bodyParts,
            boolean hasActiveWeapon,
            long oppAttackId,
            Vec3f oppPrevBase,
            Vec3f oppPrevTip,
            Vec3f oppCurrBase,
            Vec3f oppCurrTip,
            int oppPowerGear,
            boolean oppBackInput
    ) {
        this.targetId = Objects.requireNonNull(targetId, "targetId must not be null");
        this.skeletonType = skeletonType != null ? skeletonType : SkeletonType.PLAYER;
        this.armorGrade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        this.hasDefensePool = hasDefensePool;
        this.broadphaseAabb = broadphaseAabb;
        this.bodyParts = bodyParts != null ? List.copyOf(bodyParts) : List.of();
        this.hasActiveWeapon = hasActiveWeapon;
        this.oppAttackId = oppAttackId;
        this.oppPrevBase = oppPrevBase;
        this.oppPrevTip = oppPrevTip;
        this.oppCurrBase = oppCurrBase;
        this.oppCurrTip = oppCurrTip;
        this.oppPowerGear = oppPowerGear;
        this.oppBackInput = oppBackInput;
    }

    public static ArticulatedTargetVolume fromFallbackAabb(
            UUID targetId,
            double x,
            double y,
            double z,
            float halfWidth,
            float height
    ) {
        return fromFallbackAabb(targetId, SkeletonType.HUMANOID_OPPONENT, ArmorGrade.NONE_SHIRT, true, x, y, z, halfWidth, height);
    }

    public static ArticulatedTargetVolume fromFallbackAabb(
            UUID targetId,
            SkeletonType skeletonType,
            ArmorGrade armorGrade,
            boolean hasDefensePool,
            double x,
            double y,
            double z,
            float halfWidth,
            float height
    ) {
        float minX = (float) (x - halfWidth);
        float maxX = (float) (x + halfWidth);
        float minY = (float) y;
        float maxY = (float) (y + height);
        float minZ = (float) (z - halfWidth);
        float maxZ = (float) (z + halfWidth);
        Box3f broad = new Box3f(minX, minY, minZ, maxX, maxY, maxZ);

        float limbsTop = minY + height * 0.42f;
        float torsoTop = minY + height * 0.78f;
        float vitalHalf = Math.max(0.10f, halfWidth * 0.48f);

        List<BodySubVolume> parts = new ArrayList<>(5);
        // Vital sub-boxes placed first so vital overlaps are detected reliably
        parts.add(new BodySubVolume(HitLocation.HEAD, true, new Box3f(
                (float) x - vitalHalf, torsoTop + (maxY - torsoTop) * 0.15f, (float) z - vitalHalf,
                (float) x + vitalHalf, maxY - 0.02f, (float) z + vitalHalf)));
        parts.add(new BodySubVolume(HitLocation.TORSO, true, new Box3f(
                (float) x - vitalHalf, limbsTop + (torsoTop - limbsTop) * 0.35f, (float) z - vitalHalf,
                (float) x + vitalHalf, torsoTop - 0.03f, (float) z + vitalHalf)));
        parts.add(new BodySubVolume(HitLocation.HEAD, false, new Box3f(minX, torsoTop, minZ, maxX, maxY, maxZ)));
        parts.add(new BodySubVolume(HitLocation.TORSO, false, new Box3f(minX, limbsTop, minZ, maxX, torsoTop, maxZ)));
        parts.add(new BodySubVolume(HitLocation.LIMBS, false, new Box3f(minX, minY, minZ, maxX, limbsTop, maxZ)));

        return new ArticulatedTargetVolume(
                targetId, skeletonType, armorGrade, hasDefensePool, broad, parts,
                false, 0L, null, null, null, null, 0, false
        );
    }

    /**
     * Legacy M1 TargetVolume AABB without vital sub-boxes (for stepSwingHeadless M1 compatibility).
     */
    public static ArticulatedTargetVolume fromLegacyAabb(
            UUID targetId,
            SkeletonType skeletonType,
            ArmorGrade armorGrade,
            boolean hasDefensePool,
            double x,
            double y,
            double z,
            float halfWidth,
            float height
    ) {
        float minX = (float) (x - halfWidth);
        float maxX = (float) (x + halfWidth);
        float minY = (float) y;
        float maxY = (float) (y + height);
        float minZ = (float) (z - halfWidth);
        float maxZ = (float) (z + height);
        Box3f broad = new Box3f(minX, minY, minZ, maxX, maxY, maxZ);

        float limbsTop = minY + height * 0.42f;
        float torsoTop = minY + height * 0.78f;
        List<BodySubVolume> parts = List.of(
                new BodySubVolume(HitLocation.HEAD, false, new Box3f(minX, torsoTop, minZ, maxX, maxY, maxZ)),
                new BodySubVolume(HitLocation.TORSO, false, new Box3f(minX, limbsTop, minZ, maxX, torsoTop, maxZ)),
                new BodySubVolume(HitLocation.LIMBS, false, new Box3f(minX, minY, minZ, maxX, limbsTop, maxZ))
        );
        return new ArticulatedTargetVolume(
                targetId, skeletonType, armorGrade, hasDefensePool, broad, parts,
                false, 0L, null, null, null, null, 0, false
        );
    }

    public static ArticulatedTargetVolume fromPoseSample(
            UUID targetId,
            JointPoseSample currPose,
            ArmorGrade armorGrade,
            boolean hasDefensePool,
            boolean hasActiveWeapon,
            long oppAttackId,
            Vec3f oppPrevBase,
            Vec3f oppPrevTip,
            Vec3f oppCurrBase,
            Vec3f oppCurrTip,
            int oppPowerGear,
            boolean oppBackInput
    ) {
        Objects.requireNonNull(currPose, "currPose must not be null");
        SkeletonType skel = currPose.skeletonType();
        float scale = (skel == SkeletonType.HAMLET_IRON_GOLEM) ? 1.55f : 1.0f;

        Vec3f head = currPose.worldPosition(JointId.HEAD);
        Vec3f torso = currPose.worldPosition(JointId.TORSO);
        Vec3f pelvis = currPose.worldPosition(JointId.PELVIS);
        Vec3f lLeg = currPose.worldPosition(JointId.LEFT_LEG);
        Vec3f rLeg = currPose.worldPosition(JointId.RIGHT_LEG);
        Vec3f lArm = currPose.worldPosition(JointId.LEFT_ARM);
        Vec3f rArm = currPose.worldPosition(JointId.RIGHT_ARM);

        List<BodySubVolume> parts = new ArrayList<>(8);
        // Vital HEAD & HEART/SOLAR-PLEXUS sub-volumes
        parts.add(new BodySubVolume(HitLocation.HEAD, true, boxAround(head, 0.14f * scale, 0.14f * scale, 0.14f * scale)));
        Vec3f heartPos = new Vec3f(torso.x(), (torso.y() + pelvis.y()) * 0.55f, torso.z());
        parts.add(new BodySubVolume(HitLocation.TORSO, true, boxAround(heartPos, 0.14f * scale, 0.14f * scale, 0.14f * scale)));

        // Main HEAD / TORSO / LIMBS boxes
        parts.add(new BodySubVolume(HitLocation.HEAD, false, boxAround(head, 0.24f * scale, 0.24f * scale, 0.24f * scale)));
        float torsoMinY = pelvis.y();
        float torsoMaxY = torso.y() + 0.15f * scale;
        parts.add(new BodySubVolume(HitLocation.TORSO, false, new Box3f(
                torso.x() - 0.30f * scale, torsoMinY, torso.z() - 0.30f * scale,
                torso.x() + 0.30f * scale, torsoMaxY, torso.z() + 0.30f * scale
        )));
        parts.add(new BodySubVolume(HitLocation.LIMBS, false, new Box3f(
                Math.min(lLeg.x(), rLeg.x()) - 0.22f * scale, (float) currPose.wy(), Math.min(lLeg.z(), rLeg.z()) - 0.22f * scale,
                Math.max(lLeg.x(), rLeg.x()) + 0.22f * scale, pelvis.y(), Math.max(lLeg.z(), rLeg.z()) + 0.22f * scale
        )));
        parts.add(new BodySubVolume(HitLocation.LIMBS, false, boxAround(lArm, 0.18f * scale, 0.28f * scale, 0.18f * scale)));
        parts.add(new BodySubVolume(HitLocation.LIMBS, false, boxAround(rArm, 0.18f * scale, 0.28f * scale, 0.18f * scale)));

        float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY, minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY, maxZ = Float.NEGATIVE_INFINITY;
        for (BodySubVolume bsv : parts) {
            Box3f b = bsv.bounds();
            minX = Math.min(minX, b.minX());
            minY = Math.min(minY, b.minY());
            minZ = Math.min(minZ, b.minZ());
            maxX = Math.max(maxX, b.maxX());
            maxY = Math.max(maxY, b.maxY());
            maxZ = Math.max(maxZ, b.maxZ());
        }
        Box3f broad = new Box3f(minX, minY, minZ, maxX, maxY, maxZ);

        return new ArticulatedTargetVolume(
                targetId, skel, armorGrade, hasDefensePool, broad, parts,
                hasActiveWeapon, oppAttackId, oppPrevBase, oppPrevTip, oppCurrBase, oppCurrTip,
                oppPowerGear, oppBackInput
        );
    }

    private static Box3f boxAround(Vec3f c, float hx, float hy, float hz) {
        return new Box3f(c.x() - hx, c.y() - hy, c.z() - hz, c.x() + hx, c.y() + hy, c.z() + hz);
    }

    public UUID targetId() { return targetId; }
    public SkeletonType skeletonType() { return skeletonType; }
    public ArmorGrade armorGrade() { return armorGrade; }
    public boolean hasDefensePool() { return hasDefensePool; }
    public Box3f broadphaseAabb() { return broadphaseAabb; }
    public List<BodySubVolume> bodyParts() { return bodyParts; }
    public boolean hasActiveWeapon() { return hasActiveWeapon; }
    public long oppAttackId() { return oppAttackId; }
    public Vec3f oppPrevBase() { return oppPrevBase; }
    public Vec3f oppPrevTip() { return oppPrevTip; }
    public Vec3f oppCurrBase() { return oppCurrBase; }
    public Vec3f oppCurrTip() { return oppCurrTip; }
    public int oppPowerGear() { return oppPowerGear; }
    public boolean oppBackInput() { return oppBackInput; }
}
