package com.isekai.rpg.combat.gear;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java Speed/Power Gear (0..3), VIT shared stamina, fuel efficiency,
 * auto-downshift, 0-stamina tier-0 lock, and ~0.2s (4-tick) input buffer service (B1, B2).
 */
public final class GearStaminaService {

    public record GearChangeResult(
            boolean appliedNow,
            boolean buffered,
            boolean rejected,
            String reason,
            int speedGear,
            int powerGear,
            double stamina
    ) {
    }

    private final Map<UUID, GearStaminaState> states = new ConcurrentHashMap<>();

    public static double computeMaxStamina(double vit) {
        double safeVit = Double.isFinite(vit) ? Math.max(1.0, vit) : 10.0;
        double raw = CombatBalanceConfig.BASE_STAMINA_AT_VIT10 + (safeVit - 10.0) * CombatBalanceConfig.STAMINA_PER_VIT;
        return Math.max(CombatBalanceConfig.MIN_MAX_STAMINA, Math.min(CombatBalanceConfig.MAX_MAX_STAMINA, raw));
    }

    public static int computeMaxGearForStat(double statValue) {
        double v = Double.isFinite(statValue) ? statValue : 10.0;
        if (v < CombatBalanceConfig.GEAR_TIER1_STAT_REQ) {
            return 0;
        }
        if (v < CombatBalanceConfig.GEAR_TIER2_STAT_REQ) {
            return 1;
        }
        if (v < CombatBalanceConfig.GEAR_TIER3_STAT_REQ) {
            return 2;
        }
        return 3;
    }

    public static double computeFuelEfficiency(double statValue) {
        double v = Double.isFinite(statValue) ? statValue : 10.0;
        double eff = 1.0 - (v - 10.0) * 0.02;
        return Math.max(0.45, Math.min(1.35, eff));
    }

    public static double computeSpeedStepCost(double effectiveAgi) {
        return CombatBalanceConfig.SPEED_GEAR_STEP_UP_COST * computeFuelEfficiency(effectiveAgi);
    }

    public static double computeTickMaintenanceDrain(int speedGear, int powerGear, double effectiveAgi, double str) {
        int s = clampTier(speedGear);
        int p = clampTier(powerGear);
        double speedDrain = CombatBalanceConfig.BASE_MAINT_PER_SEC[s] * 0.05 * computeFuelEfficiency(effectiveAgi);
        double powerDrain = CombatBalanceConfig.BASE_MAINT_PER_SEC[p] * 0.05 * computeFuelEfficiency(str);
        return speedDrain + powerDrain;
    }

    public GearStaminaState getOrCreate(UUID entityId, CombatStatSnapshot stats) {
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        double maxStam = computeMaxStamina(s.vit());
        GearStaminaState state = states.computeIfAbsent(entityId, id -> new GearStaminaState(id, maxStam));
        state.setMaxStamina(maxStam);
        return state;
    }

    public GearStaminaState get(UUID entityId) {
        return entityId == null ? null : states.get(entityId);
    }

    public GearChangeResult handleGearDeltaCommand(
            UUID entityId,
            int speedDelta,
            int powerDelta,
            int reboundMeta,
            boolean actionLocked,
            boolean staggered,
            long frameEpisodeGenId,
            long currentEpisodeGenId,
            CombatStatSnapshot stats
    ) {
        return handleGearDeltaCommand(
                entityId, speedDelta, powerDelta, reboundMeta, actionLocked, staggered,
                frameEpisodeGenId, currentEpisodeGenId, stats, -1L
        );
    }

    public GearChangeResult handleGearDeltaCommand(
            UUID entityId,
            int speedDelta,
            int powerDelta,
            int reboundMeta,
            boolean actionLocked,
            boolean staggered,
            long frameEpisodeGenId,
            long currentEpisodeGenId,
            CombatStatSnapshot stats,
            long serverTick
    ) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (frameEpisodeGenId != currentEpisodeGenId) {
            state.clearBuffer();
            return new GearChangeResult(false, false, true, "STALE_EPISODE", state.speedGear(), state.powerGear(), state.stamina());
        }
        if (staggered) {
            state.clearBuffer();
            return new GearChangeResult(false, false, true, "STAGGERED", state.speedGear(), state.powerGear(), state.stamina());
        }
        if (speedDelta == 0 && powerDelta == 0) {
            return new GearChangeResult(false, false, false, "NO_OP", state.speedGear(), state.powerGear(), state.stamina());
        }

