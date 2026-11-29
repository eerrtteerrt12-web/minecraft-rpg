package com.isekai.rpg.defense;

/**
 * Hit location zones for realistic body-part defense drain.
 */
public enum HitLocation {
    HEAD(1.50, "머리"),
    TORSO(1.00, "몸통"),
    LIMBS(0.75, "사지");

    private final double weight;
    private final String koreanName;

    HitLocation(double weight, String koreanName) {
        this.weight = weight;
        this.koreanName = koreanName;
    }

    public double weight() {
        return weight;
    }

    public String koreanName() {
        return koreanName;
    }

    public static HitLocation fromRatio(double ratio) {
        if (!Double.isFinite(ratio)) {
            return TORSO;
        }
        if (ratio >= 0.78) {
            return HEAD;
        }
        if (ratio >= 0.42) {
            return TORSO;
        }
        return LIMBS;
    }
}
