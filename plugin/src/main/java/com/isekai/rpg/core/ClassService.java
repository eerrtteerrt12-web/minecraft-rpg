package com.isekai.rpg.core;

import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Handles starter class selection, Tier-2/Tier-3 advancement, hidden class unlocking,
 * and delegates Codex / CraftingMastery tracking to InnerContentService.
 */
public final class ClassService {

    private final ProfileService profileService;
    private final InnerContentService innerContentService;

    public ClassService(ProfileService profileService, InnerContentService innerContentService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.innerContentService = Objects.requireNonNull(innerContentService, "innerContentService must not be null");
    }

    public boolean selectStarterClass(UUID playerId, String classId) {
        JobClass target = JobClass.fromAlias(classId);
        if (target == null || target.tier() != 1) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        profile.setJobClass(target);
        profile.setActiveClassId(classId.trim().toUpperCase(Locale.ROOT));
        profileService.save(playerId);
        return true;
    }

    public String getCurrentClass(UUID playerId) {
        return profileService.createOrLoad(playerId).getActiveClassId();
    }

    public JobClass getCurrentJobClass(UUID playerId) {
        return profileService.createOrLoad(playerId).getJobClass();
    }

    public boolean learnTrialSwordsman(UUID playerId) {
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        synchronized (profile) {
            if (profile.getJobClass() != null || !"NONE".equalsIgnoreCase(profile.getActiveClassId())
                    || profile.getLevel() < JobClass.SWORDSMAN.requiredLevel()) {
                return false;
            }
            profile.setJobClass(JobClass.SWORDSMAN);
            profile.setActiveClassId(JobClass.SWORDSMAN.name());
            try {
                profileService.save(playerId);
            } catch (IllegalStateException ex) {
                profile.setJobClass(null);
                profile.setActiveClassId("NONE");
                throw ex;
            }
            return true;
        }
    }

    public boolean resetToUnemployed(UUID playerId) {
        if (playerId == null) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        synchronized (profile) {
            profile.setJobClass(null);
            profile.setActiveClassId("NONE");
            profile.clearExtraStats();
            profile.setCurrentHp(Math.min(profile.getCurrentHp(), profile.humanMaxHp()));
            profile.setCurrentDefense(Math.min(profile.getCurrentDefense(), profile.maxDefense()));
            profileService.save(playerId);
            return true;
        }
    }

    public boolean advanceClass(UUID playerId, String targetClassId) {
        JobClass target = JobClass.fromAlias(targetClassId);
        if (target == null || (target.tier() != 2 && target.tier() != 3)) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        if (profile.getLevel() < target.requiredLevel()) {
            return false;
        }
        JobClass current = profile.getJobClass();
        if (target.parentClass() != null) {
            if (current == null || current != target.parentClass()) {
                return false;
            }
        }
        profile.setJobClass(target);
        profile.setActiveClassId(targetClassId.trim().toUpperCase(Locale.ROOT));
        profileService.save(playerId);
        return true;
    }

    public boolean unlockHiddenClass(UUID playerId, String hiddenClassId) {
        JobClass target = JobClass.fromAlias(hiddenClassId);
        if (target == null || !target.isHidden()) {
            return false;
        }
        if (target == JobClass.SSS_ARCHMAGE) {
            return qualifySssArchmage(playerId);
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        profile.setJobClass(target);
        profile.setActiveClassId(hiddenClassId.trim().toUpperCase(Locale.ROOT));
        if (target.unlockedHiddenStat() != null) {
            profile.putExtraStat(target.unlockedHiddenStat(), 1.0);
        }
        profileService.save(playerId);
        return true;
    }

    /** Records the tower's recognition, supplied by a trusted quest or story action. */
    public boolean recordCassianTrialRecognition(UUID playerId) {
        if (playerId == null || !profileService.hasPersistedProfile(playerId)) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        synchronized (profile) {
            if (profile.isCassianTrialRecognized()) {
                return true;
            }
            profile.setCassianTrialRecognized(true);
            try {
                profileService.save(playerId);
            } catch (IllegalStateException ex) {
                profile.setCassianTrialRecognized(false);
                throw ex;
            }
            return true;
        }
    }

    public boolean qualifySssArchmage(UUID playerId) {
        if (playerId == null || !profileService.hasPersistedProfile(playerId)) {
            return false;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        JobClass target = JobClass.SSS_ARCHMAGE;
        synchronized (profile) {
            JobClass current = profile.getJobClass();
            if (current == target) {
                return true;
            }
            if ((current != target.parentClass() && current != JobClass.GRAND_SAGE)
                    || profile.getLevel() < target.requiredLevel() || !profile.isCassianTrialRecognized()) {
                return false;
            }
            String previousClassId = profile.getActiveClassId();
            String authority = target.unlockedHiddenStat();
            Double previousAuthority = profile.getExtraStats().get(authority);
            profile.setJobClass(target);
            profile.setActiveClassId(target.name());
            profile.putExtraStat(authority, previousAuthority == null ? 1.0 : Math.max(1.0, previousAuthority));
            try {
                profileService.save(playerId);
            } catch (IllegalStateException ex) {
                profile.setJobClass(current);
                profile.setActiveClassId(previousClassId);
                if (previousAuthority == null) {
                    profile.removeExtraStat(authority);
                } else {
                    profile.putExtraStat(authority, previousAuthority);
                }
                throw ex;
            }
            return true;
        }
    }

    public Map<String, Double> getExtraStats(UUID playerId) {
        return profileService.createOrLoad(playerId).getExtraStats();
    }

    public boolean recordCodex(UUID playerId, String entryKey) {
        return innerContentService.recordCodex(playerId, entryKey);
    }

    public Collection<String> getCodexEntries(UUID playerId) {
        return innerContentService.getCodexEntries(playerId);
    }

    public int addCraftingMasteryXp(UUID playerId, int xp) {
        return innerContentService.addCraftingMasteryXp(playerId, xp);
    }

    public int getCraftingMasteryXp(UUID playerId) {
        return innerContentService.getCraftingMasteryXp(playerId);
    }
}
