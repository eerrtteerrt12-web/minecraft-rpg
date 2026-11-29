package com.isekai.rpg.combat.pve;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.pve.TelegraphService.ActiveTelegraphState;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe.ProbeResult;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Pure-Java Physical Auto-Dodge & Manual Dodge Priority Service (D4):
 * - Evaluates threatening 3D telegraphs, Reaction eligibility, and AGI max move speed
 * - Computes safe exit path outside ALL active/overlapping hazards via TerrainSafetyProbe
 * - Computes lastDepartureTick = activeTick - ceil((distToSafe + margin) / agiMaxSpeedPerTick)
 *   (close = just-in-time narrow dodge; far = earlier departure)
 * - Consumes 10.0 stamina via GearStaminaService.tryConsumeAutoDodge
 * - Manual dodge (ROLL/DASH/JUMP) overrides/cancels auto-dodge for that attack
 * - Narrow auto-dodge & narrow manual dodge open Cross Counter window
 * - Fails with real hit + structured AutoDodgeFailureReason on wall/cliff/overlap/stamina/lock/reaction
 * - Emits 0x88 VFX_AUTO_DODGE (9) on auto-dodge trigger.
 */
public final class AutoDodgeService {

    public static final double DEFAULT_AUTO_DODGE_REACTION_THRESHOLD = 14.0;
    public static final int NARROW_DODGE_WINDOW_TICKS = 2;
    public static final float PLAYER_HALF_WIDTH = 0.30f;
    public static final float PLAYER_HEIGHT = 1.80f;

    public enum AutoDodgeFailureReason {
        NONE,
        REACTION_TOO_LOW,
        STAGGERED_OR_LOCKED,
        MANUAL_DODGE_OVERRIDE,
        INSUFFICIENT_STAMINA,
        WALL_BLOCKED,
        CLIFF_OR_AIR_DROP,
        OVERLAPPING_AOE_TRAPPED,
        NO_SAFE_EXIT
    }

    public record AutoDodgeDecision(
            UUID entityId,
            long telegraphId,
            long serverTick,
            boolean waitingToDepart,
            boolean dodged,
            boolean narrowDodge,
            AutoDodgeFailureReason failureReason,
            double stepX,
            double stepY,
            double stepZ,
            double targetExitX,
            double targetExitY,
            double targetExitZ,
            long lastDepartureTick,
            double staminaSpent
    ) {
    }

    private static final class ActiveDodgeMotion {
        final long primaryTelegraphId;
        final double targetX;
        final double targetY;
        final double targetZ;
        final double speedPerTick;
        final long minActiveTick;
        final boolean narrow;

        ActiveDodgeMotion(
                long primaryTelegraphId,
                double targetX,
                double targetY,
                double targetZ,
                double speedPerTick,
                long minActiveTick,
                boolean narrow
        ) {
            this.primaryTelegraphId = primaryTelegraphId;
            this.targetX = targetX;
            this.targetY = targetY;
            this.targetZ = targetZ;
            this.speedPerTick = speedPerTick;
            this.minActiveTick = minActiveTick;
            this.narrow = narrow;
        }
    }

    private record ExitPathSearch(
            boolean found,
            double exitX,
            double exitZ,
            double distance,
            AutoDodgeFailureReason failureReason
    ) {
    }

    private final GearStaminaService gearService;
    private final TelegraphService telegraphService;

    private final Map<UUID, Set<Long>> manualOverrideTelegraphs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Long>> triggeredAutoDodgeTelegraphs = new ConcurrentHashMap<>();
    private final Map<UUID, Set<Long>> triggeredAutoDodgePvpAttacks = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastPaperEvalTick = new ConcurrentHashMap<>();
    private final Map<UUID, ActiveDodgeMotion> activeMotions = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastAutoDodgeTick = new ConcurrentHashMap<>();
    private final List<AutoDodgeDecision> decisionLog = Collections.synchronizedList(new ArrayList<>());

