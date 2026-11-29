package com.isekai.rpg.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Complete 28-class job and advancement catalog per docs/RPG-세부-설계.md §3.3,
 * plus compatibility aliases for E2E contracts (SQUIRE, APPRENTICE, SOUL_WEAVER).
 */
public enum JobClass {

    // Tier 1 Starter Classes (Lv.1+)
    SWORDSMAN("견습 검사", 1, 1, null, 10.0, null, Map.of(StatType.STR, 3, StatType.VIT, 2, StatType.DEF, 2)),
    SCOUT("정찰수", 1, 1, null, 5.0, null, Map.of(StatType.AGI, 3, StatType.DEX, 3, StatType.VIT, 1)),
    APPRENTICE_MAGE("수습 마도사", 1, 1, null, 5.0, null, Map.of(StatType.MANA, 4, StatType.DEX, 2, StatType.DEF, 1)),
    VANGUARD("수호자", 1, 1, null, 25.0, null, Map.of(StatType.DEF, 4, StatType.VIT, 3, StatType.STR, 1)),
    ARTISAN("장인", 1, 1, null, 10.0, null, Map.of(StatType.DEX, 4, StatType.VIT, 2, StatType.STR, 1)),

    // Tier 2 Advancements (Lv.15+)
    KNIGHT("기사", 2, 15, SWORDSMAN, 40.0, null, Map.of(StatType.STR, 6, StatType.DEF, 6)),
    DUELIST("검객", 2, 15, SWORDSMAN, 10.0, null, Map.of(StatType.STR, 7, StatType.AGI, 5, StatType.DEX, 4)),
    MARKSMAN("명사수", 2, 15, SCOUT, 5.0, null, Map.of(StatType.DEX, 8, StatType.AGI, 5)),
    ASSASSIN("암살자", 2, 15, SCOUT, 5.0, null, Map.of(StatType.AGI, 8, StatType.DEX, 6)),
    ELEMENTALIST("원소술사", 2, 15, APPRENTICE_MAGE, 5.0, null, Map.of(StatType.MANA, 10, StatType.DEX, 4)),
    ARCHMAGE("대마도사", 2, 15, APPRENTICE_MAGE, 20.0, null, Map.of(StatType.MANA, 12, StatType.DEF, 4)),
    IRONCLAD("철벽 수호병", 2, 15, VANGUARD, 65.0, null, Map.of(StatType.DEF, 10, StatType.VIT, 6)),
    PALADIN("성기사", 2, 15, VANGUARD, 45.0, null, Map.of(StatType.DEF, 7, StatType.MANA, 5, StatType.VIT, 5)),
    TECHNOMANCER("기공장인", 2, 15, ARTISAN, 10.0, null, Map.of(StatType.DEX, 8, StatType.MANA, 6)),
    SMITH("대장장이", 2, 15, ARTISAN, 15.0, null, Map.of(StatType.DEX, 10, StatType.STR, 5)),

    // Tier 3 Advancements (Lv.30+)
    BASTION_KNIGHT("성채 기사", 3, 30, KNIGHT, 55.0, null, Map.of(StatType.STR, 8, StatType.DEF, 8)),
    BLADE_MASTER("검성", 3, 30, DUELIST, 15.0, null, Map.of(StatType.STR, 9, StatType.AGI, 7, StatType.DEX, 6)),
    SNIPER("저격수", 3, 30, MARKSMAN, 10.0, null, Map.of(StatType.DEX, 10, StatType.AGI, 7)),
    SHADOW_STALKER("그림자 추적자", 3, 30, ASSASSIN, 10.0, null, Map.of(StatType.AGI, 10, StatType.DEX, 8)),
    HIGH_ELEMENTALIST("대원소술사", 3, 30, ELEMENTALIST, 10.0, null, Map.of(StatType.MANA, 14, StatType.DEX, 6)),
    GRAND_SAGE("현자", 3, 30, ARCHMAGE, 25.0, null, Map.of(StatType.MANA, 16, StatType.DEF, 6)),
    AEGIS_WARDEN("불굴의 수호자", 3, 30, IRONCLAD, 80.0, null, Map.of(StatType.DEF, 14, StatType.VIT, 8)),
    DAWN_TEMPLAR("여명의 기사", 3, 30, PALADIN, 55.0, null, Map.of(StatType.DEF, 9, StatType.MANA, 7, StatType.VIT, 7)),
    RELIC_ENGINEER("유물 공학자", 3, 30, TECHNOMANCER, 15.0, null, Map.of(StatType.DEX, 10, StatType.MANA, 8)),
    MASTER_SMITH("명장", 3, 30, SMITH, 20.0, null, Map.of(StatType.DEX, 12, StatType.STR, 7)),

    // Hidden / Special Classes (tier = 0)
    RELIC_SCHOLAR("고대 유물 해석자", 0, 1, null, 10.0, "INSIGHT", Map.of(StatType.DEX, 4, StatType.MANA, 4)),
    SPIRIT_BOUND("정령 계약자", 0, 1, null, 15.0, "RESONANCE", Map.of(StatType.MANA, 5, StatType.AGI, 3)),
    SSS_ARCHMAGE("SSS급 마법사", 0, 45, ARCHMAGE, 25.0, "AETHER_AUTHORITY", Map.of(StatType.MANA, 20, StatType.DEF, 8));

    private final String koreanName;
    private final int tier;
    private final int requiredLevel;
    private final JobClass parentClass;
    private final double classDefenseBonus;
    private final String unlockedHiddenStat;
    private final Map<StatType, Integer> statBonuses;

    JobClass(
            String koreanName,
            int tier,
            int requiredLevel,
            JobClass parentClass,
            double classDefenseBonus,
            String unlockedHiddenStat,
            Map<StatType, Integer> statBonuses
    ) {
        this.koreanName = koreanName;
        this.tier = tier;
        this.requiredLevel = requiredLevel;
        this.parentClass = parentClass;
        this.classDefenseBonus = classDefenseBonus;
        this.unlockedHiddenStat = unlockedHiddenStat;
        EnumMap<StatType, Integer> copy = new EnumMap<>(StatType.class);
        copy.putAll(statBonuses);
        this.statBonuses = Collections.unmodifiableMap(copy);
    }

    public String koreanName() {
        return koreanName;
    }

    public int tier() {
        return tier;
    }

    public int requiredLevel() {
        return requiredLevel;
    }

    public JobClass parentClass() {
        return parentClass;
    }

    public double classDefenseBonus() {
        return classDefenseBonus;
    }

    public String unlockedHiddenStat() {
        return unlockedHiddenStat;
    }

    public boolean isHidden() {
        return tier == 0;
    }

    public Map<StatType, Integer> statBonuses() {
        return statBonuses;
    }

    public int bonusFor(StatType stat) {
        return statBonuses.getOrDefault(stat, 0);
    }

    public static JobClass fromAlias(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        switch (norm) {
            case "APPRENTICE":
                return APPRENTICE_MAGE;
            case "SOUL_WEAVER":
                return SPIRIT_BOUND;
            default:
                for (JobClass jc : values()) {
                    if (jc.name().equals(norm)) {
                        return jc;
                    }
                }
                return null;
        }
    }
}
