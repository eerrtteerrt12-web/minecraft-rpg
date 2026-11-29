package com.isekai.rpg.core;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages PlayerRpgProfile lifecycle, stats, XP/level progression, human condition,
 * and eager YAML persistence.
 */
public final class ProfileService {

    private final ProfileYamlStorage storage;
    private final int maxLevel;
    private final Map<UUID, PlayerRpgProfile> cache = new ConcurrentHashMap<>();

    public ProfileService(Path dataDir) {
        this(dataDir, PlayerRpgProfile.DEFAULT_MAX_LEVEL, "players");
    }

    public ProfileService(Path dataDir, int maxLevel) {
        this(dataDir, maxLevel, "players");
    }

    public ProfileService(Path dataDir, int maxLevel, String playersSubdir) {
        this.storage = new ProfileYamlStorage(Objects.requireNonNull(dataDir, "dataDir must not be null"), playersSubdir);
        this.maxLevel = Math.max(1, maxLevel);
    }

    public int getMaxLevel() {
        return maxLevel;
    }

    public boolean hasPersistedProfile(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        return cache.containsKey(playerId) || storage.exists(playerId);
    }

    public PlayerRpgProfile createOrLoad(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        return cache.computeIfAbsent(playerId, id -> {
            PlayerRpgProfile loaded = storage.load(id, maxLevel);
            if (!storage.exists(id)) {
                storage.save(loaded);
            }
            return loaded;
        });
    }

    public Optional<PlayerRpgProfile> find(UUID playerId) {
        if (playerId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(cache.get(playerId));
    }

    public void save(UUID playerId) {
        if (playerId == null) {
            return;
        }
        PlayerRpgProfile profile = cache.get(playerId);
        if (profile != null) {
            storage.save(profile);
        }
    }

    public void saveAll() {
        for (PlayerRpgProfile profile : cache.values()) {
            storage.save(profile);
        }
    }

    public Collection<PlayerRpgProfile> loadedProfiles() {
        return cache.values();
    }

    public double getStat(UUID playerId, String statKey) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        StatType type = StatType.fromString(statKey);
        return profile.getEffectiveStat(type);
    }

    public void grantStatPoints(UUID playerId, int points) {
        if (points <= 0) {
            return;
        }
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.grantStatPoints(points);
        storage.save(profile);
    }

    public boolean allocateStat(UUID playerId, String statKey, int points) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        StatType type = StatType.fromString(statKey);
        boolean ok = profile.allocateStat(type, points);
        if (ok) {
            storage.save(profile);
        }
        return ok;
    }

    public void setLevel(UUID playerId, int level) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.setLevel(level, maxLevel);
        storage.save(profile);
    }

    public int grantXp(UUID playerId, long xp) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        int levelsGained = profile.grantXp(xp, maxLevel);
        storage.save(profile);
        return levelsGained;
    }

    public double getHunger(UUID playerId) {
        return createOrLoad(playerId).getCondition().getHunger();
    }

    public double getHydration(UUID playerId) {
        return createOrLoad(playerId).getCondition().getHydration();
    }

    public double getFatigue(UUID playerId) {
        return createOrLoad(playerId).getCondition().getFatigue();
    }

    public void applyExertion(UUID playerId, double amount) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.getCondition().applyExertion(amount);
        storage.save(profile);
    }

    public void eatFood(UUID playerId, double amount) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.getCondition().eatFood(amount);
        storage.save(profile);
    }

    public void eatCookedFood(UUID playerId, double amount, int wellFedSeconds) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.getCondition().eatCookedFood(amount, wellFedSeconds);
        double instantHeal = 0.08 * profile.maxDefense();
        profile.setCurrentDefense(profile.getCurrentDefense() + instantHeal);
        storage.save(profile);
    }

    public void drinkWater(UUID playerId, double amount) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.getCondition().drinkWater(amount);
        storage.save(profile);
    }

    public void rest(UUID playerId, double fatigueReduction) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.getCondition().rest(fatigueReduction);
        storage.save(profile);
    }

    public double getHp(UUID playerId) {
        return createOrLoad(playerId).getCurrentHp();
    }

    public double getMaxHp(UUID playerId) {
        return createOrLoad(playerId).humanMaxHp();
    }

    public void applyDirectHpDamage(UUID playerId, double damage) {
        PlayerRpgProfile profile = createOrLoad(playerId);
        profile.applyDirectHpDamage(damage);
        storage.save(profile);
    }

    public String renderStatusText(UUID playerId) {
        if (playerId == null) {
            return "상태창 조회 불가: 플레이어 대상을 지정해 주세요 (콘솔에서는 사용할 수 없습니다).";
        }
        PlayerRpgProfile p = createOrLoad(playerId);
        HumanCondition c = p.getCondition();
        StringBuilder sb = new StringBuilder();
        sb.append("[상태창] Lv.").append(p.getLevel())
                .append(" (XP ").append(p.getXp()).append("/").append(PlayerRpgProfile.xpForNext(p.getLevel())).append(")")
                .append(" | 직업: ").append(p.getJobDisplayName());
        if (p.getJobClass() != null) {
            sb.append(" (").append(p.getActiveClassId()).append(")");
        }
        sb
                .append(" | 자유 포인트: ").append(p.getAvailableStatPoints())
                .append("\n");
        sb.append("인간 HP: ").append(round2(p.getCurrentHp())).append(" / ").append(round2(p.humanMaxHp()))
                .append(" | 통합 방어도: ").append(round2(p.getCurrentDefense())).append(" / ").append(round2(p.maxDefense()))
                .append("\n");
        sb.append("스탯: ")
                .append("힘=").append(round2(p.getEffectiveStat(StatType.STR))).append(", ")
                .append("민첩=").append(round2(p.getEffectiveStat(StatType.AGI))).append(", ")
                .append("마나=").append(round2(p.getEffectiveStat(StatType.MANA))).append(", ")
                .append("체력=").append(round2(p.getEffectiveStat(StatType.VIT))).append(", ")
                .append("손재주=").append(round2(p.getEffectiveStat(StatType.DEX))).append(", ")
                .append("방어도=").append(round2(p.getEffectiveStat(StatType.DEF)));
        if (!p.getExtraStats().isEmpty()) {
            sb.append(" | 히든스탯=").append(p.getExtraStats());
        }
        sb.append("\n");
        sb.append("인간 조건: 포만감=").append(round2(c.getHunger())).append("/20")
                .append(", 수분=").append(round2(c.getHydration())).append("/100")
                .append(", 피로도=").append(round2(c.getFatigue())).append("/100")
                .append(", 포만보너스=").append(c.getWellFedSeconds()).append("초");
        sb.append("\n");
        sb.append("내실: 도감 ").append(p.getCodexEntries().size())
                .append("종 | 수집세트 ").append(p.getCompletedCollections().size())
                .append(" | 제작숙련XP ").append(p.getTotalMasteryXp())
                .append(" | 업적 ").append(p.getAchievements().size());
        return sb.toString();
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