        if (actionLocked) {
            int baseSpeed = state.bufSpeedGear() >= 0 ? state.bufSpeedGear() : state.speedGear();
            int basePower = state.bufPowerGear() >= 0 ? state.bufPowerGear() : state.powerGear();
            int nextBufSpeed = speedDelta != 0 ? clampTier(baseSpeed + speedDelta) : state.bufSpeedGear();
            int nextBufPower = powerDelta != 0 ? clampTier(basePower + powerDelta) : state.bufPowerGear();
            state.setBuffer(nextBufSpeed, nextBufPower, CombatBalanceConfig.GEAR_BUFFER_TICKS, currentEpisodeGenId, reboundMeta);
            return new GearChangeResult(false, true, false, "BUFFERED", state.speedGear(), state.powerGear(), state.stamina());
        }

        int targetSpeed = speedDelta != 0 ? clampTier(state.speedGear() + speedDelta) : state.speedGear();
        int targetPower = powerDelta != 0 ? clampTier(state.powerGear() + powerDelta) : state.powerGear();
        return applyTargetGearsImmediate(state, targetSpeed, targetPower, stats, serverTick);
    }

    public GearChangeResult requestTargetGears(
            UUID entityId,
            int targetSpeed,
            int targetPower,
            boolean actionLocked,
            boolean staggered,
            long currentEpisodeGenId,
            CombatStatSnapshot stats
    ) {
        return requestTargetGears(
                entityId, targetSpeed, targetPower, actionLocked, staggered,
                currentEpisodeGenId, stats, -1L
        );
    }

    public GearChangeResult requestTargetGears(
            UUID entityId,
            int targetSpeed,
            int targetPower,
            boolean actionLocked,
            boolean staggered,
            long currentEpisodeGenId,
            CombatStatSnapshot stats,
            long serverTick
    ) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (staggered) {
            state.clearBuffer();
            return new GearChangeResult(false, false, true, "STAGGERED", state.speedGear(), state.powerGear(), state.stamina());
        }
        int clampedSpeed = clampTier(targetSpeed);
        int clampedPower = clampTier(targetPower);
        if (actionLocked) {
            state.setBuffer(clampedSpeed, clampedPower, CombatBalanceConfig.GEAR_BUFFER_TICKS, currentEpisodeGenId, 0);
            return new GearChangeResult(false, true, false, "BUFFERED", state.speedGear(), state.powerGear(), state.stamina());
        }
        return applyTargetGearsImmediate(state, clampedSpeed, clampedPower, stats, serverTick);
    }

    private GearChangeResult applyTargetGearsImmediate(
            GearStaminaState state,
            int targetSpeed,
            int targetPower,
            CombatStatSnapshot stats,
            long serverTick
    ) {
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        int speedCap = computeMaxGearForStat(s.effectiveCombatAgi());
        int powerCap = computeMaxGearForStat(s.str());

        if (state.zeroStaminaLocked()) {
            boolean tryingRaise = targetSpeed > 0 || targetPower > 0;
            state.setSpeedGear(0);
            state.setPowerGear(0);
            if (tryingRaise) {
                return new GearChangeResult(false, false, true, "ZERO_STAMINA_LOCK", 0, 0, state.stamina());
            }
            return new GearChangeResult(true, false, false, "LOCKED_AT_ZERO", 0, 0, state.stamina());
        }

        int desiredSpeed = Math.min(clampTier(targetSpeed), speedCap);
        int desiredPower = Math.min(clampTier(targetPower), powerCap);

        // Downshift first (0 cost)
        if (desiredSpeed < state.speedGear()) {
            state.setSpeedGear(desiredSpeed);
        }
        if (desiredPower < state.powerGear()) {
            if (serverTick >= 0L) {
                state.recordPowerDownshift(serverTick, state.powerGear());
            }
            state.setPowerGear(desiredPower);
        }

        // Step-up Speed Gear 1 tier at a time, charging stepCost per actual tier climbed
        double stepCost = computeSpeedStepCost(s.effectiveCombatAgi());
        boolean stepRejected = false;
        while (state.speedGear() < desiredSpeed) {
            if (state.stamina() + 1e-9 < stepCost) {
                stepRejected = true;
                break;
            }
            state.setStamina(state.stamina() - stepCost);
            state.setSpeedGear(state.speedGear() + 1);
        }

        // Step-up Power Gear (0 step cost, still requires > 0 stamina / unlocked)
        if (desiredPower > state.powerGear()) {
            if (state.stamina() <= 0.0) {
                stepRejected = true;
            } else {
                state.setPowerGear(desiredPower);
            }
        }

        if (state.stamina() <= 0.0) {
            triggerZeroStaminaLock(state);
        }
        String reason = stepRejected ? "PARTIAL_OR_INSUFFICIENT_STAMINA" : "APPLIED";
        return new GearChangeResult(!stepRejected, false, stepRejected && desiredSpeed > state.speedGear(), reason,
                state.speedGear(), state.powerGear(), state.stamina());
    }

    /**
     * Immediately applies any valid buffered gear input when the entity is unlocked (B2).
     */
    public boolean flushBufferIfUnlocked(
            UUID entityId,
            CombatStatSnapshot stats,
            boolean staggered,
            long episodeGenId
    ) {
        return flushBufferIfUnlocked(entityId, stats, staggered, episodeGenId, -1L);
    }

    public boolean flushBufferIfUnlocked(
            UUID entityId,
            CombatStatSnapshot stats,
            boolean staggered,
            long episodeGenId,
            long serverTick
    ) {
        if (entityId == null) {
            return false;
        }
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        GearStaminaState state = getOrCreate(entityId, s);
        if (staggered) {
            state.clearBuffer();
            return false;
        }
        if (!state.hasBufferedInput()) {
            return false;
        }
        if (state.bufEpisodeGenId() != episodeGenId) {
            state.clearBuffer();
            return false;
        }
        int tgtSpeed = state.bufSpeedGear() >= 0 ? state.bufSpeedGear() : state.speedGear();
        int tgtPower = state.bufPowerGear() >= 0 ? state.bufPowerGear() : state.powerGear();
        state.clearBuffer();
        applyTargetGearsImmediate(state, tgtSpeed, tgtPower, s, serverTick);
        return true;
    }

    /**
     * Advances 1 server tick (20 TPS):
     * 1. Flushes or ticks down the ~0.2s (4-tick) gear input buffer.
     * 2. Enforces AGI/STR caps (e.g. PvP engagementAgi clamp).
     * 3. Applies maintenance drain with auto-downshift or idle regen.
     */
    public void tick(
            UUID entityId,
            CombatStatSnapshot stats,
            boolean actionLocked,
            boolean staggered,
            boolean swinging,
            boolean dashing,
            long currentEpisodeGenId
    ) {
        tick(entityId, stats, actionLocked, staggered, swinging, dashing, currentEpisodeGenId, -1L);
    }

    public void tick(
            UUID entityId,
            CombatStatSnapshot stats,
            boolean actionLocked,
            boolean staggered,
            boolean swinging,
            boolean dashing,
            long currentEpisodeGenId,
            long serverTick
    ) {
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        GearStaminaState state = getOrCreate(entityId, s);

        if (staggered) {
            state.clearBuffer();
        } else if (!actionLocked) {
            flushBufferIfUnlocked(entityId, s, false, currentEpisodeGenId, serverTick);
        } else if (state.hasBufferedInput()) {
            if (state.bufEpisodeGenId() != currentEpisodeGenId) {
                state.clearBuffer();
            } else {
                int rem = state.bufRemTicks() - 1;
                if (rem <= 0) {
                    state.clearBuffer();
                } else {
                    state.setBufRemTicks(rem);
                }
            }
        }

        // Clamp tiers to current stat caps (e.g., if PvP engagementAgi lowered AGI)
        int speedCap = computeMaxGearForStat(s.effectiveCombatAgi());
        int powerCap = computeMaxGearForStat(s.str());
        if (state.speedGear() > speedCap) {
            state.setSpeedGear(speedCap);
        }
        if (state.powerGear() > powerCap) {
            state.setPowerGear(powerCap);
        }

        // Maintenance drain & auto-downshift
        if (state.speedGear() > 0 || state.powerGear() > 0) {
            double drain = computeTickMaintenanceDrain(state.speedGear(), state.powerGear(), s.effectiveCombatAgi(), s.str());
            if (state.stamina() >= drain) {
                state.setStamina(state.stamina() - drain);
                if (state.stamina() <= 1e-9) {
                    triggerZeroStaminaLock(state);
                }
            } else {
                // Auto-downshift highest gear first until affordable
                while ((state.speedGear() > 0 || state.powerGear() > 0)
                        && state.stamina() < computeTickMaintenanceDrain(state.speedGear(), state.powerGear(), s.effectiveCombatAgi(), s.str())) {
                    if (state.speedGear() >= state.powerGear() && state.speedGear() > 0) {
                        state.setSpeedGear(state.speedGear() - 1);
                    } else if (state.powerGear() > 0) {
                        state.setPowerGear(state.powerGear() - 1);
                    }
                }
                if (state.speedGear() == 0 && state.powerGear() == 0) {
                    // Couldn't sustain even tier 1 -> drain residual stamina to 0 and lock
                    triggerZeroStaminaLock(state);
                } else {
                    double reducedDrain = computeTickMaintenanceDrain(state.speedGear(), state.powerGear(), s.effectiveCombatAgi(), s.str());
                    state.setStamina(Math.max(0.0, state.stamina() - reducedDrain));
                    if (state.stamina() <= 1e-9) {
                        triggerZeroStaminaLock(state);
                    }
                }
            }
        } else if (!swinging && !dashing && !staggered) {
            // Idle stamina regeneration
            double regenPerSec = 8.0 + Math.max(0.0, s.vit() - 10.0) * 0.25;
            state.setStamina(state.stamina() + regenPerSec * 0.05);
            if (state.zeroStaminaLocked() && state.stamina() >= CombatBalanceConfig.ZERO_STAMINA_UNLOCK_THRESHOLD) {
                state.setZeroStaminaLocked(false);
            }
        }
    }

    public boolean canDash(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        return !state.zeroStaminaLocked() && state.stamina() + 1e-9 >= CombatBalanceConfig.DASH_STAMINA_COST;
    }

    /**
     * Consumes dash stamina (12) and lowers Speed Gear by 1 tier (B3).
     * Returns the pre-dash Speed Gear tier for dash speed scaling, or -1 if rejected.
     */
    public int consumeDashAndLowerSpeedGear(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (state.zeroStaminaLocked() || state.stamina() + 1e-9 < CombatBalanceConfig.DASH_STAMINA_COST) {
            return -1;
        }
        int launchGear = state.speedGear();
        state.setStamina(state.stamina() - CombatBalanceConfig.DASH_STAMINA_COST);
        if (state.speedGear() > 0) {
            state.setSpeedGear(state.speedGear() - 1);
        }
        if (state.stamina() <= 1e-9) {
            triggerZeroStaminaLock(state);
        }
        return launchGear;
    }

    public boolean tryConsumeAutoDodge(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (state.zeroStaminaLocked() || state.stamina() + 1e-9 < CombatBalanceConfig.AUTO_DODGE_STAMINA_COST) {
            return false;
        }
        state.setStamina(state.stamina() - CombatBalanceConfig.AUTO_DODGE_STAMINA_COST);
        if (state.stamina() <= 1e-9) {
            triggerZeroStaminaLock(state);
        }
        return true;
    }

    public void forceClearBufferOnStagger(UUID entityId) {
        GearStaminaState state = states.get(entityId);
        if (state != null) {
            state.clearBuffer();
        }
    }

    public float moveSpeedMultiplier(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (state.zeroStaminaLocked()) {
            return CombatBalanceConfig.ZERO_STAMINA_MOVE_MULTIPLIER;
        }
        return CombatBalanceConfig.MOVE_SPEED_BY_GEAR[clampTier(state.speedGear())];
    }

    public float actionSpeedMultiplier(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        if (state.zeroStaminaLocked()) {
            return 0.75f;
        }
        return CombatBalanceConfig.ACTION_SPEED_BY_GEAR[clampTier(state.speedGear())];
    }

    public float powerMultiplier(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        return CombatBalanceConfig.POWER_MULT_BY_GEAR[clampTier(state.powerGear())];
    }

    public void resetStaminaFull(UUID entityId, CombatStatSnapshot stats) {
        GearStaminaState state = getOrCreate(entityId, stats);
        state.setStamina(state.maxStamina());
        state.setZeroStaminaLocked(false);
        state.setSpeedGear(0);
        state.setPowerGear(0);
        state.clearBuffer();
        state.resetDownshiftTracking();
    }

    public void resetAllForEpisode() {
        for (GearStaminaState st : states.values()) {
            st.setSpeedGear(0);
            st.setPowerGear(0);
            st.setStamina(st.maxStamina());
            st.setZeroStaminaLocked(false);
            st.clearBuffer();
            st.resetDownshiftTracking();
        }
    }

    /**
     * Charges per-swing Power Gear exertion (0.0 at tier 0; scales with STR fuel efficiency) (C5).
     */
    public void consumePowerSwingStamina(UUID entityId, int powerGear, CombatStatSnapshot stats) {
        if (entityId == null || powerGear <= 0) {
            return;
        }
        int tier = clampTier(powerGear);
        double baseCost = CombatBalanceConfig.POWER_SWING_STAMINA_COST[tier];
        if (baseCost <= 0.0) {
            return;
        }
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        GearStaminaState state = getOrCreate(entityId, s);
        double cost = baseCost * computeFuelEfficiency(s.str());
        state.setStamina(Math.max(0.0, state.stamina() - cost));
        if (state.stamina() <= 1e-9) {
            triggerZeroStaminaLock(state);
        }
    }

    public void remove(UUID entityId) {
        if (entityId != null) {
            states.remove(entityId);
        }
    }

    private static void triggerZeroStaminaLock(GearStaminaState state) {
        state.setStamina(0.0);
        state.setSpeedGear(0);
        state.setPowerGear(0);
        state.setZeroStaminaLocked(true);
        state.clearBuffer();
    }

    private static int clampTier(int tier) {
        return Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, tier));
    }
}
