package com.isekai.combat.shared.joint;

/**
 * Deterministic motion clip phase.
 */
public enum MotionPhase {
    PREP(0),
    ACTIVE(1),
    RECOVERY(2),
    CANCELLED(3);

    private final int wireId;

    MotionPhase(int wireId) {
        this.wireId = wireId;
    }

    public int wireId() {
        return wireId;
    }

    public static MotionPhase fromWireId(int id) {
        for (MotionPhase phase : values()) {
            if (phase.wireId == id) {
                return phase;
            }
        }
        throw new IllegalArgumentException("Unknown MotionPhase wireId: " + id);
    }
}
