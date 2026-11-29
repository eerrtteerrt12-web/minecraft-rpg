package com.isekai.rpg.core;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Full persistent RPG state for a single player.
 */
public final class PlayerRpgProfile {

    public static final int DEFAULT_MAX_LEVEL = 50;
    public static final int STAT_POINTS_PER_LEVEL = 5;
    public static final double BASE_STAT_VALUE = 10.0;
    public static final double HUMAN_HP_BASE = 20.0;
    public static final double HUMAN_HP_CAP = 40.0;

    public enum MasteryDiscipline {
        SMITHING("대장"),
        ALCHEMY("연금"),
        COOKING("요리"),
        TAILORING("재봉");

        private final String koreanName;

        MasteryDiscipline(String koreanName) {
            this.koreanName = koreanName;
        }

        public String koreanName() {
            return koreanName;
        }
    }

    private final UUID playerId;
    private int level;
    private long xp;
    private int availableStatPoints;
    private final EnumMap<StatType, Double> baseStats = new EnumMap<>(StatType.class);
    private double reaction = BASE_STAT_VALUE;
    private double insight = BASE_STAT_VALUE;
    private final HumanCondition condition;
    private double currentDefense;
    private double currentHp;
    private double combatCooldownSeconds;

    private String activeClassId;
    private JobClass jobClass;
    private boolean cassianTrialRecognized;
    private final Map<String, Double> extraStats = new LinkedHashMap<>();

    private boolean prologueJoined;
    private boolean prologueCompleted;
    private String originLocation;
    private String originMotivation;

    private final Set<String> codexEntries = new LinkedHashSet<>();
    private final Set<String> completedCollections = new LinkedHashSet<>();
    private final EnumMap<MasteryDiscipline, Integer> masteryXp = new EnumMap<>(MasteryDiscipline.class);
    private final Set<String> achievements = new LinkedHashSet<>();
    private long silver;

    private final Map<String, String> questStates = new LinkedHashMap<>();
    private final Map<String, Boolean> questObjectives = new LinkedHashMap<>();
    private final Map<String, Integer> factionReputations = new LinkedHashMap<>();

    public PlayerRpgProfile(UUID playerId) {
        this.playerId = Objects.requireNonNull(playerId, "playerId must not be null");
        this.level = 1;
        this.xp = 0L;
        this.availableStatPoints = 0;
        for (StatType stat : StatType.values()) {
            this.baseStats.put(stat, BASE_STAT_VALUE);
        }
        this.condition = new HumanCondition();
        this.jobClass = null;
        this.activeClassId = "NONE";
        this.currentDefense = maxDefense();
        this.currentHp = humanMaxHp();
        this.combatCooldownSeconds = 0.0;
        for (MasteryDiscipline d : MasteryDiscipline.values()) {
            this.masteryXp.put(d, 0);
        }
        this.silver = 0L;
        this.originLocation = "";
        this.originMotivation = "";
    }

