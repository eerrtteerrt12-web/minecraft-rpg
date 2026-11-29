package com.isekai.rpg.combat;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.defense.UnifiedDefenseService;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure-Java combat resolution service handling hit-location mapping, physical weight-scaled
 * knockback, attacker STR/hunger scaling, C5 soft/armored balance scaling, and UnifiedDefenseService integration.
 */
public class CombatResolverService {

    private static final double BASE_KNOCKBACK_FACTOR = 0.35;

    private final UnifiedDefenseService defenseService;
    private final DefaultUnifiedDefenseService defaultDefenseService;
    private final ProfileService profileService;
    private volatile CombatStatService statService;

    public CombatResolverService(
            UnifiedDefenseService defenseService,
            DefaultUnifiedDefenseService defaultDefenseService,
            ProfileService profileService
    ) {
        this.defenseService = Objects.requireNonNull(defenseService, "defenseService must not be null");
        this.defaultDefenseService = defaultDefenseService;
        this.profileService = profileService;
    }

    public void setStatService(CombatStatService statService) {
        this.statService = statService;
    }

    public HitLocation resolveHitLocation(double relativeY) {
        return HitLocationResolver.fromRatio(relativeY);
    }

    public double computeKnockbackMagnitude(double impactWeight, ArmorGrade armorGrade) {
        if (!Double.isFinite(impactWeight) || impactWeight <= 0.0) {
            return 0.0;
        }
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        double mag = (impactWeight * BASE_KNOCKBACK_FACTOR) / grade.amplification();
        if (Double.isNaN(mag)) {
            return 0.0;
        }
        return Double.isFinite(mag) ? Math.max(0.0, mag) : Double.MAX_VALUE;
    }

    public double computeKnockbackMagnitude(
            double impactWeight,
            ArmorGrade armorGrade,
            int attackerStr,
            int victimAgi,
            double victimFatigue,
            HitLocation location
    ) {
        if (!Double.isFinite(impactWeight) || impactWeight <= 0.0) {
            return 0.0;
        }
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        double strFactor = Math.max(0.5, 1.0 + (attackerStr - 10.0) * 0.02);
        double agiBrace = Math.max(0.55, 1.0 - Math.max(0, victimAgi - 10) * 0.01);
        double fatigueMult = (Double.isFinite(victimFatigue) && victimFatigue >= 80.0) ? 1.15 : 1.0;
        double locMult = location == HitLocation.HEAD ? 1.15 : (location == HitLocation.LIMBS ? 0.85 : 1.0);
        double combinedFactor = (BASE_KNOCKBACK_FACTOR * strFactor * locMult * agiBrace * fatigueMult) / grade.amplification();
        if (!Double.isFinite(combinedFactor)) {
            return 0.0;
        }
        double mag = impactWeight * combinedFactor;
        if (Double.isNaN(mag)) {
            return 0.0;
        }
        return Double.isFinite(mag) ? Math.max(0.0, mag) : Double.MAX_VALUE;
    }

    public double computeAttackerDamageMultiplier(UUID attackerId) {
        if (attackerId == null) {
            return 1.0;
        }
        CombatStatService stats = this.statService;
        if ((profileService == null || !profileService.hasPersistedProfile(attackerId))
                && stats != null && stats.hasNpcStatSheet(attackerId)) {
            double npcStr = stats.snapshot(attackerId).str();
            if (!Double.isFinite(npcStr)) {
                return 1.0;
            }
            return Math.max(0.2, 1.0 + (npcStr - 10.0) * 0.03);
        }
        if (profileService == null || !profileService.hasPersistedProfile(attackerId)) {
            return 1.0;
        }
        PlayerRpgProfile profile = profileService.createOrLoad(attackerId);
        double str = profile.getEffectiveStat(StatType.STR);
        if (!Double.isFinite(str)) {
            return 1.0;
        }
        double mult = Math.max(0.2, 1.0 + (str - 10.0) * 0.03);
        if (profile.getCondition().isStatPenalizedHunger()) {
            mult *= 0.80;
        }
        return Double.isFinite(mult) ? mult : 1.0;
    }

