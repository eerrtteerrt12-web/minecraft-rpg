package com.isekai.rpg.combat.stat;

import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java 9-stat evaluator & runtime override manager (B7):
 * - Control = 0.70 * DEX + 0.15 * STR + 0.15 * AGI
 * - Temporary Control override & clear (V1 test tools)
 * - Frozen engagementAgi override slot (M3d PvP circles) without mutating PlayerRpgProfile
 * - NPC combatant stat sheets (server-controlled PvP humanoids / test dummies)
 * - Preserves PlayerRpgProfile.extraStats empty invariant for standard classes
 */
public final class CombatStatService {

    public static final class NpcCombatStats {
        private double str = 10.0;
        private double agi = 10.0;
        private double mana = 10.0;
        private double vit = 10.0;
        private double dex = 10.0;
        private double def = 10.0;
        private double reaction = 10.0;
        private double insight = 10.0;

        public NpcCombatStats() {
        }

        public NpcCombatStats(
                double str,
                double agi,
                double mana,
                double vit,
                double dex,
                double def,
                double reaction,
                double insight
        ) {
            this.str = clampStat(str);
            this.agi = clampStat(agi);
            this.mana = clampStat(mana);
            this.vit = clampStat(vit);
            this.dex = clampStat(dex);
            this.def = clampStat(def);
            this.reaction = clampStat(reaction);
            this.insight = clampStat(insight);
        }

        public double str() { return str; }
        public double agi() { return agi; }
        public double mana() { return mana; }
        public double vit() { return vit; }
        public double dex() { return dex; }
        public double def() { return def; }
        public double reaction() { return reaction; }
        public double insight() { return insight; }
    }

    private final ProfileService profileService;
    private final Map<UUID, Double> tempControlOverrides = new ConcurrentHashMap<>();
    private final Map<UUID, Double> engagementAgiOverrides = new ConcurrentHashMap<>();
    private final Map<UUID, NpcCombatStats> npcStatSheets = new ConcurrentHashMap<>();

    public CombatStatService(ProfileService profileService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
    }

    public static double computeDerivedControl(double dex, double str, double agi) {
        return 0.70 * clampStat(dex) + 0.15 * clampStat(str) + 0.15 * clampStat(agi);
    }

    public void registerNpcStatSheet(UUID npcId, NpcCombatStats sheet) {
        if (npcId != null && sheet != null) {
            npcStatSheets.put(npcId, sheet);
        }
    }

    public void unregisterNpcStatSheet(UUID npcId) {
        if (npcId != null) {
            npcStatSheets.remove(npcId);
        }
    }

    public boolean hasNpcStatSheet(UUID entityId) {
        return entityId != null && npcStatSheets.containsKey(entityId);
    }

    public void setTempControlOverride(UUID entityId, double controlValue) {
        if (entityId != null && Double.isFinite(controlValue)) {
            tempControlOverrides.put(entityId, Math.max(0.0, controlValue));
        }
    }

    public void clearTempControlOverride(UUID entityId) {
        if (entityId != null) {
            tempControlOverrides.remove(entityId);
        }
    }

    public void setEngagementAgiOverride(UUID entityId, double engagementAgi) {
        if (entityId != null && Double.isFinite(engagementAgi)) {
            engagementAgiOverrides.put(entityId, Math.max(1.0, engagementAgi));
        }
    }

    public void clearEngagementAgiOverride(UUID entityId) {
        if (entityId != null) {
            engagementAgiOverrides.remove(entityId);
        }
    }

    public void setTrialBaseStat(UUID entityId, CombatStatType stat, double value) {
        Objects.requireNonNull(entityId, "entityId must not be null");
        Objects.requireNonNull(stat, "stat must not be null");
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("Stat value must be finite: " + value);
        }
        if (stat == CombatStatType.CONTROL) {
            throw new IllegalArgumentException("CONTROL is derived; use setTempControlOverride instead");
        }
        double clamped = clampStat(value);
        NpcCombatStats npc = npcStatSheets.get(entityId);
        if (npc != null) {
            switch (stat) {
                case STR -> npc.str = clamped;
                case AGI -> npc.agi = clamped;
                case MANA -> npc.mana = clamped;
                case VIT -> npc.vit = clamped;
                case DEX -> npc.dex = clamped;
                case DEF -> npc.def = clamped;
                case REACTION -> npc.reaction = clamped;
                case INSIGHT -> npc.insight = clamped;
                case CONTROL -> {
                }
            }
            return;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(entityId);
        switch (stat) {
            case STR -> profile.setBaseStat(StatType.STR, clamped);
            case AGI -> profile.setBaseStat(StatType.AGI, clamped);
            case MANA -> profile.setBaseStat(StatType.MANA, clamped);
            case VIT -> {
                double oldMaxHp = profile.humanMaxHp();
                profile.setBaseStat(StatType.VIT, clamped);
                double newMaxHp = profile.humanMaxHp();
                if (newMaxHp > oldMaxHp) {
                    profile.setCurrentHp(Math.min(newMaxHp, profile.getCurrentHp() + (newMaxHp - oldMaxHp)));
                } else {
                    profile.setCurrentHp(Math.min(newMaxHp, profile.getCurrentHp()));
                }
            }
            case DEX -> profile.setBaseStat(StatType.DEX, clamped);
            case DEF -> {
                profile.setBaseStat(StatType.DEF, clamped);
                profile.setCurrentDefense(Math.min(profile.maxDefense(), profile.getCurrentDefense()));
            }
            case REACTION -> profile.setReaction(clamped);
            case INSIGHT -> profile.setInsight(clamped);
            case CONTROL -> {
            }
        }
        profileService.save(entityId);
    }

    public CombatStatSnapshot snapshot(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        double str;
        double agi;
        double mana;
        double vit;
        double dex;
        double def;
        double reaction;
        double insight;

        NpcCombatStats npc = npcStatSheets.get(entityId);
        if (npc != null) {
            str = npc.str;
            agi = npc.agi;
            mana = npc.mana;
            vit = npc.vit;
            dex = npc.dex;
            def = npc.def;
            reaction = npc.reaction;
            insight = npc.insight;
        } else {
            PlayerRpgProfile p = profileService.createOrLoad(entityId);
            str = p.getEffectiveStat(StatType.STR);
            agi = p.getEffectiveStat(StatType.AGI);
            mana = p.getEffectiveStat(StatType.MANA);
            vit = p.getEffectiveStat(StatType.VIT);
            dex = p.getEffectiveStat(StatType.DEX);
            def = p.getEffectiveStat(StatType.DEF);
            reaction = p.getReaction();
            insight = p.getInsight();
        }

        double effAgi = engagementAgiOverrides.getOrDefault(entityId, agi);
        double derivedControl = computeDerivedControl(dex, str, effAgi);
        Double ctrlOverride = tempControlOverrides.get(entityId);
        boolean overridden = ctrlOverride != null;
        double effectiveControl = overridden ? ctrlOverride : derivedControl;

        return new CombatStatSnapshot(
                str, agi, effAgi, mana, vit, dex, def, reaction,
                derivedControl, effectiveControl, overridden, insight
        );
    }

    public void clearEpisodeOverrides(UUID entityId) {
        if (entityId != null) {
            tempControlOverrides.remove(entityId);
            engagementAgiOverrides.remove(entityId);
        }
    }

    public void clearAllRuntimeOverrides() {
        tempControlOverrides.clear();
        engagementAgiOverrides.clear();
    }

    private static double clampStat(double v) {
        return Double.isFinite(v) ? Math.max(1.0, v) : PlayerRpgProfile.BASE_STAT_VALUE;
    }
}
