package com.isekai.rpg.content;

import com.isekai.rpg.core.InnerContentService;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Starter Hamlet first quest (Q001_SOLEIL_WELCOME / FIRST_QUEST) and faction delegation
 * per docs/RPG-세부-설계.md §2.2.
 */
public final class QuestService {

    public static final String QUEST_FIRST = "Q001_SOLEIL_WELCOME";
    public static final String QUEST_SECOND = "Q002_BELFORT_ROAD";
    public static final String STEP_TALK_HARON = "TALK_HARON";
    public static final String STEP_CHECK_MIREILLE = "CHECK_MIREILLE";
    public static final String STEP_PATROL_SLIME = "PATROL_SLIME";
    public static final String ACHIEVEMENT_FIRST_STEP = "이세계의 첫 걸음";

    private final ProfileService profileService;
    private final FactionService factionService;
    private final InnerContentService innerContentService;

    public QuestService(
            ProfileService profileService,
            FactionService factionService,
            InnerContentService innerContentService
    ) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.factionService = Objects.requireNonNull(factionService, "factionService must not be null");
        this.innerContentService = Objects.requireNonNull(innerContentService, "innerContentService must not be null");
    }

    public static String normalizeQuestId(String questId) {
        if (questId == null || questId.isBlank()) {
            return "";
        }
        String norm = questId.trim().toUpperCase(Locale.ROOT);
        if ("FIRST_QUEST".equals(norm) || QUEST_FIRST.equals(norm)) {
            return QUEST_FIRST;
        }
        return norm;
    }

    public String acceptFirstQuest(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        String existing = profile.getQuestStates().get(QUEST_FIRST);
        if ("COMPLETED".equalsIgnoreCase(existing)) {
            return "COMPLETED";
        }
        if ("ACTIVE".equalsIgnoreCase(existing)) {
            return "ACTIVE";
        }
        profile.getQuestStates().put(QUEST_FIRST, "ACTIVE");
        profile.getQuestObjectives().putIfAbsent(STEP_TALK_HARON, false);
        profile.getQuestObjectives().putIfAbsent(STEP_CHECK_MIREILLE, false);
        profile.getQuestObjectives().putIfAbsent(STEP_PATROL_SLIME, false);
        profileService.save(playerId);
        return "ACTIVE";
    }

    public void markStepCompleted(UUID playerId, String stepId) {
        if (stepId == null || stepId.isBlank()) {
            return;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        acceptFirstQuest(playerId);
        profile.getQuestObjectives().put(stepId.trim().toUpperCase(Locale.ROOT), true);
        profileService.save(playerId);
    }

    public boolean areFirstQuestStepsCompleted(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        return Boolean.TRUE.equals(profile.getQuestObjectives().get(STEP_TALK_HARON))
                && Boolean.TRUE.equals(profile.getQuestObjectives().get(STEP_CHECK_MIREILLE))
                && Boolean.TRUE.equals(profile.getQuestObjectives().get(STEP_PATROL_SLIME));
    }

    public boolean completeFirstQuest(UUID playerId, boolean objectivesCompleted) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        String current = profile.getQuestStates().getOrDefault(QUEST_FIRST, "NONE");
        if (!"ACTIVE".equalsIgnoreCase(current) || !objectivesCompleted) {
            return false;
        }
        profile.getQuestObjectives().put(STEP_TALK_HARON, true);
        profile.getQuestObjectives().put(STEP_CHECK_MIREILLE, true);
        profile.getQuestObjectives().put(STEP_PATROL_SLIME, true);
        profile.getQuestStates().put(QUEST_FIRST, "COMPLETED");
        profile.getQuestStates().putIfAbsent(QUEST_SECOND, "AVAILABLE");
        profile.addSilver(50L);
        profileService.grantXp(playerId, 120L);
        innerContentService.grantAchievement(playerId, ACHIEVEMENT_FIRST_STEP, 0);
        factionService.adjustReputation(playerId, FactionService.FACTION_VALENTIA_CROWN, 25);
        factionService.adjustReputation(playerId, FactionService.FACTION_PIONEER_GUILD, 15);
        profileService.save(playerId);
        return true;
    }

    public String getQuestState(UUID playerId, String questId) {
        String canonical = normalizeQuestId(questId);
        if (canonical.isEmpty()) {
            return "NONE";
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        return profile.getQuestStates().getOrDefault(canonical, "NONE");
    }

    public int getReputation(UUID playerId, String factionId) {
        return factionService.getReputation(playerId, factionId);
    }

    public int adjustReputation(UUID playerId, String factionId, int delta) {
        return factionService.adjustReputation(playerId, factionId, delta);
    }

    public double getMerchantPriceMultiplier(UUID playerId, String factionId) {
        return factionService.getMerchantPriceMultiplier(playerId, factionId);
    }

    public void saveAll() {
        profileService.saveAll();
    }
}
