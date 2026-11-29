package com.isekai.rpg.combat.defense;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;

/**
 * Resolves observer-filtered vital visibility masks via Insight (C1) and
 * vital damage multipliers requiring physical vital sub-volume contact + DEX precision.
 */
public final class VitalZoneResolver {

    public static final int VITAL_BIT_HEAD = 0x01;
    public static final int VITAL_BIT_TORSO = 0x02;
    public static final int VITAL_BIT_LIMBS = 0x04;
    public static final int VITAL_BITS_ALL = VITAL_BIT_HEAD | VITAL_BIT_TORSO | VITAL_BIT_LIMBS;

    private VitalZoneResolver() {
    }

    /**
     * Computes server-side observer-filtered vitalMask for S2C_POSE_STREAM / telegraphs.
     * Insight only controls visual reveal; it NEVER grants damage without physical vital contact.
     */
    public static int resolveVisibleVitalMask(double observerInsight, int targetExposedMask) {
        int cleanMask = targetExposedMask & VITAL_BITS_ALL;
        if (cleanMask == 0 || !Double.isFinite(observerInsight)) {
            return 0;
        }
        if (observerInsight < CombatBalanceConfig.INSIGHT_PARTIAL_REVEAL_THRESHOLD) {
            return 0;
        }
        if (observerInsight < CombatBalanceConfig.INSIGHT_FULL_REVEAL_THRESHOLD) {
            if ((cleanMask & VITAL_BIT_HEAD) != 0) {
                return VITAL_BIT_HEAD;
            }
            return cleanMask & VITAL_BIT_TORSO;
        }
        return cleanMask;
    }

    /**
     * Returns 1.0 whenever realVitalHit is false (Insight visibility alone grants 0 vital bonus).
     * When a physical vital sub-volume is hit, scales with attacker DEX precision.
     */
    public static double computeVitalMultiplier(boolean realVitalHit, double attackerDex) {
        if (!realVitalHit) {
            return 1.0;
        }
        double safeDex = Double.isFinite(attackerDex) ? attackerDex : 10.0;
        double dexBonus = Math.min(
                CombatBalanceConfig.VITAL_DEX_BONUS_CAP,
                Math.max(0.0, (safeDex - 10.0) * CombatBalanceConfig.VITAL_DEX_BONUS_PER_POINT)
        );
        return CombatBalanceConfig.VITAL_BASE_MULTIPLIER + dexBonus;
    }
}
