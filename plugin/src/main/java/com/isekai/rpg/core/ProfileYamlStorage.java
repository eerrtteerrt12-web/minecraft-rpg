package com.isekai.rpg.core;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Pure-Java UTF-8 SnakeYAML storage for PlayerRpgProfile (<dataDir>/players/<uuid>.yml).
 * Safe when Bukkit.getServer() is null.
 */
public final class ProfileYamlStorage {

    private final Path playersDir;
    private final Yaml yaml;

    public ProfileYamlStorage(Path dataDir) {
        this(dataDir, "players");
    }

    public ProfileYamlStorage(Path dataDir, String playersSubdir) {
        String sub = (playersSubdir == null || playersSubdir.isBlank()) ? "players" : playersSubdir.trim();
        this.playersDir = dataDir.resolve(sub);
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        options.setPrettyFlow(true);
        options.setAllowUnicode(true);
        this.yaml = new Yaml(options);
    }

    public Path playerFile(UUID playerId) {
        return playersDir.resolve(playerId.toString() + ".yml");
    }

    public boolean exists(UUID playerId) {
        return Files.isRegularFile(playerFile(playerId));
    }

    public synchronized PlayerRpgProfile load(UUID playerId, int maxLevel) {
        PlayerRpgProfile profile = new PlayerRpgProfile(playerId);
        Path file = playerFile(playerId);
        if (!Files.isRegularFile(file)) {
            return profile;
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            if (raw.isBlank()) {
                return profile;
            }
            Object parsed = yaml.load(raw);
            if (!(parsed instanceof Map<?, ?> root)) {
                return profile;
            }
            profile.setLevel(asInt(root.get("level"), 1), maxLevel);
            profile.setXp(asLong(root.get("xp"), 0L));
            profile.setAvailableStatPoints(asInt(root.get("availableStatPoints"), 0));

            Object statsObj = root.get("stats");
            if (statsObj instanceof Map<?, ?> statsMap) {
                for (StatType st : StatType.values()) {
                    Object v = statsMap.get(st.name());
                    if (v != null) {
                        profile.setBaseStat(st, asDouble(v, PlayerRpgProfile.BASE_STAT_VALUE));
                    }
                }
            }

            Object combatStatsObj = root.get("combatStats");
            if (combatStatsObj instanceof Map<?, ?> csMap) {
                profile.setReaction(asDouble(csMap.get("reaction"), PlayerRpgProfile.BASE_STAT_VALUE));
                profile.setInsight(asDouble(csMap.get("insight"), PlayerRpgProfile.BASE_STAT_VALUE));
            } else {
                profile.setReaction(PlayerRpgProfile.BASE_STAT_VALUE);
                profile.setInsight(PlayerRpgProfile.BASE_STAT_VALUE);
            }

            Object condObj = root.get("condition");
            if (condObj instanceof Map<?, ?> condMap) {
                HumanCondition c = profile.getCondition();
                c.setHunger(asDouble(condMap.get("hunger"), HumanCondition.MAX_HUNGER));
                c.setHydration(asDouble(condMap.get("hydration"), HumanCondition.MAX_HYDRATION));
                c.setFatigue(asDouble(condMap.get("fatigue"), 0.0));
                c.setWellFedSeconds(asInt(condMap.get("wellFedSeconds"), 0));
            }

            Object activeClassObj = root.get("activeClassId");
            if (activeClassObj != null) {
                String clsId = String.valueOf(activeClassObj);
                profile.setActiveClassId(clsId);
                profile.setJobClass(JobClass.fromAlias(clsId));
            }
            Object jobClassObj = root.get("jobClass");
            if (jobClassObj != null) {
                JobClass jc = JobClass.fromAlias(String.valueOf(jobClassObj));
                if (jc != null) {
                    profile.setJobClass(jc);
                }
            }
            profile.setCassianTrialRecognized(asBool(root.get("cassianTrialRecognized"), false));

            Object extraObj = root.get("extraStats");
            if (extraObj instanceof Map<?, ?> extraMap) {
                for (Map.Entry<?, ?> e : extraMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() instanceof Number n) {
                        profile.putExtraStat(String.valueOf(e.getKey()), n.doubleValue());
                    }
                }
            }

            profile.setCurrentDefense(asDouble(root.get("currentDefense"), profile.maxDefense()));
            profile.setCurrentHp(asDouble(root.get("currentHp"), profile.humanMaxHp()));
            profile.setCombatCooldownSeconds(asDouble(root.get("combatCooldownSeconds"), 0.0));

            profile.setPrologueJoined(asBool(root.get("prologueJoined"), false));
            profile.setPrologueCompleted(asBool(root.get("prologueCompleted"), false));
            if (root.get("originLocation") != null) {
                profile.setOriginLocation(String.valueOf(root.get("originLocation")));
            }
            if (root.get("originMotivation") != null) {
                profile.setOriginMotivation(String.valueOf(root.get("originMotivation")));
            }

            readStringSet(root.get("codexEntries"), profile.getCodexEntries());
            readStringSet(root.get("completedCollections"), profile.getCompletedCollections());
            readStringSet(root.get("achievements"), profile.getAchievements());
            profile.setSilver(asLong(root.get("silver"), 0L));

            Object masteryObj = root.get("masteryXp");
            if (masteryObj instanceof Map<?, ?> masteryMap) {
                for (PlayerRpgProfile.MasteryDiscipline d : PlayerRpgProfile.MasteryDiscipline.values()) {
                    int xpVal = asInt(masteryMap.get(d.name()), 0);
                    if (xpVal > 0) {
                        profile.getMasteryXpMap().put(d, xpVal);
                    }
                }
            }

            Object questObj = root.get("questStates");
            if (questObj instanceof Map<?, ?> questMap) {
                for (Map.Entry<?, ?> e : questMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        profile.getQuestStates().put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                    }
                }
            }

