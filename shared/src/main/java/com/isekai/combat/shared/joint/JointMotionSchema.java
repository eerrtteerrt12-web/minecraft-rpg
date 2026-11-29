package com.isekai.combat.shared.joint;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;

import java.nio.charset.StandardCharsets;
import java.util.EnumMap;

/**
 * Versioned 11-joint skeleton schema and deterministic layout hash.
 * Client-server mismatch on SCHEMA_VERSION or JOINT_LAYOUT_HASH cleanly rejects combat engagement.
 */
public final class JointMotionSchema {

    public static final int SCHEMA_VERSION = 1;

    private static final EnumMap<SkeletonType, Vec3f[]> CANONICAL_OFFSETS = new EnumMap<>(SkeletonType.class);

    static {
        // PLAYER & HUMANOID_OPPONENT canonical offsets (local right-handed MC frame: +Z forward, +Y up, -X right)
        Vec3f[] humanoid = new Vec3f[JointId.COUNT];
        humanoid[JointId.PELVIS.index()] = new Vec3f(0.0f, 0.90f, 0.0f);
        humanoid[JointId.TORSO.index()] = new Vec3f(0.0f, 0.50f, 0.0f);
        humanoid[JointId.HEAD.index()] = new Vec3f(0.0f, 0.35f, 0.0f);
        humanoid[JointId.LEFT_ARM.index()] = new Vec3f(0.32f, 0.0f, 0.0f);
        humanoid[JointId.RIGHT_ARM.index()] = new Vec3f(-0.32f, 0.0f, 0.0f);
        humanoid[JointId.LEFT_WRIST.index()] = new Vec3f(0.0f, -0.55f, 0.0f);
        humanoid[JointId.RIGHT_WRIST.index()] = new Vec3f(0.0f, -0.55f, 0.0f);
        humanoid[JointId.WEAPON_BASE.index()] = new Vec3f(0.0f, -0.06f, 0.14f);
        humanoid[JointId.WEAPON_TIP.index()] = new Vec3f(0.0f, 0.0f, 1.05f);
        humanoid[JointId.LEFT_LEG.index()] = new Vec3f(0.12f, -0.85f, 0.0f);
        humanoid[JointId.RIGHT_LEG.index()] = new Vec3f(-0.12f, -0.85f, 0.0f);

        CANONICAL_OFFSETS.put(SkeletonType.PLAYER, humanoid);
        CANONICAL_OFFSETS.put(SkeletonType.HUMANOID_OPPONENT, humanoid.clone());

        // HAMLET_IRON_GOLEM offsets (~2.7m tall)
        Vec3f[] golem = new Vec3f[JointId.COUNT];
        golem[JointId.PELVIS.index()] = new Vec3f(0.0f, 1.25f, 0.0f);
        golem[JointId.TORSO.index()] = new Vec3f(0.0f, 0.80f, 0.0f);
        golem[JointId.HEAD.index()] = new Vec3f(0.0f, 0.52f, 0.08f);
        golem[JointId.LEFT_ARM.index()] = new Vec3f(0.62f, 0.05f, 0.0f);
        golem[JointId.RIGHT_ARM.index()] = new Vec3f(-0.62f, 0.05f, 0.0f);
        golem[JointId.LEFT_WRIST.index()] = new Vec3f(0.0f, -0.85f, 0.0f);
        golem[JointId.RIGHT_WRIST.index()] = new Vec3f(0.0f, -0.85f, 0.0f);
        golem[JointId.WEAPON_BASE.index()] = new Vec3f(0.0f, -0.10f, 0.18f);
        golem[JointId.WEAPON_TIP.index()] = new Vec3f(0.0f, 0.0f, 1.35f);
        golem[JointId.LEFT_LEG.index()] = new Vec3f(0.28f, -1.20f, 0.0f);
        golem[JointId.RIGHT_LEG.index()] = new Vec3f(-0.28f, -1.20f, 0.0f);
        CANONICAL_OFFSETS.put(SkeletonType.HAMLET_IRON_GOLEM, golem);
    }

    public static final long JOINT_LAYOUT_HASH = computeLayoutHash();

    private JointMotionSchema() {
    }

    public static Vec3f canonicalOffset(SkeletonType type, JointId joint) {
        Vec3f[] table = CANONICAL_OFFSETS.get(type);
        if (table == null) {
            throw new IllegalArgumentException("Unsupported SkeletonType: " + type);
        }
        return table[joint.index()];
    }

    public static boolean isCompatible(int schemaVersion, long layoutHash) {
        return schemaVersion == SCHEMA_VERSION && layoutHash == JOINT_LAYOUT_HASH;
    }

    private static long computeLayoutHash() {
        long hash = 0xcbf29ce484222325L;
        hash = fnvInt(hash, SCHEMA_VERSION);
        hash = fnvInt(hash, JointId.COUNT);
        for (JointId j : JointId.values()) {
            hash = fnvBytes(hash, j.name().getBytes(StandardCharsets.UTF_8));
            hash = fnvInt(hash, j.parent() == null ? -1 : j.parent().index());
        }
        for (SkeletonType type : SkeletonType.values()) {
            hash = fnvBytes(hash, type.name().getBytes(StandardCharsets.UTF_8));
            Vec3f[] offsets = CANONICAL_OFFSETS.get(type);
            for (Vec3f v : offsets) {
                hash = fnvInt(hash, Float.floatToRawIntBits(v.x()));
                hash = fnvInt(hash, Float.floatToRawIntBits(v.y()));
                hash = fnvInt(hash, Float.floatToRawIntBits(v.z()));
            }
        }
        return hash;
    }

    private static long fnvInt(long h, int value) {
        h ^= (value >>> 24) & 0xFF;
        h *= 0x100000001b3L;
        h ^= (value >>> 16) & 0xFF;
        h *= 0x100000001b3L;
        h ^= (value >>> 8) & 0xFF;
        h *= 0x100000001b3L;
        h ^= value & 0xFF;
        h *= 0x100000001b3L;
        return h;
    }

    private static long fnvBytes(long h, byte[] bytes) {
        for (byte b : bytes) {
            h ^= (b & 0xFF);
            h *= 0x100000001b3L;
        }
        return h;
    }
}