    private volatile double reactionThreshold = DEFAULT_AUTO_DODGE_REACTION_THRESHOLD;
    private volatile BiConsumer<UUID, Long> crossCounterOpener = (id, tick) -> {};
    private volatile Consumer<S2cCombatVfxEvent> vfxSink = ev -> {};
    private volatile LongSupplier episodeGenIdSupplier = () -> 1L;
    private volatile Consumer<AutoDodgeDecision> decisionSink = d -> {};

    public AutoDodgeService(GearStaminaService gearService, TelegraphService telegraphService) {
        this.gearService = Objects.requireNonNull(gearService, "gearService must not be null");
        this.telegraphService = Objects.requireNonNull(telegraphService, "telegraphService must not be null");
    }

    public void setReactionThreshold(double reactionThreshold) {
        if (Double.isFinite(reactionThreshold)) {
            this.reactionThreshold = reactionThreshold;
        }
    }

    public double reactionThreshold() {
        return reactionThreshold;
    }

    public void setCrossCounterOpener(BiConsumer<UUID, Long> crossCounterOpener) {
        this.crossCounterOpener = crossCounterOpener != null ? crossCounterOpener : (id, tick) -> {};
    }

    public void setVfxSink(Consumer<S2cCombatVfxEvent> vfxSink) {
        this.vfxSink = vfxSink != null ? vfxSink : ev -> {};
    }

    public void setEpisodeGenIdSupplier(LongSupplier episodeGenIdSupplier) {
        this.episodeGenIdSupplier = episodeGenIdSupplier != null ? episodeGenIdSupplier : () -> 1L;
    }

    public void setDecisionSink(Consumer<AutoDodgeDecision> decisionSink) {
        this.decisionSink = decisionSink != null ? decisionSink : d -> {};
    }

    public static double computeAgiMaxSpeedPerTick(CombatStatSnapshot stats) {
        double agi = stats != null ? stats.effectiveCombatAgi() : 10.0;
        int maxGear = GearStaminaService.computeMaxGearForStat(agi);
        float maxMoveMult = CombatBalanceConfig.MOVE_SPEED_BY_GEAR[maxGear];
        double agiBonus = Math.max(0.0, agi - 10.0) * 0.008;
        return 0.22 * maxMoveMult + agiBonus;
    }

    /**
     * Called when a manual dodge (ROLL, DASH, JUMP) starts. Suppresses auto-dodge for all
     * currently threatening telegraphs and opens Cross Counter if executed within the narrow window.
     */
    public boolean onManualDodgeStarted(
            UUID entityId,
            double px,
            double py,
            double pz,
            long serverTick
    ) {
        if (entityId == null) {
            return false;
        }
        activeMotions.remove(entityId);
        List<ActiveTelegraphState> threats = telegraphService.activeTelegraphsAffecting(
                px, py, pz, PLAYER_HALF_WIDTH + 0.15);
        if (threats.isEmpty()) {
            return false;
        }
        boolean narrowManualDodge = false;
        Set<Long> suppressed = manualOverrideTelegraphs.computeIfAbsent(entityId, id -> ConcurrentHashMap.newKeySet());
        for (ActiveTelegraphState t : threats) {
            suppressed.add(t.telegraphId());
            long ticksToActive = t.activeTick() - serverTick;
            if (ticksToActive >= 0L && ticksToActive <= NARROW_DODGE_WINDOW_TICKS) {
                narrowManualDodge = true;
            }
            recordDecision(new AutoDodgeDecision(
                    entityId, t.telegraphId(), serverTick,
                    false, false, false, AutoDodgeFailureReason.MANUAL_DODGE_OVERRIDE,
                    px, py, pz, px, py, pz, t.activeTick(), 0.0
            ));
        }
        if (narrowManualDodge) {
            crossCounterOpener.accept(entityId, serverTick);
        }
        return narrowManualDodge;
    }

