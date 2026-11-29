package com.isekai.combat.shared.joint;

/**
 * Canonical 11-joint hierarchy shared between Paper server authority and Fabric client renderer.
 * Parent ordinals are strictly smaller than child ordinals so forward kinematics executes in a single pass.
 */
public enum JointId {
    PELVIS(null),
    TORSO(PELVIS),
    HEAD(TORSO),
    LEFT_ARM(TORSO),
    RIGHT_ARM(TORSO),
    LEFT_WRIST(LEFT_ARM),
    RIGHT_WRIST(RIGHT_ARM),
    WEAPON_BASE(RIGHT_WRIST),
    WEAPON_TIP(WEAPON_BASE),
    LEFT_LEG(PELVIS),
    RIGHT_LEG(PELVIS);

    public static final int COUNT = values().length;

    private final JointId parent;

    JointId(JointId parent) {
        this.parent = parent;
    }

    public JointId parent() {
        return parent;
    }

    public int index() {
        return ordinal();
    }
}
