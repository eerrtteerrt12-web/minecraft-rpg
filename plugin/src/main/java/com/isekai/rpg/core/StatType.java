package com.isekai.rpg.core;

import java.util.Locale;

/**
 * Six core RPG attributes defined in docs/RPG-세부-설계.md §3.1.
 */
public enum StatType {
    STR("힘"),
    AGI("민첩"),
    MANA("마나"),
    VIT("체력"),
    DEX("손재주"),
    DEF("방어도");

    private final String koreanName;

    StatType(String koreanName) {
        this.koreanName = koreanName;
    }

    public String koreanName() {
        return koreanName;
    }

    public static StatType fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Stat key must not be blank");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        for (StatType type : values()) {
            if (type.name().equals(norm) || type.koreanName.equals(raw.trim())) {
                return type;
            }
        }
        if ("MP".equals(norm)) {
            return MANA;
        }
        if ("HP".equals(norm)) {
            return VIT;
        }
        throw new IllegalArgumentException("Unknown stat type: " + raw);
    }
}
