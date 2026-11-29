package com.isekai.rpg.combat.gear;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;

import java.util.UUID;

/**
 * Mutable per-entity gear, stamina, and 4-tick (~0.2s) input buffer state (B1, B2).
 */
public final class GearStaminaState {

    private final UUID entityId;
    private double stamina;
    private double maxStamina;
    private int speedGear;
    private int powerGear;
    private boolean zeroStaminaLocked;

    private int bufSpeedGear = -1;
    private int bufPowerGear = -1;
    private int bufRemTicks = 0;
    private long bufEpisodeGenId = 0L;
    private int lastReboundMeta = 0;
    private long lastPowerDownshiftTick = -1000L;
    private int lastPowerDownshiftFromTier = 0;

    public GearStaminaState(UUID entityId, double maxStamina) {
        this.entityId = entityId;
        this.maxStamina = maxStamina;
        this.stamina = maxStamina;
        this.speedGear = 0;
        this.powerGear = 0;
        this.zeroStaminaLocked = false;
    }

    public UUID entityId() {
        return entityId;
    }

    public double stamina() {
        return stamina;
    }

    public void setStamina(double stamina) {
        this.stamina = Math.max(0.0, Math.min(maxStamina, stamina));
    }

    public double maxStamina() {
        return maxStamina;
    }

    public void setMaxStamina(double maxStamina) {
        this.maxStamina = Math.max(CombatBalanceConfig.MIN_MAX_STAMINA, maxStamina);
        if (this.stamina > this.maxStamina) {
            this.stamina = this.maxStamina;
        }
    }

    public int speedGear() {
        return speedGear;
    }

    public void setSpeedGear(int speedGear) {
        this.speedGear = Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, speedGear));
    }

    public int powerGear() {
        return powerGear;
    }

    public void setPowerGear(int powerGear) {
        this.powerGear = Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, powerGear));
    }

    public boolean zeroStaminaLocked() {
        return zeroStaminaLocked;
    }

    public void setZeroStaminaLocked(boolean zeroStaminaLocked) {
        this.zeroStaminaLocked = zeroStaminaLocked;
    }

    public int bufSpeedGear() {
        return bufSpeedGear;
    }

    public int bufPowerGear() {
        return bufPowerGear;
    }

    public int bufRemTicks() {
        return bufRemTicks;
    }

    public long bufEpisodeGenId() {
        return bufEpisodeGenId;
    }

    public int lastReboundMeta() {
        return lastReboundMeta;
    }

    public boolean hasBufferedInput() {
        return bufRemTicks > 0 && (bufSpeedGear >= 0 || bufPowerGear >= 0);
    }

    public void setBuffer(int targetSpeedGear, int targetPowerGear, int remTicks, long episodeGenId, int reboundMeta) {
        this.bufSpeedGear = targetSpeedGear;
        this.bufPowerGear = targetPowerGear;
        this.bufRemTicks = Math.max(0, remTicks);
        this.bufEpisodeGenId = episodeGenId;
        this.lastReboundMeta = reboundMeta;
    }

    public void setBufRemTicks(int bufRemTicks) {
        this.bufRemTicks = Math.max(0, bufRemTicks);
    }

    public void clearBuffer() {
        this.bufSpeedGear = -1;
        this.bufPowerGear = -1;
        this.bufRemTicks = 0;
        this.bufEpisodeGenId = 0L;
    }

    public long lastPowerDownshiftTick() {
        return lastPowerDownshiftTick;
    }

    public int lastPowerDownshiftFromTier() {
        return lastPowerDownshiftFromTier;
    }

    public void recordPowerDownshift(long tick, int fromTier) {
        if (tick >= 0L) {
            this.lastPowerDownshiftTick = tick;
            this.lastPowerDownshiftFromTier = fromTier;
        }
    }

    public void resetDownshiftTracking() {
        this.lastPowerDownshiftTick = -1000L;
        this.lastPowerDownshiftFromTier = 0;
    }
}
