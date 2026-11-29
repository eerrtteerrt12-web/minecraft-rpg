package com.isekai.rpg.combat.stagger;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.defense.ArmorGrade;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Stagger accumulation, VIT-governed decay, and Critical Stagger enforcement (C4).
 * Entering Critical Stagger triggers immediate action/buffer cancellation callbacks,
 * blocks combat/roll/dash/jump actions, and explicitly permits item usage.
 * Resets on episodeGenId reset and circle end while preserving across PvE interruptions.
 */
public final class StaggerService {

    public static final class StaggerState {
        private double currentStagger;
        private double threshold = CombatBalanceConfig.STAGGER_THRESHOLD_BASE;
        private boolean criticallyStaggered;
        private long criticalUntilTick = -1L;
        private long lastGainTick = -1L;

        public double currentStagger() { return currentStagger; }
        public double threshold() { return threshold; }
        public boolean criticallyStaggered() { return criticallyStaggered; }
        public long criticalUntilTick() { return criticalUntilTick; }
        public long lastGainTick() { return lastGainTick; }
    }

    private final Map<UUID, StaggerState> states = new ConcurrentHashMap<>();
    private volatile BiConsumer<UUID, Long> criticalStaggerTriggeredListener;

    public void setCriticalStaggerTriggeredListener(BiConsumer<UUID, Long> listener) {
        this.criticalStaggerTriggeredListener = listener;
    }

    public StaggerState getOrCreate(UUID entityId) {
        return states.computeIfAbsent(entityId, id -> new StaggerState());
    }

    public StaggerState get(UUID entityId) {
        return entityId == null ? null : states.get(entityId);
    }

    public void setThreshold(UUID entityId, double threshold) {
        if (entityId != null && Double.isFinite(threshold) && threshold > 0.0) {
            getOrCreate(entityId).threshold = threshold;
        }
    }

    public double getStagger(UUID entityId) {
        StaggerState st = entityId == null ? null : states.get(entityId);
        return st != null ? st.currentStagger : 0.0;
    }

    public double getStaggerThreshold(UUID entityId) {
        StaggerState st = entityId == null ? null : states.get(entityId);
        return st != null ? st.threshold : CombatBalanceConfig.STAGGER_THRESHOLD_BASE;
    }

    public boolean isCriticallyStaggered(UUID entityId) {
        StaggerState st = entityId == null ? null : states.get(entityId);
        return st != null && st.criticallyStaggered;
    }

    /**
     * Authoritative C4 rule: item consumption/usage remains permitted during Critical Stagger.
     */
    public boolean canUseItem(UUID entityId) {
        return true;
    }

