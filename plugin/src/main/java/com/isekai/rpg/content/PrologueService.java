package com.isekai.rpg.content;

import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Handles reality-to-Erdea prologue flow, spoiler-free prompt, and multi-profile hamlet spawns
 * per docs/RPG-세부-설계.md §1.4, §2.1, §7, §10.4.
 */
public final class PrologueService {

    public record HamletProfile(
            String id,
            String worldName,
            double spawnX,
            double spawnY,
            double spawnZ,
            float yaw
    ) {
        public double[] toSpawnArray() {
            return new double[]{spawnX, spawnY, spawnZ, yaw};
        }
    }

    private static final String SPOILER_FREE_PROMPT =
            "어느 평범한 하루의 끝, 익숙했던 현실(집·직장·연구실·학교)의 공기가 갑자기 흔들립니다. "
                    + "당신의 발밑에 낯선 땅의 바람이 불어오고, 눈앞에 [상태창]이 희미하게 떠오릅니다. "
                    + "돌아가야 할 곳이나 붙들고 있던 마음을 떠올린 뒤 첫 발을 내디디세요.";

    private final ProfileService profileService;
    private final QuestService questService;
    private final Map<String, HamletProfile> profiles = new LinkedHashMap<>();
    private volatile String activeProfileId = "trial_r00";

    public PrologueService(ProfileService profileService, QuestService questService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.questService = Objects.requireNonNull(questService, "questService must not be null");
        registerDefaultProfiles();
    }

    private void registerDefaultProfiles() {
        registerProfile(new HamletProfile("trial_r00", "world", 363.0, 69.0, 116.0, -90.0f));
        registerProfile(new HamletProfile("inland_3816", "world", -3805.0, 93.0, 2372.0, -90.0f));
        registerProfile(new HamletProfile("world_flat_dev", "world_flat_dev", 0.0, 65.0, 0.0, -90.0f));
    }

    public void registerProfile(HamletProfile profile) {
        Objects.requireNonNull(profile, "profile must not be null");
        profiles.put(profile.id(), profile);
    }

    public void setActiveProfile(String profileId) {
        if (profileId != null && profiles.containsKey(profileId)) {
            this.activeProfileId = profileId;
        }
    }

    public String getActiveProfileId() {
        return activeProfileId;
    }

    public HamletProfile getActiveProfile() {
        return profiles.getOrDefault(activeProfileId, profiles.get("trial_r00"));
    }

    public Map<String, HamletProfile> getRegisteredProfiles() {
        return Collections.unmodifiableMap(profiles);
    }

    public String onPlayerJoin(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        if (profile.isPrologueCompleted()) {
            return "WORLD_RESUME";
        }
        boolean firstJoin = !profile.isPrologueJoined();
        profile.setPrologueJoined(true);
        profileService.save(playerId);
        return firstJoin ? "PROLOGUE_START" : "PROLOGUE_RESUME";
    }

    public String getProloguePrompt(UUID playerId) {
        profileService.createOrLoad(playerId);
        return SPOILER_FREE_PROMPT;
    }

    public void setOriginContext(UUID playerId, String originLocation, String originMotivation) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        profile.setOriginLocation(originLocation);
        profile.setOriginMotivation(originMotivation);
        profileService.save(playerId);
    }

    public String completePrologue(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        profile.setPrologueJoined(true);
        profile.setPrologueCompleted(true);
        profileService.save(playerId);
        questService.acceptFirstQuest(playerId);
        return "SUMMONED";
    }

    public boolean isPrologueCompleted(UUID playerId) {
        return profileService.createOrLoad(playerId).isPrologueCompleted();
    }

    public double[] getArrivalSpawn(UUID playerId) {
        profileService.createOrLoad(playerId);
        return getActiveProfile().toSpawnArray();
    }
}