    public boolean isManuallyOverridden(UUID entityId, long telegraphId) {
        Set<Long> set = entityId == null ? null : manualOverrideTelegraphs.get(entityId);
        return set != null && set.contains(telegraphId);
    }

    public boolean hasAutoDodgedAny(UUID entityId, List<ActiveTelegraphState> telegraphs) {
        if (entityId == null || telegraphs == null || telegraphs.isEmpty()) {
            return false;
        }
        Set<Long> dodged = triggeredAutoDodgeTelegraphs.get(entityId);
        if (dodged == null || dodged.isEmpty()) {
            return false;
        }
        for (ActiveTelegraphState t : telegraphs) {
            if (t != null && dodged.contains(t.telegraphId())) {
                return true;
            }
        }
        return false;
    }

    public void markPaperEvaluated(UUID entityId, long serverTick) {
        if (entityId != null) {
            lastPaperEvalTick.put(entityId, serverTick);
        }
    }

    public boolean wasPaperEvaluated(UUID entityId, long serverTick) {
        Long t = entityId == null ? null : lastPaperEvalTick.get(entityId);
        return t != null && t == serverTick;
    }

    /**
     * Evaluates physical auto-dodge for a defender at (px, py, pz) on serverTick.
     * Returns null if no active telegraph currently threatens the defender.
     */
    public AutoDodgeDecision evaluateTick(
            UUID entityId,
            CombatStatSnapshot stats,
            double px,
            double py,
            double pz,
            boolean staggeredOrLocked,
            long serverTick,
            TerrainSafetyProbe terrainProbe
    ) {
        if (entityId == null) {
            return null;
        }
        TerrainSafetyProbe probe = terrainProbe != null ? terrainProbe : TerrainSafetyProbe.flat(py);
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();

        // Continue an already-started physical auto-dodge path
        ActiveDodgeMotion active = activeMotions.get(entityId);
        if (active != null) {
            double rem = Math.hypot(active.targetX - px, active.targetZ - pz);
            if (rem <= 0.05 || serverTick > active.minActiveTick + 1L) {
                activeMotions.remove(entityId);
            } else {
                double step = Math.min(rem, active.speedPerTick);
                double nx = px + ((active.targetX - px) / rem) * step;
                double nz = pz + ((active.targetZ - pz) / rem) * step;
                ProbeResult pr = probe.probePath(px, py, pz, nx, py, nz, PLAYER_HALF_WIDTH, PLAYER_HEIGHT);
                if (pr != ProbeResult.SAFE) {
                    activeMotions.remove(entityId);
                    AutoDodgeFailureReason reason = pr == ProbeResult.CLIFF_OR_AIR_DROP
                            ? AutoDodgeFailureReason.CLIFF_OR_AIR_DROP
                            : AutoDodgeFailureReason.WALL_BLOCKED;
                    AutoDodgeDecision fail = new AutoDodgeDecision(
                            entityId, active.primaryTelegraphId, serverTick,
                            false, false, false, reason,
                            px, py, pz, active.targetX, active.targetY, active.targetZ,
                            serverTick, 0.0
                    );
                    recordDecision(fail);
                    return fail;
                }
                if (Math.hypot(active.targetX - nx, active.targetZ - nz) <= 0.05) {
                    activeMotions.remove(entityId);
                }
                AutoDodgeDecision cont = new AutoDodgeDecision(
                        entityId, active.primaryTelegraphId, serverTick,
                        false, true, active.narrow, AutoDodgeFailureReason.NONE,
                        nx, py, nz, active.targetX, active.targetY, active.targetZ,
                        serverTick, 0.0
                );
                recordDecision(cont);
                return cont;
            }
        }

        List<ActiveTelegraphState> rawThreats = telegraphService.activeTelegraphsAffecting(px, py, pz, PLAYER_HALF_WIDTH);
        if (rawThreats.isEmpty()) {
            return null;
        }
        Set<Long> alreadyDodged = triggeredAutoDodgeTelegraphs.get(entityId);
        List<ActiveTelegraphState> threats;
        if (alreadyDodged != null && !alreadyDodged.isEmpty()) {
            threats = new ArrayList<>(rawThreats.size());
            for (ActiveTelegraphState t : rawThreats) {
                if (!alreadyDodged.contains(t.telegraphId())) {
                    threats.add(t);
                }
            }
            if (threats.isEmpty()) {
                return null;
            }
        } else {
            threats = rawThreats;
        }

        ActiveTelegraphState earliest = threats.get(0);
        for (ActiveTelegraphState t : threats) {
            if (t.activeTick() < earliest.activeTick()) {
                earliest = t;
            }
        }
        long minActiveTick = earliest.activeTick();

        // 1. Manual dodge override priority
        for (ActiveTelegraphState t : threats) {
            if (isManuallyOverridden(entityId, t.telegraphId())) {
                AutoDodgeDecision overridden = new AutoDodgeDecision(
                        entityId, t.telegraphId(), serverTick,
                        false, false, false, AutoDodgeFailureReason.MANUAL_DODGE_OVERRIDE,
                        px, py, pz, px, py, pz, minActiveTick, 0.0
                );
                recordDecision(overridden);
                return overridden;
            }
        }

        // 2. Reaction eligibility & visibility
        long visibleStart = TelegraphService.computeObserverVisibleStartTick(
                earliest.prepStartTick(), earliest.totalPrepTicks(), s.reaction());
        if (s.reaction() < reactionThreshold || serverTick < visibleStart) {
            AutoDodgeDecision lowReact = new AutoDodgeDecision(
                    entityId, earliest.telegraphId(), serverTick,
                    false, false, false, AutoDodgeFailureReason.REACTION_TOO_LOW,
                    px, py, pz, px, py, pz, minActiveTick, 0.0
            );
            recordDecision(lowReact);
            return lowReact;
        }

        // 3. Stagger / Action Pause / Deflected Recovery / Skill Dodge Lock
        if (staggeredOrLocked) {
            AutoDodgeDecision locked = new AutoDodgeDecision(
                    entityId, earliest.telegraphId(), serverTick,
                    false, false, false, AutoDodgeFailureReason.STAGGERED_OR_LOCKED,
                    px, py, pz, px, py, pz, minActiveTick, 0.0
            );
            recordDecision(locked);
            return locked;
        }

        // 4. Safe exit path & lastDepartureTick from AGI max speed
        double agiSpeed = computeAgiMaxSpeedPerTick(s);
        ExitPathSearch search = findSafeExitPath(px, py, pz, threats, probe);
        if (!search.found()) {
            AutoDodgeDecision blocked = new AutoDodgeDecision(
                    entityId, earliest.telegraphId(), serverTick,
                    false, false, false, search.failureReason(),
                    px, py, pz, px, py, pz, minActiveTick, 0.0
            );
            recordDecision(blocked);
            return blocked;
        }

        double margin = 0.05;
        int requiredTicks = Math.max(1, (int) Math.ceil((search.distance() + margin) / Math.max(0.15, agiSpeed)));
        long lastDepartureTick = minActiveTick - requiredTicks;

        if (serverTick < lastDepartureTick) {
            // Waiting for the calculated last moment before active hit
            return new AutoDodgeDecision(
                    entityId, earliest.telegraphId(), serverTick,
                    true, false, false, AutoDodgeFailureReason.NONE,
                    px, py, pz, search.exitX(), py, search.exitZ(), lastDepartureTick, 0.0
            );
        }

        // 5. Consume 10.0 stamina via GearStaminaService
        if (!gearService.tryConsumeAutoDodge(entityId, s)) {
            AutoDodgeDecision noStam = new AutoDodgeDecision(
                    entityId, earliest.telegraphId(), serverTick,
                    false, false, false, AutoDodgeFailureReason.INSUFFICIENT_STAMINA,
                    px, py, pz, search.exitX(), py, search.exitZ(), lastDepartureTick, 0.0
            );
            recordDecision(noStam);
            return noStam;
        }

        // 6. Execute physical step along safe exit & open narrow Cross Counter if just-in-time
        double step = Math.min(search.distance(), agiSpeed);
        double dirX = search.distance() > 1e-6 ? (search.exitX() - px) / search.distance() : 0.0;
        double dirZ = search.distance() > 1e-6 ? (search.exitZ() - pz) / search.distance() : 0.0;
        double nx = px + dirX * step;
        double nz = pz + dirZ * step;

        boolean narrow = (minActiveTick - serverTick) <= NARROW_DODGE_WINDOW_TICKS;
        if (narrow) {
            crossCounterOpener.accept(entityId, serverTick);
        }
        if (Math.hypot(search.exitX() - nx, search.exitZ() - nz) > 0.05) {
            activeMotions.put(entityId, new ActiveDodgeMotion(
                    earliest.telegraphId(), search.exitX(), py, search.exitZ(), agiSpeed, minActiveTick, narrow));
        }
        Set<Long> dodgedSet = triggeredAutoDodgeTelegraphs.computeIfAbsent(entityId, id -> ConcurrentHashMap.newKeySet());
        for (ActiveTelegraphState t : threats) {
            dodgedSet.add(t.telegraphId());
        }
        lastAutoDodgeTick.put(entityId, serverTick);

        vfxSink.accept(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION,
                serverTick,
                episodeGenIdSupplier.getAsLong(),
                CombatChannelConstants.VFX_AUTO_DODGE,
                (float) nx, (float) (py + 0.9), (float) nz,
                (float) dirX, 0f, (float) dirZ,
                narrow ? 1.25f : 1.0f,
                0,
                entityId
        ));