    /**
     * Accumulates stagger from a landed hit (scaled by damage, attacker STR/powerGear,
     * vital/cross-counter/parry-followup flags vs target ArmorGrade/STR/traits).
     * Returns true if this hit caused entry into Critical Stagger.
     */
    public boolean accumulateFromHit(
            UUID targetId,
            double rawDamage,
            int attackerPowerGear,
            boolean vitalHit,
            boolean crossCounter,
            boolean parryFollowUp,
            CombatStatSnapshot attackerStats,
            CombatStatSnapshot targetStats,
            ArmorGrade targetArmor,
            double targetTraitResist,
            long serverTick
    ) {
        if (targetId == null || !Double.isFinite(rawDamage) || rawDamage <= 0.0) {
            return false;
        }
        StaggerState st = getOrCreate(targetId);
        if (st.criticallyStaggered) {
            return false;
        }
        CombatStatSnapshot atk = attackerStats != null ? attackerStats : CombatStatSnapshot.baseline();
        CombatStatSnapshot tgt = targetStats != null ? targetStats : CombatStatSnapshot.baseline();
        ArmorGrade grade = targetArmor != null ? targetArmor : ArmorGrade.NONE_SHIRT;
        double traitRes = (Double.isFinite(targetTraitResist) && targetTraitResist > 0.0) ? targetTraitResist : 1.0;

        int gear = Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, attackerPowerGear));
        double strScale = 1.0 + Math.max(0.0, atk.str() - 10.0) * 0.03;
        double baseGain = rawDamage * (1.8 + gear * 0.45) * strScale;
        if (vitalHit) {
            baseGain *= 1.25;
        }
        if (crossCounter) {
            baseGain *= 1.20;
        }
        if (parryFollowUp) {
            baseGain *= CombatBalanceConfig.PARRY_FOLLOWUP_STAGGER_BONUS;
        }

        double targetRes = (1.0 + Math.max(0.0, grade.amplification() - 1.0) * 0.25
                + Math.max(0.0, tgt.str() - 10.0) * 0.025) * traitRes;
        double delta = baseGain / Math.max(0.5, targetRes);
        return addStaggerDelta(targetId, st, delta, tgt, serverTick);
    }

    /**
     * Accumulates stagger on the weaker side of a Power Overwhelm blade clash (C2, C4).
     */
    public boolean accumulateFromPowerMismatchClash(
            UUID weakerId,
            double powerDeltaRatio,
            CombatStatSnapshot weakerStats,
            ArmorGrade targetArmor,
            double targetTraitResist,
            long serverTick
    ) {
        if (weakerId == null || !Double.isFinite(powerDeltaRatio) || powerDeltaRatio <= 0.0) {
            return false;
        }
        StaggerState st = getOrCreate(weakerId);
        if (st.criticallyStaggered) {
            return false;
        }
        CombatStatSnapshot tgt = weakerStats != null ? weakerStats : CombatStatSnapshot.baseline();
        ArmorGrade grade = targetArmor != null ? targetArmor : ArmorGrade.NONE_SHIRT;
        double traitRes = (Double.isFinite(targetTraitResist) && targetTraitResist > 0.0) ? targetTraitResist : 1.0;
        double targetRes = (1.0 + Math.max(0.0, grade.amplification() - 1.0) * 0.25
                + Math.max(0.0, tgt.str() - 10.0) * 0.025) * traitRes;
        double delta = (CombatBalanceConfig.POWER_CLASH_BASE_STAGGER * (1.0 + Math.min(2.0, powerDeltaRatio)))
                / Math.max(0.5, targetRes);
        return addStaggerDelta(weakerId, st, delta, tgt, serverTick);
    }

    private boolean addStaggerDelta(
            UUID entityId,
            StaggerState st,
            double delta,
            CombatStatSnapshot targetStats,
            long serverTick
    ) {
        if (!Double.isFinite(delta) || delta <= 0.0) {
            return false;
        }
        st.currentStagger = Math.min(st.threshold, st.currentStagger + delta);
        st.lastGainTick = serverTick;
        if (st.currentStagger + 1e-9 >= st.threshold) {
            st.currentStagger = st.threshold;
            st.criticallyStaggered = true;
            double vit = targetStats != null ? targetStats.vit() : 10.0;
            int dur = Math.max(12, CombatBalanceConfig.CRITICAL_STAGGER_DURATION_TICKS
                    - (int) Math.floor(Math.max(0.0, vit - 10.0) * 0.20));
            st.criticalUntilTick = serverTick + dur;
            BiConsumer<UUID, Long> listener = this.criticalStaggerTriggeredListener;
            if (listener != null) {
                listener.accept(entityId, serverTick);
            }
            return true;
        }
        return false;
    }

    public void tickEntity(UUID entityId, CombatStatSnapshot stats, long serverTick) {
        StaggerState st = entityId == null ? null : states.get(entityId);
        if (st == null) {
            return;
        }
        if (st.criticallyStaggered) {
            if (serverTick >= st.criticalUntilTick) {
                st.criticallyStaggered = false;
                st.currentStagger = 0.0;
                st.criticalUntilTick = -1L;
            }
            return;
        }
        if (st.currentStagger > 0.0 && serverTick > st.lastGainTick) {
            double vit = (stats != null && Double.isFinite(stats.vit())) ? stats.vit() : 10.0;
            double decayPerSec = CombatBalanceConfig.BASE_STAGGER_DECAY_PER_SEC
                    + Math.max(0.0, vit - 10.0) * CombatBalanceConfig.STAGGER_DECAY_PER_VIT;
            double decayPerTick = Math.max(0.05, decayPerSec * 0.05);
            st.currentStagger = Math.max(0.0, st.currentStagger - decayPerTick);
        }
    }

    public void onCircleEnd(UUID entityId) {
        resetEntity(entityId);
    }

    public void onPvpInterruptedByPve(UUID entityId) {
        // Authoritative C4/E4 contract: stagger is preserved during PvE interruption of PvP.
    }

    public void resetEntity(UUID entityId) {
        if (entityId == null) {
            return;
        }
        StaggerState st = states.get(entityId);
        if (st != null) {
            st.currentStagger = 0.0;
            st.criticallyStaggered = false;
            st.criticalUntilTick = -1L;
            st.lastGainTick = -1L;
        }
    }

    public boolean applyDirectStagger(UUID entityId, double delta, CombatStatSnapshot stats, long serverTick) {
        if (entityId == null || !Double.isFinite(delta) || delta <= 0.0) {
            return false;
        }
        StaggerState st = getOrCreate(entityId);
        if (st.criticallyStaggered) {
            return false;
        }
        return addStaggerDelta(entityId, st, delta, stats != null ? stats : CombatStatSnapshot.baseline(), serverTick);
    }

    public void remove(UUID entityId) {
        if (entityId != null) {
            states.remove(entityId);
        }
    }

    public void resetAllForEpisode() {
        states.clear();
    }
}
