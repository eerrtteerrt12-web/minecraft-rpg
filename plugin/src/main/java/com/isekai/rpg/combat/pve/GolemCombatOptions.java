package com.isekai.rpg.combat.pve;

import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.util.List;

/**
 * Configurable trial options and Pattern Table for HAMLET_IRON_GOLEM (D1, D2, D5, M5 V1-2).
 */
public final class GolemCombatOptions {

    public enum EvadeLateralBias {
        AUTO,
        LEFT_OF_ATTACKER,
        RIGHT_OF_ATTACKER
    }

    private String lockedPatternId = null;
    private int heavyCleaveParryTierOverride = -1;
    private int golemPowerGearOverride = -1;
    private boolean weaponedVariant = false;
    private boolean baseFormDodgeAiEnabled = true;
    private boolean autoAttackEnabled = true;
    private boolean extendedBoundsEnabled = false;
    private EvadeLateralBias evadeLateralBias = EvadeLateralBias.AUTO;

    private double maxDefense = CombatBalanceConfig.GOLEM_DEFAULT_MAX_DEFENSE;
    private double shellHardness = CombatBalanceConfig.GOLEM_DEFAULT_SHELL_HARDNESS;
    private double staggerThreshold = CombatBalanceConfig.STAGGER_THRESHOLD_BASE;
    private double staggerResistance = 1.50;
    private int exposedVitalMask = VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO;

    private double str = 14.0;
    private double agi = 10.0;
    private double vit = 16.0;
    private double dex = 10.0;
    private double def = 16.0;
    private double reaction = 14.0;
    private double insight = 10.0;

    public String lockedPatternId() { return lockedPatternId; }
    public void setLockedPatternId(String lockedPatternId) {
        this.lockedPatternId = (lockedPatternId == null || lockedPatternId.isBlank()) ? null : lockedPatternId.trim();
    }

    public int heavyCleaveParryTierOverride() { return heavyCleaveParryTierOverride; }
    public void setHeavyCleaveParryTierOverride(int tier) {
        this.heavyCleaveParryTierOverride = tier < 0 ? -1 : Math.min(3, tier);
    }

    public int golemPowerGearOverride() { return golemPowerGearOverride; }
    public void setGolemPowerGearOverride(int gear) {
        this.golemPowerGearOverride = gear < 0 ? -1 : Math.min(CombatBalanceConfig.MAX_GEAR_TIER, gear);
    }

    public boolean weaponedVariant() { return weaponedVariant; }
    public void setWeaponedVariant(boolean weaponedVariant) { this.weaponedVariant = weaponedVariant; }

    public boolean baseFormDodgeAiEnabled() { return baseFormDodgeAiEnabled; }
    public void setBaseFormDodgeAiEnabled(boolean enabled) { this.baseFormDodgeAiEnabled = enabled; }

    public boolean autoAttackEnabled() { return autoAttackEnabled; }
    public void setAutoAttackEnabled(boolean enabled) { this.autoAttackEnabled = enabled; }

    public boolean extendedBoundsEnabled() { return extendedBoundsEnabled; }
    public void setExtendedBoundsEnabled(boolean enabled) { this.extendedBoundsEnabled = enabled; }

    public EvadeLateralBias evadeLateralBias() { return evadeLateralBias; }
    public void setEvadeLateralBias(EvadeLateralBias bias) {
        this.evadeLateralBias = bias != null ? bias : EvadeLateralBias.AUTO;
    }

    public double maxDefense() { return maxDefense; }
    public void setMaxDefense(double maxDefense) {
        if (Double.isFinite(maxDefense) && maxDefense > 0.0) {
            this.maxDefense = maxDefense;
        }
    }

    public double shellHardness() { return shellHardness; }
    public void setShellHardness(double shellHardness) {
        if (Double.isFinite(shellHardness)) {
            this.shellHardness = Math.max(0.0, Math.min(0.85, shellHardness));
        }
    }

    public double staggerThreshold() { return staggerThreshold; }
    public void setStaggerThreshold(double staggerThreshold) {
        if (Double.isFinite(staggerThreshold) && staggerThreshold > 0.0) {
            this.staggerThreshold = staggerThreshold;
        }
    }

    public double staggerResistance() { return staggerResistance; }
    public void setStaggerResistance(double staggerResistance) {
        if (Double.isFinite(staggerResistance) && staggerResistance >= 0.5) {
            this.staggerResistance = staggerResistance;
        }
    }

    public int exposedVitalMask() { return exposedVitalMask; }
    public void setExposedVitalMask(int exposedVitalMask) {
        this.exposedVitalMask = exposedVitalMask & VitalZoneResolver.VITAL_BITS_ALL;
    }

    public double str() { return str; }
    public void setStr(double str) { if (Double.isFinite(str)) this.str = Math.max(1.0, str); }

    public double agi() { return agi; }
    public void setAgi(double agi) { if (Double.isFinite(agi)) this.agi = Math.max(1.0, agi); }

    public double vit() { return vit; }
    public void setVit(double vit) { if (Double.isFinite(vit)) this.vit = Math.max(1.0, vit); }

    public double dex() { return dex; }
    public void setDex(double dex) { if (Double.isFinite(dex)) this.dex = Math.max(1.0, dex); }

    public double def() { return def; }
    public void setDef(double def) { if (Double.isFinite(def)) this.def = Math.max(1.0, def); }

    public double reaction() { return reaction; }
    public void setReaction(double reaction) { if (Double.isFinite(reaction)) this.reaction = Math.max(1.0, reaction); }

    public double insight() { return insight; }
    public void setInsight(double insight) { if (Double.isFinite(insight)) this.insight = Math.max(1.0, insight); }

    public HamletIronGolemPattern resolvePattern(HamletIronGolemPattern base) {
        HamletIronGolemPattern p = base != null ? base : HamletIronGolemPattern.FRONT_SMASH;
        if (HamletIronGolemPattern.HEAVY_CLEAVE.id().equals(p.id()) && heavyCleaveParryTierOverride >= 0) {
            p = p.withParryTierRequired(heavyCleaveParryTierOverride);
        }
        return p;
    }

    public int effectivePowerGear(HamletIronGolemPattern pattern) {
        if (golemPowerGearOverride >= 0) {
            return golemPowerGearOverride;
        }
        return pattern != null ? pattern.powerGear() : 1;
    }

    public static List<HamletIronGolemPattern> patternTable() {
        return HamletIronGolemPattern.allPatterns();
    }

    public void resetDefaults() {
        lockedPatternId = null;
        heavyCleaveParryTierOverride = -1;
        golemPowerGearOverride = -1;
        weaponedVariant = false;
        baseFormDodgeAiEnabled = true;
        autoAttackEnabled = true;
        extendedBoundsEnabled = false;
        evadeLateralBias = EvadeLateralBias.AUTO;
        maxDefense = CombatBalanceConfig.GOLEM_DEFAULT_MAX_DEFENSE;
        shellHardness = CombatBalanceConfig.GOLEM_DEFAULT_SHELL_HARDNESS;
        staggerThreshold = CombatBalanceConfig.STAGGER_THRESHOLD_BASE;
        staggerResistance = 1.50;
        exposedVitalMask = VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO;
        str = 14.0;
        agi = 10.0;
        vit = 16.0;
        dex = 10.0;
        def = 16.0;
        reaction = 14.0;
        insight = 10.0;
    }
}
