package com.isekai.rpg.combat.stat;

/**
 * Complete 9-stat V1 combat catalog (6 core stats + Reaction, derived Control, Insight).
 * Keeps core StatType enum at 6 values so StatusUiService and M2 tests stay isolated.
 */
public enum CombatStatType {
    STR("힘", false),
    AGI("민첩", false),
    MANA("마나", false),
    VIT("체력", false),
    DEX("손재주", false),
    DEF("방어도", false),
    REACTION("반응속도", false),
    CONTROL("통제력", true),
    INSIGHT("통찰력", false);

    private final String koreanName;
    private final boolean derived;

    CombatStatType(String koreanName, boolean derived) {
        this.koreanName = koreanName;
        this.derived = derived;
    }

    public String koreanName() {
        return koreanName;
    }

    public boolean isDerived() {
        return derived;
    }
}
