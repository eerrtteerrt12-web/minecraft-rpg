package com.isekai.rpg.combat.pve;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java 3D Designed-Trajectory Telegraph Service (D3):
 * - Emits per-observer 0x86 S2C_TELEGRAPH_EVENT with shared prepStartTick/activeTick/totalPrepTicks
 * - Applies Reaction-based observerVisibleStartTick (0 visible ticks at very low Reaction)
 * - Applies Insight-based parryInfoLevel (0/1/2) and redacts parryable/parryTierRequired/vitalMask
 * - Emits cancelled=true immediately on active end, Critical Stagger, death, reset, or episode change.
 */
public final class TelegraphService {

    public static final double REACTION_ZERO_VISIBILITY_THRESHOLD = 4.0;
    public static final double REACTION_FULL_VISIBILITY_THRESHOLD = 18.0;

    public static final class ActiveTelegraphState {
        private final long telegraphId;
        private final long episodeGenId;
        private final UUID sourceEntityId;
        private final String patternId;
        private final int shapeType;
        private final float originX;
        private final float originY;
        private final float originZ;
        private final float facingYaw;
        private final float reach;
        private final float width;
        private final float arcDeg;
        private final long prepStartTick;
        private final long activeTick;
        private final long activeEndTick;
        private final int totalPrepTicks;
        private final boolean parryable;
        private final int parryTierRequired;
        private final int sourceExposedVitalMask;
        private volatile boolean cancelled;

        public ActiveTelegraphState(
                long telegraphId,
                long episodeGenId,
                UUID sourceEntityId,
                String patternId,
                int shapeType,
                float originX,
                float originY,
                float originZ,
                float facingYaw,
                float reach,
                float width,
                float arcDeg,
                long prepStartTick,
                long activeTick,
                long activeEndTick,
                boolean parryable,
                int parryTierRequired,
                int sourceExposedVitalMask
        ) {
            this.telegraphId = telegraphId;
            this.episodeGenId = episodeGenId;
            this.sourceEntityId = sourceEntityId;
            this.patternId = patternId != null ? patternId : "UNKNOWN";
            this.shapeType = shapeType;
            this.originX = originX;
            this.originY = originY;
            this.originZ = originZ;
            this.facingYaw = facingYaw;
            this.reach = clampReach(shapeType, reach);
            this.width = clampWidth(shapeType, width);
            this.arcDeg = clampArc(arcDeg);
            this.prepStartTick = prepStartTick;
            this.activeTick = Math.max(prepStartTick + 1L, activeTick);
            this.activeEndTick = Math.max(this.activeTick + 1L, activeEndTick);
            this.totalPrepTicks = (int) Math.max(1L, this.activeTick - this.prepStartTick);
            this.parryable = parryable;
            this.parryTierRequired = Math.max(0, Math.min(3, parryTierRequired));
            this.sourceExposedVitalMask = sourceExposedVitalMask;
        }

        public long telegraphId() { return telegraphId; }
        public long episodeGenId() { return episodeGenId; }
        public UUID sourceEntityId() { return sourceEntityId; }
        public String patternId() { return patternId; }
        public int shapeType() { return shapeType; }
        public float originX() { return originX; }
        public float originY() { return originY; }
        public float originZ() { return originZ; }
        public float facingYaw() { return facingYaw; }
        public float reach() { return reach; }
        public float width() { return width; }
        public float arcDeg() { return arcDeg; }
        public long prepStartTick() { return prepStartTick; }
        public long activeTick() { return activeTick; }
        public long activeEndTick() { return activeEndTick; }
        public int totalPrepTicks() { return totalPrepTicks; }
        public boolean parryable() { return parryable; }
        public int parryTierRequired() { return parryTierRequired; }
        public int sourceExposedVitalMask() { return sourceExposedVitalMask; }
        public boolean cancelled() { return cancelled; }

        public boolean containsPoint(double x, double y, double z, double bodyRadius) {
            if (cancelled) {
                return false;
            }
            if (Math.abs(y - originY) > 2.25) {
                return false;
            }
            double dx = x - originX;
            double dz = z - originZ;
            double rad = Math.max(0.0, bodyRadius);

            if (shapeType == CombatChannelConstants.TELEGRAPH_CIRCLE_AOE
                    || shapeType == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) {
                return Math.hypot(dx, dz) <= reach + rad;
            }

            double yawRad = Math.toRadians(facingYaw);
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            double rightX = Math.cos(yawRad);
            double rightZ = Math.sin(yawRad);
            double forward = dx * fwdX + dz * fwdZ;
            double lateral = dx * rightX + dz * rightZ;

            if (shapeType == CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR) {
                return forward >= -rad && forward <= reach + rad && Math.abs(lateral) <= (width * 0.5 + rad);
            }

            // TELEGRAPH_SWEEP_ARC
            double dist = Math.hypot(dx, dz);
            if (dist > reach + rad) {
                return false;
            }
            if (dist <= rad + 0.25) {
                return true;
            }
            double halfCos = Math.cos(Math.toRadians(arcDeg * 0.5));
            double dot = (dx * fwdX + dz * fwdZ) / dist;
            // Account for body radius widening the effective angular cone at distance dist
            double angularSlack = Math.min(0.35, rad / Math.max(0.5, dist));
            return dot >= Math.cos(Math.acos(Math.max(-1.0, Math.min(1.0, halfCos))) + angularSlack);
        }