        AutoDodgeDecision success = new AutoDodgeDecision(
                entityId, earliest.telegraphId(), serverTick,
                false, true, narrow, AutoDodgeFailureReason.NONE,
                nx, py, nz, search.exitX(), py, search.exitZ(),
                lastDepartureTick, CombatBalanceConfig.AUTO_DODGE_STAMINA_COST
        );
        recordDecision(success);
        return success;
    }

    private ExitPathSearch findSafeExitPath(
            double px,
            double py,
            double pz,
            List<ActiveTelegraphState> threats,
            TerrainSafetyProbe probe
    ) {
        ActiveTelegraphState primary = threats.get(0);
        double awayX = px - primary.originX();
        double awayZ = pz - primary.originZ();
        double baseAngle = (Math.hypot(awayX, awayZ) > 0.05)
                ? Math.atan2(awayZ, awayX)
                : Math.toRadians(primary.facingYaw());

        boolean sawWallBlocked = false;
        boolean sawCliffDrop = false;
        boolean sawOverlappingAoeBlock = false;

        double bestDist = Double.POSITIVE_INFINITY;
        double bestX = px;
        double bestZ = pz;

        int dirCount = 16;
        for (int d = 0; d < dirCount; d++) {
            double ang = baseAngle + (Math.PI * 2.0 * d) / dirCount;
            double ux = Math.cos(ang);
            double uz = Math.sin(ang);

            for (double dist = 0.25; dist <= 5.5; dist += 0.20) {
                double cx = px + ux * dist;
                double cz = pz + uz * dist;

                ProbeResult pr = probe.probePath(px, py, pz, cx, py, cz, PLAYER_HALF_WIDTH, PLAYER_HEIGHT);
                if (pr == ProbeResult.WALL_BLOCKED) {
                    sawWallBlocked = true;
                    break; // further along this ray hits same wall
                }
                if (pr == ProbeResult.CLIFF_OR_AIR_DROP) {
                    sawCliffDrop = true;
                    continue;
                }

                boolean outsidePrimary = !primary.containsPoint(cx, py, cz, PLAYER_HALF_WIDTH);
                boolean outsideAll = telegraphService.activeTelegraphsAffecting(cx, py, cz, PLAYER_HALF_WIDTH).isEmpty();
                if (outsideAll) {
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestX = cx;
                        bestZ = cz;
                    }
                    break;
                } else if (outsidePrimary) {
                    sawOverlappingAoeBlock = true;
                }
            }
        }

        if (Double.isFinite(bestDist)) {
            return new ExitPathSearch(true, bestX, bestZ, bestDist, AutoDodgeFailureReason.NONE);
        }

        AutoDodgeFailureReason reason;
        if (sawOverlappingAoeBlock) {
            reason = AutoDodgeFailureReason.OVERLAPPING_AOE_TRAPPED;
        } else if (sawCliffDrop && !sawWallBlocked) {
            reason = AutoDodgeFailureReason.CLIFF_OR_AIR_DROP;
        } else if (sawWallBlocked) {
            reason = AutoDodgeFailureReason.WALL_BLOCKED;
        } else {
            reason = AutoDodgeFailureReason.NO_SAFE_EXIT;
        }
        return new ExitPathSearch(false, px, pz, Double.POSITIVE_INFINITY, reason);
    }

    /**
     * E2 PvP instant blade dodge evaluation (ambush high-Reaction OR extreme AGI gap).
     * Uses strictly current/past blade kinematics (zero 0x86 telegraph, zero future path prediction).
     */
    public AutoDodgeDecision evaluatePvpInstantBladeDodge(
            UUID defenderId,
            CombatStatSnapshot defenderStats,
            double px,
            double py,
            double pz,
            boolean staggeredOrLocked,
            boolean isAmbushPreCircle,
            double attackerOrigAgi,
            double attackerEffAgi,
            double prevBaseX, double prevBaseY, double prevBaseZ,
            double prevTipX, double prevTipY, double prevTipZ,
            double currBaseX, double currBaseY, double currBaseZ,
            double currTipX, double currTipY, double currTipZ,
            long serverTick,
            TerrainSafetyProbe terrainProbe
    ) {
        return evaluatePvpInstantBladeDodge(
                defenderId, -1L, defenderStats,
                px, py, pz,
                staggeredOrLocked, isAmbushPreCircle,
                attackerOrigAgi, attackerEffAgi,
                prevBaseX, prevBaseY, prevBaseZ,
                prevTipX, prevTipY, prevTipZ,
                currBaseX, currBaseY, currBaseZ,
                currTipX, currTipY, currTipZ,
                serverTick, terrainProbe
        );
    }

    public AutoDodgeDecision evaluatePvpInstantBladeDodge(
            UUID defenderId,
            long attackId,
            CombatStatSnapshot defenderStats,
            double px,
            double py,
            double pz,
            boolean staggeredOrLocked,
            boolean isAmbushPreCircle,
            double attackerOrigAgi,
            double attackerEffAgi,
            double prevBaseX, double prevBaseY, double prevBaseZ,
            double prevTipX, double prevTipY, double prevTipZ,
            double currBaseX, double currBaseY, double currBaseZ,
            double currTipX, double currTipY, double currTipZ,
            long serverTick,
            TerrainSafetyProbe terrainProbe
    ) {
        if (defenderId == null) {
            return null;
        }
        CombatStatSnapshot s = defenderStats != null ? defenderStats : CombatStatSnapshot.baseline();
        boolean eligible;
        if (isAmbushPreCircle) {
            eligible = s.reaction() >= reactionThreshold
                    && (s.reaction() - attackerOrigAgi) >= CombatBalanceConfig.PVP_AMBUSH_REACTION_ADVANTAGE;
        } else {
            eligible = (s.agi() - attackerOrigAgi) >= CombatBalanceConfig.PVP_EXTREME_AGI_GAP_DODGE
                    || (s.effectiveCombatAgi() - attackerEffAgi) >= 14.0;
        }
        if (!eligible) {
            return null;
        }
        if (staggeredOrLocked) {
            AutoDodgeDecision locked = new AutoDodgeDecision(
                    defenderId, attackId > 0L ? attackId : -1L, serverTick,
                    false, false, false, AutoDodgeFailureReason.STAGGERED_OR_LOCKED,
                    px, py, pz, px, py, pz, serverTick, 0.0
            );
            recordDecision(locked);
            return locked;
        }

        Set<Long> dodgedAttacks = triggeredAutoDodgePvpAttacks.get(defenderId);
        boolean alreadyTriggered = attackId > 0L && dodgedAttacks != null && dodgedAttacks.contains(attackId);

        TerrainSafetyProbe probe = terrainProbe != null ? terrainProbe : TerrainSafetyProbe.flat(py);
        double agiSpeed = computeAgiMaxSpeedPerTick(s);
        double maxReach = Math.max(1.85, agiSpeed * 4.5);

        double midBladeX = (currBaseX + currTipX) * 0.5;
        double midBladeZ = (currBaseZ + currTipZ) * 0.5;
        double awayX = px - midBladeX;
        double awayZ = pz - midBladeZ;
        double baseAngle = (Math.hypot(awayX, awayZ) > 0.05) ? Math.atan2(awayZ, awayX) : 0.0;

        boolean sawWall = false;
        boolean sawCliff = false;
        double bestDist = Double.POSITIVE_INFINITY;
        double bestX = px;
        double bestZ = pz;

        for (int d = 0; d < 16; d++) {
            double ang = baseAngle + (Math.PI * 2.0 * d) / 16.0;
            double ux = Math.cos(ang);
            double uz = Math.sin(ang);
            for (double dist = 0.65; dist <= maxReach; dist += 0.20) {
                double cx = px + ux * dist;
                double cz = pz + uz * dist;
                ProbeResult pr = probe.probePath(px, py, pz, cx, py, cz, PLAYER_HALF_WIDTH, PLAYER_HEIGHT);
                if (pr == ProbeResult.WALL_BLOCKED) {
                    sawWall = true;
                    break;
                }
                if (pr == ProbeResult.CLIFF_OR_AIR_DROP) {
                    sawCliff = true;
                    continue;
                }
                double dCurr = distPointToSegment3D(
                        cx, py + 0.9, cz, currBaseX, currBaseY, currBaseZ, currTipX, currTipY, currTipZ);
                double dPrev = distPointToSegment3D(
                        cx, py + 0.9, cz, prevBaseX, prevBaseY, prevBaseZ, prevTipX, prevTipY, prevTipZ);
                if (dCurr > PLAYER_HALF_WIDTH + 0.40 && dPrev > PLAYER_HALF_WIDTH + 0.30) {
                    if (dist < bestDist) {
                        bestDist = dist;
                        bestX = cx;
                        bestZ = cz;
                    }
                    break;
                }
            }
        }

        if (!Double.isFinite(bestDist)) {
            AutoDodgeFailureReason reason = sawCliff && !sawWall
                    ? AutoDodgeFailureReason.CLIFF_OR_AIR_DROP
                    : (sawWall ? AutoDodgeFailureReason.WALL_BLOCKED : AutoDodgeFailureReason.NO_SAFE_EXIT);
            AutoDodgeDecision blocked = new AutoDodgeDecision(
                    defenderId, attackId > 0L ? attackId : -1L, serverTick,
                    false, false, false, reason,
                    px, py, pz, px, py, pz, serverTick, 0.0
            );
            if (!alreadyTriggered) {
                recordDecision(blocked);
            }
            return blocked;
        }

        if (alreadyTriggered) {
            return new AutoDodgeDecision(
                    defenderId, attackId, serverTick,
                    false, true, true, AutoDodgeFailureReason.NONE,
                    bestX, py, bestZ, bestX, py, bestZ,
                    serverTick, 0.0
            );
        }

        if (!gearService.tryConsumeAutoDodge(defenderId, s)) {
            AutoDodgeDecision noStam = new AutoDodgeDecision(
                    defenderId, attackId > 0L ? attackId : -1L, serverTick,
                    false, false, false, AutoDodgeFailureReason.INSUFFICIENT_STAMINA,
                    px, py, pz, bestX, py, bestZ, serverTick, 0.0
            );
            recordDecision(noStam);
            return noStam;
        }

        if (attackId > 0L) {
            triggeredAutoDodgePvpAttacks.computeIfAbsent(defenderId, id -> ConcurrentHashMap.newKeySet())
                    .add(attackId);
        }

        double dirX = bestDist > 1e-6 ? (bestX - px) / bestDist : 0.0;
        double dirZ = bestDist > 1e-6 ? (bestZ - pz) / bestDist : 0.0;
        lastAutoDodgeTick.put(defenderId, serverTick);
        crossCounterOpener.accept(defenderId, serverTick);
        vfxSink.accept(new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION,
                serverTick,
                episodeGenIdSupplier.getAsLong(),
                CombatChannelConstants.VFX_AUTO_DODGE,
                (float) bestX, (float) (py + 0.9), (float) bestZ,
                (float) dirX, 0f, (float) dirZ,
                1.20f,
                0,
                defenderId
        ));

        AutoDodgeDecision success = new AutoDodgeDecision(
                defenderId, attackId > 0L ? attackId : -1L, serverTick,
                false, true, true, AutoDodgeFailureReason.NONE,
                bestX, py, bestZ, bestX, py, bestZ,
                serverTick, CombatBalanceConfig.AUTO_DODGE_STAMINA_COST
        );
        recordDecision(success);
        return success;
    }

    private static double distPointToSegment3D(
            double px, double py, double pz,
            double ax, double ay, double az,
            double bx, double by, double bz
    ) {
        double abx = bx - ax;
        double aby = by - ay;
        double abz = bz - az;
        double lenSq = abx * abx + aby * aby + abz * abz;
        if (lenSq <= 1e-9) {
            return Math.sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay) + (pz - az) * (pz - az));
        }
        double t = ((px - ax) * abx + (py - ay) * aby + (pz - az) * abz) / lenSq;
        t = Math.max(0.0, Math.min(1.0, t));
        double cx = ax + abx * t;
        double cy = ay + aby * t;
        double cz = az + abz * t;
        return Math.sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy) + (pz - cz) * (pz - cz));
    }

    private void recordDecision(AutoDodgeDecision d) {
        if (decisionLog.size() > 512) {
            decisionLog.remove(0);
        }
        decisionLog.add(d);
        if (!d.waitingToDepart()) {
            decisionSink.accept(d);
        }
    }

    public List<AutoDodgeDecision> decisionLog() {
        synchronized (decisionLog) {
            return List.copyOf(decisionLog);
        }
    }

    public AutoDodgeDecision lastDecisionFor(UUID entityId) {
        if (entityId == null) {
            return null;
        }
        synchronized (decisionLog) {
            for (int i = decisionLog.size() - 1; i >= 0; i--) {
                AutoDodgeDecision d = decisionLog.get(i);
                if (entityId.equals(d.entityId())) {
                    return d;
                }
            }
        }
        return null;
    }

    public void clearDecisionLog() {
        decisionLog.clear();
    }

    public void removeEntity(UUID entityId) {
        if (entityId != null) {
            manualOverrideTelegraphs.remove(entityId);
            triggeredAutoDodgeTelegraphs.remove(entityId);
            triggeredAutoDodgePvpAttacks.remove(entityId);
            lastPaperEvalTick.remove(entityId);
            activeMotions.remove(entityId);
            lastAutoDodgeTick.remove(entityId);
        }
    }

    public void onEpisodeReset() {
        manualOverrideTelegraphs.clear();
        triggeredAutoDodgeTelegraphs.clear();
        triggeredAutoDodgePvpAttacks.clear();
        lastPaperEvalTick.clear();
        activeMotions.clear();
        lastAutoDodgeTick.clear();
        decisionLog.clear();
    }
}
