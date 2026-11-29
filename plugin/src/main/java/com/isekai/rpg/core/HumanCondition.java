package com.isekai.rpg.core;

/**
 * Human biological condition constraints (hunger, hydration, fatigue, well-fed bonus).
 */
public final class HumanCondition {

    public static final double MAX_HUNGER = 20.0;
    public static final double MAX_HYDRATION = 100.0;
    public static final double MAX_FATIGUE = 100.0;
    public static final int MAX_WELL_FED_SECONDS = 600;

    private double hunger;
    private double hydration;
    private double fatigue;
    private int wellFedSeconds;

    public HumanCondition() {
        this.hunger = MAX_HUNGER;
        this.hydration = MAX_HYDRATION;
        this.fatigue = 0.0;
        this.wellFedSeconds = 0;
    }

    public HumanCondition(double hunger, double hydration, double fatigue, int wellFedSeconds) {
        setHunger(hunger);
        setHydration(hydration);
        setFatigue(fatigue);
        setWellFedSeconds(wellFedSeconds);
    }

    public double getHunger() {
        return hunger;
    }

    public void setHunger(double hunger) {
        if (!Double.isFinite(hunger)) {
            return;
        }
        this.hunger = Math.max(0.0, Math.min(MAX_HUNGER, hunger));
    }

    public double getHydration() {
        return hydration;
    }

    public void setHydration(double hydration) {
        if (!Double.isFinite(hydration)) {
            return;
        }
        this.hydration = Math.max(0.0, Math.min(MAX_HYDRATION, hydration));
    }

    public double getFatigue() {
        return fatigue;
    }

    public void setFatigue(double fatigue) {
        if (!Double.isFinite(fatigue)) {
            return;
        }
        this.fatigue = Math.max(0.0, Math.min(MAX_FATIGUE, fatigue));
    }

    public int getWellFedSeconds() {
        return wellFedSeconds;
    }

    public void setWellFedSeconds(int wellFedSeconds) {
        this.wellFedSeconds = Math.max(0, Math.min(MAX_WELL_FED_SECONDS, wellFedSeconds));
    }

    public void applyExertion(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return;
        }
        setHunger(this.hunger - amount);
        setHydration(this.hydration - amount * 2.5);
        setFatigue(this.fatigue + amount * 2.0);
    }

    public void eatFood(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return;
        }
        setHunger(this.hunger + amount);
    }

    public void eatCookedFood(double amount, int wellFedDurationSeconds) {
        eatFood(amount);
        if (wellFedDurationSeconds > 0) {
            setWellFedSeconds(Math.max(this.wellFedSeconds, wellFedDurationSeconds));
        }
    }

    public void drinkWater(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) {
            return;
        }
        setHydration(this.hydration + amount);
    }

    public void rest(double fatigueReduction) {
        if (!Double.isFinite(fatigueReduction) || fatigueReduction <= 0.0) {
            return;
        }
        setFatigue(this.fatigue - fatigueReduction);
    }

    public void tickSeconds(int elapsedSeconds) {
        if (elapsedSeconds <= 0) {
            return;
        }
        if (wellFedSeconds > 0) {
            wellFedSeconds = Math.max(0, wellFedSeconds - elapsedSeconds);
        }
    }

    public boolean canNaturallyRecoverDefense() {
        return hunger > 6.0 && hydration > 20.0;
    }

    public boolean isStatPenalizedHunger() {
        return hunger <= 6.0;
    }

    public boolean isStatPenalizedHydration() {
        return hydration <= 20.0;
    }

    public boolean isStatPenalizedFatigue() {
        return fatigue >= 80.0;
    }

    public double foodRecoveryMultiplier() {
        return wellFedSeconds > 0 ? 1.5 : 1.0;
    }

    public double fatigueRecoveryMultiplier(boolean resting) {
        if (fatigue >= 80.0) {
            return 0.5;
        }
        return resting ? 2.0 : 1.0;
    }
}