        private static float clampReach(int shapeType, float rawReach) {
            float r = Float.isFinite(rawReach) ? rawReach : 2.0f;
            return switch (shapeType) {
                case CombatChannelConstants.TELEGRAPH_SWEEP_ARC -> Math.max(1.8f, r);
                case CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR -> Math.max(1.5f, r);
                default -> Math.max(1.2f, r);
            };
        }

        private static float clampWidth(int shapeType, float rawWidth) {
            float w = Float.isFinite(rawWidth) ? rawWidth : 1.6f;
            if (shapeType == CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR) {
                return Math.max(1.6f, w);
            }
            return Math.max(0.5f, w);
        }

        private static float clampArc(float rawArc) {
            float a = Float.isFinite(rawArc) ? rawArc : 100.0f;
            return Math.max(30.0f, Math.min(350.0f, a));
        }
    }

    private final AtomicLong idSeq = new AtomicLong(2L);
    private final Map<Long, ActiveTelegraphState> activeTelegraphs = new ConcurrentHashMap<>();
    private final List<ActiveTelegraphState> recentlyCancelled = Collections.synchronizedList(new ArrayList<>());

    public long nextTelegraphId() {
        return idSeq.getAndAdd(2L);
    }

    public long nextEvenTelegraphId() {
        return idSeq.getAndAdd(2L);
    }

    public ActiveTelegraphState registerTelegraph(
            long episodeGenId,
            UUID sourceEntityId,
            String patternId,
            int shapeType,
            double originX,
            double originY,
            double originZ,
            float facingYaw,
            double reach,
            double width,
            double arcDeg,
            long prepStartTick,
            int prepTicks,
            int activeTicks,
            boolean parryable,
            int parryTierRequired,
            int sourceExposedVitalMask
    ) {
        long tid = nextTelegraphId();
        long activeTick = prepStartTick + Math.max(1, prepTicks);
        long activeEndTick = activeTick + Math.max(1, activeTicks);
        ActiveTelegraphState state = new ActiveTelegraphState(
                tid,
                episodeGenId,
                sourceEntityId,
                patternId,
                shapeType,
                (float) originX,
                (float) originY,
                (float) originZ,
                facingYaw,
                (float) reach,
                (float) width,
                (float) arcDeg,
                prepStartTick,
                activeTick,
                activeEndTick,
                parryable,
                parryTierRequired,
                sourceExposedVitalMask
        );
        activeTelegraphs.put(tid, state);
        return state;
    }

    /**
     * Spawns telegraph(s) for a HamletIronGolemPattern. DUAL_OVERLAP creates two overlapping
     * zones with consecutive even and odd telegraphIds for solid + dashed rendering.
     */
    public List<ActiveTelegraphState> spawnPatternTelegraphs(
            long episodeGenId,
            UUID sourceEntityId,
            HamletIronGolemPattern pattern,
            double gx,
            double gy,
            double gz,
            float facingYaw,
            long prepStartTick,
            int sourceExposedVitalMask
    ) {
        Objects.requireNonNull(pattern, "pattern must not be null");
        long activeTick = prepStartTick + Math.max(1, pattern.preparationTicks());
        long activeEndTick = activeTick + Math.max(1, pattern.activeTicks());

        if (pattern.shapeType() == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) {
            long evenId = nextEvenTelegraphId();
            long oddId = evenId + 1L;
            double yawRad = Math.toRadians(facingYaw);
            double fwdX = -Math.sin(yawRad);
            double fwdZ = Math.cos(yawRad);
            double rightX = Math.cos(yawRad);
            double rightZ = Math.sin(yawRad);
            double fwdOff = 1.6;
            double latOff = 1.65;

            ActiveTelegraphState tA = new ActiveTelegraphState(
                    evenId, episodeGenId, sourceEntityId, pattern.id(),
                    CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP,
                    (float) (gx + fwdX * fwdOff - rightX * latOff), (float) gy, (float) (gz + fwdZ * fwdOff - rightZ * latOff),
                    facingYaw, (float) pattern.reach(), (float) pattern.width(), (float) pattern.arcDeg(),
                    prepStartTick, activeTick, activeEndTick,
                    pattern.parryable(), pattern.parryTierRequired(), sourceExposedVitalMask
            );
            ActiveTelegraphState tB = new ActiveTelegraphState(
                    oddId, episodeGenId, sourceEntityId, pattern.id(),
                    CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP,
                    (float) (gx + fwdX * fwdOff + rightX * latOff), (float) gy, (float) (gz + fwdZ * fwdOff + rightZ * latOff),
                    facingYaw, (float) pattern.reach(), (float) pattern.width(), (float) pattern.arcDeg(),
                    prepStartTick, activeTick, activeEndTick,
                    pattern.parryable(), pattern.parryTierRequired(), sourceExposedVitalMask
            );
            activeTelegraphs.put(evenId, tA);
            activeTelegraphs.put(oddId, tB);
            return List.of(tA, tB);
        }

        ActiveTelegraphState t = registerTelegraph(
                episodeGenId,
                sourceEntityId,
                pattern.id(),
                pattern.shapeType(),
                gx, gy, gz,
                facingYaw,
                pattern.reach(),
                pattern.width(),
                pattern.arcDeg(),
                prepStartTick,
                pattern.preparationTicks(),
                pattern.activeTicks(),
                pattern.parryable(),
                pattern.parryTierRequired(),
                sourceExposedVitalMask
        );
        return List.of(t);
    }

