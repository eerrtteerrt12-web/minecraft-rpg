package com.isekai.rpg.core;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Inner content axes: Codex, Collection, CraftingMastery, and Achievements
 * per docs/RPG-세부-설계.md §3.4.
 */
public final class InnerContentService {

    public enum MasteryTier {
        NOVICE("초보", 0, 0.00),
        ADEPT("숙련", 100, 0.02),
        ARTISAN("장인", 300, 0.04),
        MASTER("명장", 700, 0.06),
        GRANDMASTER("거장", 1500, 0.08);

        private final String koreanName;
        private final int minXp;
        private final double craftedBonusRate;

        MasteryTier(String koreanName, int minXp, double craftedBonusRate) {
            this.koreanName = koreanName;
            this.minXp = minXp;
            this.craftedBonusRate = craftedBonusRate;
        }

        public String koreanName() {
            return koreanName;
        }

        public int minXp() {
            return minXp;
        }

        public double craftedBonusRate() {
            return craftedBonusRate;
        }

        public static MasteryTier forXp(int xp) {
            MasteryTier best = NOVICE;
            for (MasteryTier tier : values()) {
                if (xp >= tier.minXp) {
                    best = tier;
                }
            }
            return best;
        }
    }

    private final ProfileService profileService;

    public InnerContentService(ProfileService profileService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
    }

    public boolean recordCodex(UUID playerId, String entryKey) {
        if (entryKey == null || entryKey.isBlank()) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        int beforeSize = profile.getCodexEntries().size();
        boolean added = profile.getCodexEntries().add(entryKey.trim());
        if (added) {
            int afterSize = profile.getCodexEntries().size();
            grantCodexMilestoneReward(profile, beforeSize, afterSize);
            profileService.save(playerId);
        }
        return added;
    }

    private static void grantCodexMilestoneReward(PlayerRpgProfile profile, int before, int after) {
        int[] milestones = {10, 25, 50, 100};
        int[] bonuses = {1, 2, 3, 5};
        for (int i = 0; i < milestones.length; i++) {
            if (before < milestones[i] && after >= milestones[i]) {
                profile.grantStatPoints(bonuses[i]);
            }
        }
    }

    public Set<String> getCodexEntries(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        return Collections.unmodifiableSet(profile.getCodexEntries());
    }

    public boolean completeCollectionSet(UUID playerId, String setId) {
        if (setId == null || setId.isBlank()) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        boolean added = profile.getCompletedCollections().add(setId.trim());
        if (added) {
            profileService.save(playerId);
        }
        return added;
    }

    public Set<String> getCompletedCollections(UUID playerId) {
        return Collections.unmodifiableSet(profileService.createOrLoad(playerId).getCompletedCollections());
    }

    public int addCraftingMasteryXp(UUID playerId, int xp) {
        return addCraftingMasteryXp(playerId, PlayerRpgProfile.MasteryDiscipline.SMITHING, xp);
    }

    public int addCraftingMasteryXp(UUID playerId, PlayerRpgProfile.MasteryDiscipline discipline, int xp) {
        if (xp < 0) {
            throw new IllegalArgumentException("Crafting mastery XP must be non-negative: " + xp);
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        profile.addMasteryXp(discipline, xp);
        profileService.save(playerId);
        return profile.getTotalMasteryXp();
    }

    public int getCraftingMasteryXp(UUID playerId) {
        return profileService.createOrLoad(playerId).getTotalMasteryXp();
    }

    public int getCraftingMasteryXp(UUID playerId, PlayerRpgProfile.MasteryDiscipline discipline) {
        return profileService.createOrLoad(playerId).getMasteryXp(discipline);
    }

    public MasteryTier getMasteryTier(UUID playerId, PlayerRpgProfile.MasteryDiscipline discipline) {
        return MasteryTier.forXp(getCraftingMasteryXp(playerId, discipline));
    }

    public double getCraftedBonusRate(UUID playerId, PlayerRpgProfile.MasteryDiscipline discipline) {
        return getMasteryTier(playerId, discipline).craftedBonusRate();
    }

    public boolean grantAchievement(UUID playerId, String achievementId, int statBonus) {
        if (achievementId == null || achievementId.isBlank()) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        boolean added = profile.getAchievements().add(achievementId.trim());
        if (added) {
            if (statBonus > 0) {
                profile.grantStatPoints(statBonus);
            }
            profileService.save(playerId);
        }
        return added;
    }

    public Set<String> getAchievements(UUID playerId) {
        return Collections.unmodifiableSet(profileService.createOrLoad(playerId).getAchievements());
    }
}