    /**
     * Exact integer arithmetic XP threshold per docs/RPG-세부-설계.md §3.1:
     * xpForNext(L) = L * (100 + 15 * L).
     */
    public static long xpForNext(int level) {
        int clamped = Math.max(1, level);
        return (long) clamped * (100L + 15L * clamped);
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public int getLevel() {
        return level;
    }

    public void setLevel(int level, int maxLevel) {
        int cap = Math.max(1, maxLevel);
        this.level = Math.max(1, Math.min(cap, level));
    }

    public long getXp() {
        return xp;
    }

    public void setXp(long xp) {
        this.xp = Math.max(0L, xp);
    }

    public int grantXp(long amount, int maxLevel) {
        if (amount <= 0L) {
            return 0;
        }
        int cap = Math.max(1, maxLevel);
        if (this.level >= cap) {
            return 0;
        }
        this.xp += amount;
        int levelsGained = 0;
        while (this.level < cap) {
            long needed = xpForNext(this.level);
            if (this.xp < needed) {
                break;
            }
            this.xp -= needed;
            this.level++;
            this.availableStatPoints += STAT_POINTS_PER_LEVEL;
            levelsGained++;
        }
        if (this.level >= cap) {
            this.xp = 0L;
        }
        this.currentDefense = Math.min(this.currentDefense, maxDefense());
        this.currentHp = Math.min(this.currentHp, humanMaxHp());
        return levelsGained;
    }

    public int getAvailableStatPoints() {
        return availableStatPoints;
    }

    public void setAvailableStatPoints(int availableStatPoints) {
        this.availableStatPoints = Math.max(0, availableStatPoints);
    }

    public void grantStatPoints(int points) {
        if (points > 0) {
            this.availableStatPoints += points;
        }
    }

    public double getBaseStat(StatType type) {
        return baseStats.getOrDefault(type, BASE_STAT_VALUE);
    }

    public void setBaseStat(StatType type, double value) {
        if (type != null && Double.isFinite(value)) {
            baseStats.put(type, Math.max(1.0, value));
        }
    }

    public double getEffectiveStat(StatType type) {
        double base = getBaseStat(type);
        int bonus = jobClass != null ? jobClass.bonusFor(type) : 0;
        return base + bonus;
    }

    public double getReaction() {
        return reaction;
    }

    public void setReaction(double value) {
        if (Double.isFinite(value)) {
            this.reaction = Math.max(1.0, value);
        }
    }

    public double getInsight() {
        return insight;
    }

    public void setInsight(double value) {
        if (Double.isFinite(value)) {
            this.insight = Math.max(1.0, value);
        }
    }

    public boolean allocateStat(StatType type, int points) {
        if (type == null || points <= 0 || points > availableStatPoints) {
            return false;
        }
        double oldMaxHp = humanMaxHp();
        availableStatPoints -= points;
        baseStats.put(type, getBaseStat(type) + points);
        if (type == StatType.VIT) {
            double newMaxHp = humanMaxHp();
            if (newMaxHp > oldMaxHp) {
                currentHp = Math.min(newMaxHp, currentHp + (newMaxHp - oldMaxHp));
            }
        }
        return true;
    }

    public double humanMaxHp() {
        double vit = getEffectiveStat(StatType.VIT);
        double bonus = Math.min(20.0, Math.max(0.0, (vit - 10.0) * 0.4));
        return Math.min(HUMAN_HP_CAP, HUMAN_HP_BASE + bonus);
    }

    public double maxDefense() {
        double def = getEffectiveStat(StatType.DEF);
        double classBonus = jobClass != null ? jobClass.classDefenseBonus() : 0.0;
        return Math.max(20.0, 50.0 + (def - 10.0) * 10.0 + classBonus);
    }

    public HumanCondition getCondition() {
        return condition;
    }

    public double getCurrentDefense() {
        return currentDefense;
    }

    public void setCurrentDefense(double currentDefense) {
        if (!Double.isFinite(currentDefense)) {
            return;
        }
        this.currentDefense = Math.max(0.0, Math.min(maxDefense(), currentDefense));
    }

    public double getCurrentHp() {
        return currentHp;
    }

    public void setCurrentHp(double currentHp) {
        if (!Double.isFinite(currentHp)) {
            return;
        }
        this.currentHp = Math.max(0.0, Math.min(humanMaxHp(), currentHp));
    }

    public void applyDirectHpDamage(double damage) {
        if (!Double.isFinite(damage) || damage <= 0.0) {
            return;
        }
        setCurrentHp(this.currentHp - damage);
    }

    public double getCombatCooldownSeconds() {
        return combatCooldownSeconds;
    }

    public void setCombatCooldownSeconds(double combatCooldownSeconds) {
        if (!Double.isFinite(combatCooldownSeconds)) {
            return;
        }
        this.combatCooldownSeconds = Math.max(0.0, combatCooldownSeconds);
    }

    public String getActiveClassId() {
        return activeClassId;
    }

    public void setActiveClassId(String activeClassId) {
        this.activeClassId = (activeClassId == null || activeClassId.isBlank()) ? "NONE" : activeClassId.trim();
    }

    public JobClass getJobClass() {
        return jobClass;
    }

    public boolean isCassianTrialRecognized() {
        return cassianTrialRecognized;
    }

    public void setCassianTrialRecognized(boolean recognized) {
        this.cassianTrialRecognized = recognized;
    }

    public String getJobDisplayName() {
        if (jobClass != null) {
            return jobClass.koreanName();
        }
        return "NONE".equalsIgnoreCase(activeClassId) ? "무직" : activeClassId;
    }

    public void setJobClass(JobClass jobClass) {
        this.jobClass = jobClass;
        this.currentDefense = Math.min(this.currentDefense, maxDefense());
        this.currentHp = Math.min(this.currentHp, humanMaxHp());
    }

    public Map<String, Double> getExtraStats() {
        return Collections.unmodifiableMap(extraStats);
    }

    public void putExtraStat(String key, double value) {
        if (key != null && !key.isBlank() && Double.isFinite(value)) {
            extraStats.put(key.trim(), value);
        }
    }

    void removeExtraStat(String key) {
        extraStats.remove(key);
    }

    public void clearExtraStats() {
        extraStats.clear();
    }

    public boolean isPrologueJoined() {
        return prologueJoined;
    }

    public void setPrologueJoined(boolean prologueJoined) {
        this.prologueJoined = prologueJoined;
    }

    public boolean isPrologueCompleted() {
        return prologueCompleted;
    }

    public void setPrologueCompleted(boolean prologueCompleted) {
        this.prologueCompleted = prologueCompleted;
    }

    public String getOriginLocation() {
        return originLocation;
    }

    public void setOriginLocation(String originLocation) {
        this.originLocation = originLocation == null ? "" : originLocation;
    }

    public String getOriginMotivation() {
        return originMotivation;
    }

    public void setOriginMotivation(String originMotivation) {
        this.originMotivation = originMotivation == null ? "" : originMotivation;
    }

    public Set<String> getCodexEntries() {
        return codexEntries;
    }

    public Set<String> getCompletedCollections() {
        return completedCollections;
    }

    public Map<MasteryDiscipline, Integer> getMasteryXpMap() {
        return masteryXp;
    }

    public int getMasteryXp(MasteryDiscipline discipline) {
        return masteryXp.getOrDefault(discipline, 0);
    }

    public void addMasteryXp(MasteryDiscipline discipline, int delta) {
        if (delta < 0) {
            throw new IllegalArgumentException("Mastery XP delta must be non-negative: " + delta);
        }
        if (discipline == null || delta == 0) {
            return;
        }
        masteryXp.put(discipline, getMasteryXp(discipline) + delta);
    }

    public int getTotalMasteryXp() {
        int sum = 0;
        for (int v : masteryXp.values()) {
            sum += v;
        }
        return sum;
    }

    public Set<String> getAchievements() {
        return achievements;
    }

    public long getSilver() {
        return silver;
    }

    public void setSilver(long silver) {
        this.silver = Math.max(0L, silver);
    }

    public void addSilver(long delta) {
        if (delta > 0L) {
            this.silver += delta;
        }
    }

    public Map<String, String> getQuestStates() {
        return questStates;
    }

    public Map<String, Boolean> getQuestObjectives() {
        return questObjectives;
    }

    public Map<String, Integer> getFactionReputations() {
        return factionReputations;
    }
}
