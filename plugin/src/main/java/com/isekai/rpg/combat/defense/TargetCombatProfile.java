package com.isekai.rpg.combat.defense;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.defense.ArmorGrade;

import java.util.Objects;
import java.util.UUID;

/**
 * Runtime combat profile for non-player entities (Golem, PvP NPCs, soft mobs)
 * storing defense pool, armor grade, shell hardness, exposed vitals, and stagger resistance
 * in memory without touching ProfileService YAML persistence (C1, C5).
 */
public record TargetCombatProfile(
        UUID targetId,
        boolean hasDefensePool,
        double currentDefense,
        double maxDefense,
        ArmorGrade armorGrade,
        double shellHardness,
        int exposedVitalMask,
        double staggerResistance
) {

    public TargetCombatProfile {
        Objects.requireNonNull(targetId, "targetId must not be null");
        armorGrade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        maxDefense = Double.isFinite(maxDefense) ? Math.max(0.0, maxDefense) : 0.0;
        currentDefense = Double.isFinite(currentDefense) ? Math.max(0.0, Math.min(maxDefense, currentDefense)) : 0.0;
        shellHardness = Double.isFinite(shellHardness) ? Math.max(0.0, Math.min(0.85, shellHardness)) : 0.0;
        staggerResistance = Double.isFinite(staggerResistance) ? Math.max(0.5, staggerResistance) : 1.0;
    }

    public TargetCombatProfile withCurrentDefense(double nextDefense) {
        return new TargetCombatProfile(
                targetId,
                hasDefensePool,
                nextDefense,
                maxDefense,
                armorGrade,
                shellHardness,
                exposedVitalMask,
                staggerResistance
        );
    }

    public TargetCombatProfile resetToMaxDefense() {
        return withCurrentDefense(hasDefensePool ? maxDefense : 0.0);
    }

    public static TargetCombatProfile softDirectHp(UUID targetId) {
        return new TargetCombatProfile(
                targetId,
                false,
                0.0,
                0.0,
                ArmorGrade.NONE_SHIRT,
                0.0,
                VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO,
                1.0
        );
    }

    public static TargetCombatProfile ironGolem(UUID targetId) {
        return ironGolem(
                targetId,
                CombatBalanceConfig.GOLEM_DEFAULT_MAX_DEFENSE,
                CombatBalanceConfig.GOLEM_DEFAULT_SHELL_HARDNESS,
                VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO
        );
    }

    public static TargetCombatProfile ironGolem(
            UUID targetId,
            double maxDefense,
            double shellHardness,
            int exposedVitalMask
    ) {
        double safeMax = Double.isFinite(maxDefense) ? Math.max(1.0, maxDefense) : CombatBalanceConfig.GOLEM_DEFAULT_MAX_DEFENSE;
        return new TargetCombatProfile(
                targetId,
                true,
                safeMax,
                safeMax,
                ArmorGrade.HEAVY,
                shellHardness,
                exposedVitalMask,
                1.50
        );
    }

    public static TargetCombatProfile armoredEntity(
            UUID targetId,
            ArmorGrade armorGrade,
            double maxDefense,
            double shellHardness,
            int exposedVitalMask
    ) {
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.LIGHT;
        double safeMax = Double.isFinite(maxDefense) ? Math.max(1.0, maxDefense) : 60.0;
        double stagRes = 1.0 + Math.max(0.0, (grade.amplification() - 1.0) * 0.30);
        return new TargetCombatProfile(
                targetId,
                true,
                safeMax,
                safeMax,
                grade,
                shellHardness,
                exposedVitalMask,
                stagRes
        );
    }
}
