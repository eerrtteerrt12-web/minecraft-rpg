package com.isekai.rpg.defense;

/**
 * Armor material amplification grades for Unified Defense.
 */
public enum ArmorGrade {
    NONE_SHIRT(1.00, "비무장/셔츠"),
    LIGHT(1.35, "경갑"),
    MEDIUM(1.80, "중형 갑옷"),
    HEAVY(2.40, "중갑");

    private final double amplification;
    private final String koreanName;

    ArmorGrade(double amplification, String koreanName) {
        this.amplification = amplification;
        this.koreanName = koreanName;
    }

    public double amplification() {
        return amplification;
    }

    public String koreanName() {
        return koreanName;
    }

    public static ArmorGrade fromScore(int roundedScore) {
        if (roundedScore <= 0) {
            return NONE_SHIRT;
        }
        if (roundedScore == 1) {
            return LIGHT;
        }
        if (roundedScore == 2) {
            return MEDIUM;
        }
        return HEAVY;
    }
}