            Object objObj = root.get("questObjectives");
            if (objObj instanceof Map<?, ?> objMap) {
                for (Map.Entry<?, ?> e : objMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() instanceof Boolean b) {
                        profile.getQuestObjectives().put(String.valueOf(e.getKey()), b);
                    }
                }
            }

            Object repObj = root.get("factionReputations");
            if (repObj instanceof Map<?, ?> repMap) {
                for (Map.Entry<?, ?> e : repMap.entrySet()) {
                    if (e.getKey() != null && e.getValue() instanceof Number n) {
                        profile.getFactionReputations().put(String.valueOf(e.getKey()), n.intValue());
                    }
                }
            }

            return profile;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read player profile " + file, ex);
        }
    }

    public synchronized void save(PlayerRpgProfile profile) {
        try {
            Files.createDirectories(playersDir);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("playerId", profile.getPlayerId().toString());
            root.put("level", profile.getLevel());
            root.put("xp", profile.getXp());
            root.put("availableStatPoints", profile.getAvailableStatPoints());

            Map<String, Object> stats = new LinkedHashMap<>();
            for (StatType st : StatType.values()) {
                stats.put(st.name(), profile.getBaseStat(st));
            }
            root.put("stats", stats);

            Map<String, Object> combatStats = new LinkedHashMap<>();
            combatStats.put("reaction", profile.getReaction());
            combatStats.put("insight", profile.getInsight());
            root.put("combatStats", combatStats);

            Map<String, Object> cond = new LinkedHashMap<>();
            cond.put("hunger", profile.getCondition().getHunger());
            cond.put("hydration", profile.getCondition().getHydration());
            cond.put("fatigue", profile.getCondition().getFatigue());
            cond.put("wellFedSeconds", profile.getCondition().getWellFedSeconds());
            root.put("condition", cond);

            root.put("activeClassId", profile.getActiveClassId());
            if (profile.getJobClass() != null) {
                root.put("jobClass", profile.getJobClass().name());
            }
            if (profile.isCassianTrialRecognized()) {
                root.put("cassianTrialRecognized", true);
            }
            root.put("extraStats", new LinkedHashMap<>(profile.getExtraStats()));
            root.put("currentDefense", profile.getCurrentDefense());
            root.put("currentHp", profile.getCurrentHp());
            root.put("combatCooldownSeconds", profile.getCombatCooldownSeconds());

            root.put("prologueJoined", profile.isPrologueJoined());
            root.put("prologueCompleted", profile.isPrologueCompleted());
            root.put("originLocation", profile.getOriginLocation());
            root.put("originMotivation", profile.getOriginMotivation());

            root.put("codexEntries", new ArrayList<>(profile.getCodexEntries()));
            root.put("completedCollections", new ArrayList<>(profile.getCompletedCollections()));
            root.put("achievements", new ArrayList<>(profile.getAchievements()));
            root.put("silver", profile.getSilver());

            Map<String, Object> mastery = new LinkedHashMap<>();
            for (PlayerRpgProfile.MasteryDiscipline d : PlayerRpgProfile.MasteryDiscipline.values()) {
                mastery.put(d.name(), profile.getMasteryXp(d));
            }
            root.put("masteryXp", mastery);
            root.put("questStates", new LinkedHashMap<>(profile.getQuestStates()));
            root.put("questObjectives", new LinkedHashMap<>(profile.getQuestObjectives()));
            root.put("factionReputations", new LinkedHashMap<>(profile.getFactionReputations()));

            String serialized = yaml.dump(root);
            Path target = playerFile(profile.getPlayerId());
            Path tmp = playersDir.resolve(profile.getPlayerId() + ".yml.tmp");
            Files.writeString(tmp, serialized, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write player profile for " + profile.getPlayerId(), ex);
        }
    }

    private static void readStringSet(Object raw, java.util.Set<String> target) {
        if (raw instanceof List<?> list) {
            for (Object item : list) {
                if (item != null) {
                    target.add(String.valueOf(item));
                }
            }
        }
    }

    private static int asInt(Object val, int fallback) {
        return val instanceof Number n ? n.intValue() : fallback;
    }

    private static long asLong(Object val, long fallback) {
        return val instanceof Number n ? n.longValue() : fallback;
    }

    private static double asDouble(Object val, double fallback) {
        return val instanceof Number n ? n.doubleValue() : fallback;
    }

    private static boolean asBool(Object val, boolean fallback) {
        return val instanceof Boolean b ? b : fallback;
    }
}