    /**
     * C5 Soft vs Armored Target Balance factor:
     * - Baseline (STR=10, AGI=10, speedGear=0, powerGear=0) on soft NONE_SHIRT returns 1.0.
     * - Soft direct-HP targets reward AGI + Speed Gear tempo.
     * - Armored / hard-shelled targets mitigate low-power hits and reward STR + Power Gear penetration.
     */
    public double computeBalanceTargetFactor(
            CombatStatSnapshot attackerStats,
            int speedGear,
            int powerGear,
            boolean targetHasDefensePool,
            ArmorGrade armorGrade,
            double shellHardness
    ) {
        CombatStatSnapshot s = attackerStats != null ? attackerStats : CombatStatSnapshot.baseline();
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        double safeHardness = Double.isFinite(shellHardness) ? Math.max(0.0, Math.min(0.85, shellHardness)) : 0.0;
        int sg = Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, speedGear));
        int pg = Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, powerGear));

        if (!targetHasDefensePool && grade == ArmorGrade.NONE_SHIRT && safeHardness <= 0.05) {
            double agiBonus = Math.max(0.0, s.effectiveCombatAgi() - 10.0) * 0.035;
            double sgBonus = sg * 0.12;
            return 1.0 + agiBonus + sgBonus;
        }

        double effHardness = Math.max(
                safeHardness,
                grade == ArmorGrade.HEAVY ? 0.35 : (grade == ArmorGrade.MEDIUM ? 0.20 : 0.0)
        );
        if (effHardness <= 0.05) {
            return 1.0;
        }

        double strFactor = Math.max(0.2, 1.0 + (s.str() - 10.0) * 0.03);
        double powerMult = CombatBalanceConfig.POWER_MULT_BY_GEAR[pg];
        double impactPower = powerMult * strFactor;
        if (impactPower < 1.35) {
            return Math.max(0.25, 1.0 - effHardness);
        }
        return 1.0 + Math.min(0.60, (impactPower - 1.35) * 0.45);
    }

    public DefenseHitResult resolveEnvironmentalDamage(
            UUID playerId,
            double rawDamage,
            String cause,
            ArmorGrade armorGrade
    ) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        HitLocation location = HitLocationResolver.fromCause(cause);
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        String sourceTag = (cause == null || cause.isBlank()) ? "ENV" : cause.trim().toUpperCase(Locale.ROOT);
        DefenseHitResult result = defenseService.applyHit(
                new DefenseHitRequest(playerId, rawDamage, location, sourceTag),
                grade
        );
        if (result.overflowHpDamage() > 0.0 && profileService != null) {
            profileService.applyDirectHpDamage(playerId, result.overflowHpDamage());
        }
        return result;
    }

    public DefenseHitResult processCombatHit(
            UUID attackerId,
            UUID targetId,
            double rawDamage,
            double relativeY,
            ArmorGrade armorGrade
    ) {
        Objects.requireNonNull(targetId, "targetId must not be null");
        HitLocation location = resolveHitLocation(relativeY);
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;
        double scaledDamage = rawDamage;
        if (Double.isFinite(rawDamage) && rawDamage > 0.0) {
            scaledDamage = rawDamage * computeAttackerDamageMultiplier(attackerId);
            if (!Double.isFinite(scaledDamage)) {
                scaledDamage = Double.MAX_VALUE;
            }
        }
        DefenseHitResult result = defenseService.applyHit(
                new DefenseHitRequest(targetId, scaledDamage, location, "COMBAT"),
                grade
        );
        if (result.overflowHpDamage() > 0.0 && profileService != null) {
            profileService.applyDirectHpDamage(targetId, result.overflowHpDamage());
        }
        if (defaultDefenseService != null) {
            defaultDefenseService.markCombatActivity(targetId);
            if (attackerId != null && (profileService == null || profileService.hasPersistedProfile(attackerId))) {
                defaultDefenseService.markCombatActivity(attackerId);
            }
        }
        return result;
    }
}
