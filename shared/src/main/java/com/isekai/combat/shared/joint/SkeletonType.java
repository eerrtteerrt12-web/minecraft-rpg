package com.isekai.combat.shared.joint;

/**
 * Articulated skeleton archetypes supported by JointMotionContract.
 */
public enum SkeletonType {
    PLAYER(0),
    HUMANOID_OPPONENT(1),
    HAMLET_IRON_GOLEM(2);

    private final int wireId;

    SkeletonType(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static SkeletonType fromWireId(int id) {
        for (SkeletonType type : values()) {
            if (type.wireId == id) {
                return type;
            }
        }
        throw new IllegalArgumentException("Unknown SkeletonType wireId: " + id);
    }
}