    /**
     * Spawns two explicit overlapping hazards at custom origins (e.g. Zone 4 origin_a / origin_b).
     */
    public List<ActiveTelegraphState> spawnDualOverlapAtOrigins(
            long episodeGenId,
            UUID sourceEntityId,
            String patternId,
            double ax, double ay, double az,
            double bx, double by, double bz,
            double radius,
            long prepStartTick,
            int prepTicks,
            int activeTicks,
            int exposedVitalMask
    ) {
        long evenId = nextEvenTelegraphId();
        long oddId = evenId + 1L;
        long activeTick = prepStartTick + Math.max(1, prepTicks);
        long activeEndTick = activeTick + Math.max(1, activeTicks);
        ActiveTelegraphState tA = new ActiveTelegraphState(
                evenId, episodeGenId, sourceEntityId, patternId,
                CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP,
                (float) ax, (float) ay, (float) az, 0f,
                (float) radius, (float) (radius * 2.0), 360f,
                prepStartTick, activeTick, activeEndTick,
                false, 0, exposedVitalMask
        );
        ActiveTelegraphState tB = new ActiveTelegraphState(
                oddId, episodeGenId, sourceEntityId, patternId,
                CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP,
                (float) bx, (float) by, (float) bz, 0f,
                (float) radius, (float) (radius * 2.0), 360f,
                prepStartTick, activeTick, activeEndTick,
                false, 0, exposedVitalMask
        );
        activeTelegraphs.put(evenId, tA);
        activeTelegraphs.put(oddId, tB);
        return List.of(tA, tB);
    }

    /**
     * Computes observerVisibleStartTick governed strictly by observer Reaction.
     * - High Reaction (>= 18): immediate visibility at prepStartTick (0 delay)
     * - Mid Reaction (4..18): partial delay while preserving common prepStartTick & activeTick
     * - Very Low Reaction (<= 4): returns activeTick + 3 (> activeTick + 2 -> 0 visible ticks)
     */
    public static long computeObserverVisibleStartTick(
            long prepStartTick,
            int totalPrepTicks,
            double observerReaction
    ) {
        int safePrep = Math.max(1, totalPrepTicks);
        long activeTick = prepStartTick + safePrep;
        if (!Double.isFinite(observerReaction) || observerReaction <= REACTION_ZERO_VISIBILITY_THRESHOLD) {
            return activeTick + 3L;
        }
        if (observerReaction >= REACTION_FULL_VISIBILITY_THRESHOLD) {
            return prepStartTick;
        }
        double ratio = (REACTION_FULL_VISIBILITY_THRESHOLD - observerReaction)
                / (REACTION_FULL_VISIBILITY_THRESHOLD - REACTION_ZERO_VISIBILITY_THRESHOLD);
        long delay = Math.round(safePrep * ratio * 0.85);
        delay = Math.max(1L, Math.min(safePrep - 1L, delay));
        return prepStartTick + delay;
    }

    /**
     * Computes observer-filtered 0x86 packet fields.
     * Returns null when not cancelled and observer's Reaction prevents seeing the telegraph before activeTick.
     */
    public S2cTelegraphEvent buildPacketForObserver(
            ActiveTelegraphState t,
            double observerReaction,
            double observerInsight,
            long currentServerTick
    ) {
        if (t == null) {
            return null;
        }
        long visibleStart = computeObserverVisibleStartTick(t.prepStartTick(), t.totalPrepTicks(), observerReaction);
        if (!t.cancelled() && (visibleStart >= t.activeTick() || currentServerTick < visibleStart)) {
            return null;
        }

        int parryInfoLevel;
        boolean outParryable;
        int outParryTier;
        int outVitalMask;

        if (!Double.isFinite(observerInsight)
                || observerInsight < CombatBalanceConfig.INSIGHT_PARTIAL_REVEAL_THRESHOLD) {
            parryInfoLevel = CombatChannelConstants.PARRY_INFO_NONE;
            outParryable = false;
            outParryTier = 0;
            outVitalMask = 0;
        } else if (observerInsight < CombatBalanceConfig.INSIGHT_FULL_REVEAL_THRESHOLD) {
            parryInfoLevel = CombatChannelConstants.PARRY_INFO_PARRYABLE;
            outParryable = t.parryable();
            outParryTier = t.parryable() ? 1 : 0;
            outVitalMask = 0;
        } else {
            parryInfoLevel = CombatChannelConstants.PARRY_INFO_TIER;
            outParryable = t.parryable();
            outParryTier = t.parryable() ? t.parryTierRequired() : 0;
            outVitalMask = VitalZoneResolver.resolveVisibleVitalMask(observerInsight, t.sourceExposedVitalMask());
        }

        return new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION,
                t.telegraphId(),
                t.episodeGenId(),
                t.patternId(),
                t.shapeType(),
                t.originX(),
                t.originY(),
                t.originZ(),
                t.facingYaw(),
                t.reach(),
                t.width(),
                t.arcDeg(),
                t.prepStartTick(),
                visibleStart,
                t.activeTick(),
                t.totalPrepTicks(),
                parryInfoLevel,
                outParryTier,
                outParryable,
                outVitalMask,
                t.cancelled()
        );
    }

    /**
     * Advances telegraphs at serverTick: cancels and removes any telegraph whose active window has ended.
     */
    public void tick(long currentServerTick) {
        List<Long> expiredIds = new ArrayList<>();
        for (ActiveTelegraphState t : activeTelegraphs.values()) {
            if (currentServerTick >= t.activeEndTick()) {
                expiredIds.add(t.telegraphId());
            }
        }
        for (Long id : expiredIds) {
            cancelTelegraph(id);
        }
    }

    public void cancelTelegraph(long telegraphId) {
        ActiveTelegraphState removed = activeTelegraphs.remove(telegraphId);
        if (removed != null && !removed.cancelled) {
            removed.cancelled = true;
            recentlyCancelled.add(removed);
        }
    }

    public int cancelTelegraphsForSource(UUID sourceEntityId) {
        if (sourceEntityId == null) {
            return 0;
        }
        int count = 0;
        List<Long> toCancel = new ArrayList<>();
        for (ActiveTelegraphState t : activeTelegraphs.values()) {
            if (sourceEntityId.equals(t.sourceEntityId())) {
                toCancel.add(t.telegraphId());
            }
        }
        for (Long id : toCancel) {
            cancelTelegraph(id);
            count++;
        }
        return count;
    }

    public void onEpisodeReset() {
        for (ActiveTelegraphState t : activeTelegraphs.values()) {
            t.cancelled = true;
            recentlyCancelled.add(t);
        }
        activeTelegraphs.clear();
    }

    public Collection<ActiveTelegraphState> activeTelegraphs() {
        return Collections.unmodifiableCollection(activeTelegraphs.values());
    }

    public List<ActiveTelegraphState> activeTelegraphsAffecting(double x, double y, double z, double bodyRadius) {
        List<ActiveTelegraphState> out = new ArrayList<>();
        for (ActiveTelegraphState t : activeTelegraphs.values()) {
            if (!t.cancelled() && t.containsPoint(x, y, z, bodyRadius)) {
                out.add(t);
            }
        }
        return out;
    }

    /**
     * Collects all S2cTelegraphEvent packets (active visible + newly cancelled) for one observer
     * at currentServerTick. Call drainCancelledAfterBroadcast() after broadcasting to all observers.
     */
    public List<S2cTelegraphEvent> collectPacketsForObserver(
            double observerReaction,
            double observerInsight,
            long currentServerTick
    ) {
        List<S2cTelegraphEvent> out = new ArrayList<>();
        for (ActiveTelegraphState t : activeTelegraphs.values()) {
            S2cTelegraphEvent ev = buildPacketForObserver(t, observerReaction, observerInsight, currentServerTick);
            if (ev != null) {
                out.add(ev);
            }
        }
        synchronized (recentlyCancelled) {
            for (ActiveTelegraphState cancelled : recentlyCancelled) {
                S2cTelegraphEvent ev = buildPacketForObserver(cancelled, observerReaction, observerInsight, currentServerTick);
                if (ev != null) {
                    out.add(ev);
                }
            }
        }
        return out;
    }

    public void clearBroadcastedCancellations() {
        recentlyCancelled.clear();
    }
}
