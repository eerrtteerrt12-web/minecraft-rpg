package com.isekai.rpg.combat.pvp;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.ActiveAttackState.AttackKind;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.AutoDodgeService.AutoDodgeDecision;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.entity.HamletIronGolemSpawner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Pure-Java PvP Circle, Frozen engagementAgi, Ambush, and PvE Aggro Interruption Service (E2, E4).
 *
 * E2:
 * - Creates visible PvP circle on 1st valid PvP hit when no PvE threat blocks PvP.
 * - 1st hit uses pre-adjustment origAgi; normal PvP adjustment starts immediately after 1st hit.
 * - Freezes A0 = (origAgiA + origAgiD) / 2.0 and baseline B on creation; sets frozen engagementAgi.
 * - Evaluates join/leave every 1 tick; updates center & radius every 4 ticks (participant count & total AGI).
 * - Ambush: pre-circle 1st strike uses origAgi; high-Reaction defender auto-dodges via current blade kinematics (no 0x86).
 * - Extreme AGI gap instant dodge likewise uses current blade kinematics (no 0x86).
 *
 * E4:
 * - Invisible PveAggroCircle dynamically scaled by mob type, situation, weapon/skill, AGI, and party status.
 * - Enforces W1 pve_aggro_extended_bounds vs safe_waiting_bounds.
 * - PvE entry pauses PvP (CIRCLE_PAUSED), blocks PvP melee damage, cancels pending PvP melee/counter windows,
 *   preserves Circle ID, frozen engagementAgi & stagger, temporarily restores origAgi without resetting stamina/gears.
 * - Resumes CIRCLE_ACTIVE once PvE clears; resets stagger ONLY on full CIRCLE_ENDED.
 */
public final class CombatCircleService {

    public static final class CircleConfig {
        private double targetBaselineAgi = CombatBalanceConfig.PVP_DEFAULT_BASELINE_AGI;
        private boolean explicitBaselineOverride = false;
        private double adjustmentRatio = CombatBalanceConfig.PVP_AGI_ADJUSTMENT_RATIO;
        private double minEngagementAgi = CombatBalanceConfig.PVP_MIN_ENGAGEMENT_AGI;
        private double maxEngagementAgi = CombatBalanceConfig.PVP_MAX_ENGAGEMENT_AGI;

        public double targetBaselineAgi() { return targetBaselineAgi; }
        public boolean explicitBaselineOverride() { return explicitBaselineOverride; }
        public double adjustmentRatio() { return adjustmentRatio; }
        public double minEngagementAgi() { return minEngagementAgi; }
        public double maxEngagementAgi() { return maxEngagementAgi; }

        public void setTargetBaselineAgi(double baseline) {
            if (Double.isFinite(baseline) && baseline >= 1.0) {
                this.targetBaselineAgi = baseline;
                this.explicitBaselineOverride = true;
            }
        }

        public void resetDefaultBaseline() {
            this.targetBaselineAgi = CombatBalanceConfig.PVP_DEFAULT_BASELINE_AGI;
            this.explicitBaselineOverride = false;
        }

        public void setAdjustmentRatio(double ratio) {
            if (Double.isFinite(ratio) && ratio >= 0.0 && ratio <= 2.0) {
                this.adjustmentRatio = ratio;
            }
        }

        public void setClampRange(double minAgi, double maxAgi) {
            if (Double.isFinite(minAgi) && Double.isFinite(maxAgi) && minAgi >= 1.0 && maxAgi >= minAgi) {
                this.minEngagementAgi = minAgi;
                this.maxEngagementAgi = maxAgi;
            }
        }
    }

    public record PveThreatSource(
            UUID sourceId,
            String mobType,
            double x,
            double y,
            double z,
            double baseRadius,
            boolean aggroed,
            boolean extendedBounds
    ) {
    }

    public record PartyInfo(UUID partyId, int partySize) {
    }

    public interface DodgePositionConsumer {
        void onAutoDodged(UUID entityId, double newX, double newY, double newZ, long tick);
    }

    private final CombatEngineService engine;
    private final ProfileService profileService;
    private final CircleConfig config = new CircleConfig();
    private final AtomicLong circleIdSeq = new AtomicLong(0L);

    private final Map<Long, PvpCircleState> circlesById = new ConcurrentHashMap<>();
    private final Map<UUID, Long> memberToCircleId = new ConcurrentHashMap<>();
    private final Map<UUID, PveThreatSource> registeredPveThreats = new ConcurrentHashMap<>();
    private final Map<UUID, PartyInfo> partyInfoByEntity = new ConcurrentHashMap<>();
    private final Map<UUID, double[]> explicitPositions = new ConcurrentHashMap<>();
    private final Set<UUID> activeCombatants = ConcurrentHashMap.newKeySet();

    private volatile Predicate<UUID> humanoidOpponentPredicate = id -> false;
    private volatile Predicate<UUID> entityAlivePredicate = id -> true;
    private volatile CombatJudgmentLogService judgmentLogService;
    private volatile DodgePositionConsumer dodgePositionConsumer = (id, x, y, z, t) -> {};
    private volatile TerrainSafetyProbe terrainSafetyProbe = null;

    public CombatCircleService(CombatEngineService engine, ProfileService profileService) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
    }

    public CircleConfig config() {
        return config;
    }

    public void setHumanoidOpponentPredicate(Predicate<UUID> predicate) {
        this.humanoidOpponentPredicate = predicate != null ? predicate : id -> false;
    }

    public void setEntityAlivePredicate(Predicate<UUID> predicate) {
        this.entityAlivePredicate = predicate != null ? predicate : id -> true;
    }

    public void setJudgmentLogService(CombatJudgmentLogService judgmentLogService) {
        this.judgmentLogService = judgmentLogService;
    }

    public void setDodgePositionConsumer(DodgePositionConsumer consumer) {
        this.dodgePositionConsumer = consumer != null ? consumer : (id, x, y, z, t) -> {};
    }

    public void setTerrainSafetyProbe(TerrainSafetyProbe probe) {
        this.terrainSafetyProbe = probe;
    }

    public void recordCombatantPosition(UUID id, double x, double y, double z) {
        if (id != null && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
            explicitPositions.put(id, new double[]{x, y, z});
            engine.recordWorldPosition(id, x, y, z);
            if (isPvpEligible(id)) {
                activeCombatants.add(id);
            }
        }
    }

    public void registerActiveCombatant(UUID id) {
        if (id != null && isPvpEligible(id)) {
            activeCombatants.add(id);
        }
    }

    public void unregisterCombatant(UUID id) {
        if (id == null) {
            return;
        }
        activeCombatants.remove(id);
        explicitPositions.remove(id);
        partyInfoByEntity.remove(id);
        Long cid = memberToCircleId.get(id);
        if (cid != null) {
            PvpCircleState circle = circlesById.get(cid);
            if (circle != null) {
                removeMemberAndMaybeEnd(circle, id, 0L, "DISCONNECT_OR_DESPAWN");
            }
        }
    }

    public void setPartyInfo(UUID entityId, UUID partyId, int partySize) {
        if (entityId != null) {
            if (partySize <= 1 && partyId == null) {
                partyInfoByEntity.remove(entityId);
            } else {
                partyInfoByEntity.put(entityId, new PartyInfo(partyId, Math.max(1, partySize)));
            }
        }
    }

    public int getPartySize(UUID entityId) {
        PartyInfo p = entityId == null ? null : partyInfoByEntity.get(entityId);
        return p != null ? p.partySize() : 1;
    }

    public void registerPveThreat(
            UUID sourceId,
            String mobType,
            double x, double y, double z,
            double baseRadius,
            boolean aggroed,
            boolean extendedBounds
    ) {
        if (sourceId != null) {
            registeredPveThreats.put(sourceId, new PveThreatSource(
                    sourceId,
                    mobType != null ? mobType : "PVE_MOB",
                    x, y, z,
                    baseRadius > 0.0 ? baseRadius : CombatBalanceConfig.PVE_AGGRO_DEFAULT_BASE_RADIUS,
                    aggroed,
                    extendedBounds
            ));
        }
    }

    public void unregisterPveThreat(UUID sourceId) {
        if (sourceId != null) {
            registeredPveThreats.remove(sourceId);
        }
    }

    public boolean isPvpEligible(UUID id) {
        if (id == null) {
            return false;
        }
        return profileService.hasPersistedProfile(id) || humanoidOpponentPredicate.test(id);
    }

    public static boolean isInsideSafeWaitingBounds(double x, double y, double z) {
        return x >= GolemCombatService.SAFE_WAIT_MIN_X && x <= GolemCombatService.SAFE_WAIT_MAX_X
                && y >= 79.0 && y <= 86.0
                && z >= GolemCombatService.SAFE_WAIT_MIN_Z && z <= GolemCombatService.SAFE_WAIT_MAX_Z;
    }

    public static boolean isInsidePveExtendedBounds(double x, double y, double z) {
        if (isInsideSafeWaitingBounds(x, y, z)) {
            return false;
        }
        return x >= GolemCombatService.PVE_EXTENDED_MIN_X && x <= GolemCombatService.PVE_EXTENDED_MAX_X
                && y >= GolemCombatService.PVE_EXTENDED_MIN_Y && y <= GolemCombatService.PVE_EXTENDED_MAX_Y
                && z >= GolemCombatService.PVE_EXTENDED_MIN_Z && z <= GolemCombatService.PVE_EXTENDED_MAX_Z;
    }

    public PvpCircleState getCircleById(long circleId) {
        return circleId <= 0L ? null : circlesById.get(circleId);
    }

    public PvpCircleState getActiveCircleFor(UUID entityId) {
        if (entityId == null) {
            return null;
        }
        Long cid = memberToCircleId.get(entityId);
        if (cid == null) {
            return null;
        }
        PvpCircleState circle = circlesById.get(cid);
        if (circle == null || circle.state() == CombatChannelConstants.CIRCLE_ENDED) {
            return null;
        }
        return circle;
    }

    public long activeOrPausedCircleIdFor(UUID entityId) {
        PvpCircleState c = getActiveCircleFor(entityId);
        return c != null ? c.circleId() : 0L;
    }

    public int circleStateFor(UUID entityId) {
        PvpCircleState c = getActiveCircleFor(entityId);
        return c != null ? c.state() : CombatChannelConstants.CIRCLE_NONE;
    }

    /**
     * E4: Returns true if PvP melee damage/clashes between attackerId and targetId are blocked
     * because their active PvP circle is currently paused by PvE interruption.
     */
    public boolean isPvpMeleeBlocked(UUID attackerId, UUID targetId) {
        if (attackerId == null || targetId == null) {
            return false;
        }
        if (!isPvpEligible(attackerId) || !isPvpEligible(targetId)) {
            return false;
        }
        PvpCircleState cA = getActiveCircleFor(attackerId);
        PvpCircleState cB = getActiveCircleFor(targetId);
        if (cA != null && cA.state() == CombatChannelConstants.CIRCLE_PAUSED
                && (cA == cB || cA.hasParticipant(targetId))) {
            return true;
        }
        return cB != null && cB.state() == CombatChannelConstants.CIRCLE_PAUSED && cB.hasParticipant(attackerId);
    }

    /**
     * Computes dynamic invisible PveAggroCircle radius (E4) scaled by mob type, situation,
     * weapon/skill state, nearby participant AGI, and party status.
     */
    public double computePveAggroRadius(PveThreatSource threat, List<UUID> candidates) {
        double radius = threat.baseRadius();
        if (threat.aggroed()) {
            radius += 1.5;
        }
        double maxOrigAgi = 10.0;
        int maxParty = 1;
        boolean anyWeaponDrawn = false;
        boolean anySkillActive = false;

        for (UUID id : candidates) {
            if (!isPvpEligible(id)) {
                continue;
            }
            double[] pos = positionOf(id);
            if (pos != null) {
                double dist = Math.hypot(pos[0] - threat.x(), pos[2] - threat.z());
                if (dist > threat.baseRadius() + 14.0) {
                    continue;
                }
            }
            CombatStatSnapshot stats = snapshotSafe(id);
            maxOrigAgi = Math.max(maxOrigAgi, stats.agi());
            maxParty = Math.max(maxParty, getPartySize(id));
            if (engine.combatStateService().getOrCreate(id).mode() == CombatMode.DRAWN) {
                anyWeaponDrawn = true;
            }
            ActiveAttackState atk = engine.getActiveAttack(id);
            if (atk != null && atk.kind() == AttackKind.SKILL) {
                anySkillActive = true;
            }
        }

        if (anyWeaponDrawn) {
            radius += 1.0;
        }
        if (anySkillActive) {
            radius += 2.0;
        }
        radius += Math.min(4.0, Math.max(0.0, (maxOrigAgi - 10.0) * 0.15));
        if (maxParty > 1) {
            radius += (maxParty - 1) * 2.5;
        }
        return radius;
    }

    public List<PveThreatSource> collectActivePveThreats() {
        List<PveThreatSource> list = new ArrayList<>(registeredPveThreats.values());
        GolemCombatService golemSvc = engine.golemCombatService();
        if (golemSvc != null && golemSvc.activeGolemId() != null) {
            UUID gid = golemSvc.activeGolemId();
            if (!registeredPveThreats.containsKey(gid)) {
                list.add(new PveThreatSource(
                        gid,
                        HamletIronGolemSpawner.HAMLET_IRON_GOLEM,
                        golemSvc.golemX(),
                        golemSvc.golemY(),
                        golemSvc.golemZ(),
                        CombatBalanceConfig.PVE_AGGRO_GOLEM_BASE_RADIUS,
                        golemSvc.activeAttack() != null,
                        golemSvc.options().extendedBoundsEnabled()
                ));
            }
        }
        return list;
    }

    public UUID findBlockingPveThreatForPoint(double x, double y, double z, List<UUID> contextParticipants) {
        if (isInsideSafeWaitingBounds(x, y, z)) {
            return null;
        }
        List<PveThreatSource> threats = collectActivePveThreats();
        if (threats.isEmpty()) {
            return null;
        }
        for (PveThreatSource t : threats) {
            double dynRadius = computePveAggroRadius(t, contextParticipants);
            if (isThreatAffectingPoint(t, dynRadius, x, y, z)) {
                return t.sourceId();
            }
        }
        return null;
    }

    public static boolean isThreatAffectingPoint(
            PveThreatSource t,
            double dynamicRadius,
            double x, double y, double z
    ) {
        if (t == null || isInsideSafeWaitingBounds(x, y, z)) {
            return false;
        }
        if (t.extendedBounds() && HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(t.mobType())) {
            if (isInsidePveExtendedBounds(t.x(), t.y(), t.z()) && isInsidePveExtendedBounds(x, y, z)) {
                return true;
            }
        }
        double dy = Math.abs(y - t.y());
        if (dy > 4.0) {
            return false;
        }
        return Math.hypot(x - t.x(), z - t.z()) <= dynamicRadius;
    }

    /**
     * E2 pre-hit ambush / extreme-AGI instant blade dodge evaluation.
     * Returns true if defender auto-dodged the strike cleanly before hit resolution.
     */
    public boolean tryEvaluatePreHitPvpAutoDodge(
            UUID attackerId,
            UUID defenderId,
            Vec3f prevBase, Vec3f prevTip,
            Vec3f currBase, Vec3f currTip,
            long serverTick
    ) {
        return tryEvaluatePreHitPvpAutoDodge(
                attackerId, defenderId, -1L, prevBase, prevTip, currBase, currTip, serverTick);
    }

    public boolean tryEvaluatePreHitPvpAutoDodge(
            UUID attackerId,
            UUID defenderId,
            long attackId,
            Vec3f prevBase, Vec3f prevTip,
            Vec3f currBase, Vec3f currTip,
            long serverTick
    ) {
        if (attackerId == null || defenderId == null || !isPvpEligible(attackerId) || !isPvpEligible(defenderId)) {
            return false;
        }
        AutoDodgeService autoDodge = engine.autoDodgeService();
        if (autoDodge == null) {
            return false;
        }
        double[] dPos = positionOf(defenderId);
        if (dPos == null) {
            return false;
        }
        if (isInsideSafeWaitingBounds(dPos[0], dPos[1], dPos[2])) {
            return false;
        }
        PvpCircleState atkCircle = getActiveCircleFor(attackerId);
        PvpCircleState defCircle = getActiveCircleFor(defenderId);
        boolean sameActiveCircle = atkCircle != null && atkCircle == defCircle;
        boolean isAmbushPreCircle = !sameActiveCircle;

        CombatStatSnapshot atkStats = snapshotSafe(attackerId);
        CombatStatSnapshot defStats = snapshotSafe(defenderId);
        ActiveAttackState defAtk = engine.getActiveAttack(defenderId);
        boolean lockedOrStaggered = engine.isCriticallyStaggered(defenderId)
                || engine.getActionPauseTicks(defenderId) > 0
                || engine.getDeflectedRecoveryTicks(defenderId) > 0
                || (defAtk != null && !defAtk.canDodge());

        TerrainSafetyProbe probe = this.terrainSafetyProbe != null
                ? this.terrainSafetyProbe
                : TerrainSafetyProbe.flat(dPos[1]);

        AutoDodgeDecision dec = autoDodge.evaluatePvpInstantBladeDodge(
                defenderId,
                attackId,
                defStats,
                dPos[0], dPos[1], dPos[2],
                lockedOrStaggered,
                isAmbushPreCircle,
                atkStats.agi(),
                atkStats.effectiveCombatAgi(),
                prevBase.x(), prevBase.y(), prevBase.z(),
                prevTip.x(), prevTip.y(), prevTip.z(),
                currBase.x(), currBase.y(), currBase.z(),
                currTip.x(), currTip.y(), currTip.z(),
                serverTick,
                probe
        );
        if (dec != null && dec.dodged()) {
            recordCombatantPosition(defenderId, dec.stepX(), dec.stepY(), dec.stepZ());
            dodgePositionConsumer.onAutoDodged(defenderId, dec.stepX(), dec.stepY(), dec.stepZ(), serverTick);
            if (dec.staminaSpent() > 0.0) {
                logCircleEvent(
                        engine.currentEpisodeGenId(), serverTick,
                        isAmbushPreCircle ? "AMBUSH_AUTO_DODGE" : "EXTREME_AGI_AUTO_DODGE",
                        defenderId, attackerId,
                        defStats, atkStats,
                        isAmbushPreCircle ? "AMBUSH" : "ACTIVE_PVP",
                        dec.dodged() ? "DODGED" : dec.failureReason().name(),
                        defCircle != null ? defCircle.circleId() : 0L,
                        defCircle != null ? defCircle.state() : CombatChannelConstants.CIRCLE_NONE,
                        String.format("step=[%.2f,%.2f,%.2f]", dec.stepX(), dec.stepY(), dec.stepZ())
                );
            }
            return true;
        }
        return false;
    }

    /**
     * Called immediately after a confirmed PvP hit lands (1st hit used pre-adjustment origAgi).
     * Creates a new CIRCLE_ACTIVE PvP circle if no PvE threat blocks PvP, or joins existing circle.
     */
    public PvpCircleState onPvpHitLanded(UUID attackerId, UUID defenderId, long serverTick, long episodeGenId) {
        if (attackerId == null || defenderId == null || attackerId.equals(defenderId)) {
            return null;
        }
        if (!isPvpEligible(attackerId) || !isPvpEligible(defenderId)) {
            return null;
        }
        activeCombatants.add(attackerId);
        activeCombatants.add(defenderId);

        double[] posA = positionOf(attackerId);
        double[] posD = positionOf(defenderId);
        if (posA != null && isInsideSafeWaitingBounds(posA[0], posA[1], posA[2])) {
            return null;
        }
        if (posD != null && isInsideSafeWaitingBounds(posD[0], posD[1], posD[2])) {
            return null;
        }

        PvpCircleState existingA = getActiveCircleFor(attackerId);
        PvpCircleState existingD = getActiveCircleFor(defenderId);
        if (existingA != null && existingA == existingD) {
            return existingA;
        }
        if (existingA != null && existingD == null) {
            addMemberToCircle(existingA, defenderId, serverTick, "JOIN_ON_HIT");
            return existingA;
        }
        if (existingD != null && existingA == null) {
            addMemberToCircle(existingD, attackerId, serverTick, "JOIN_ON_HIT");
            return existingD;
        }
        if (existingA != null) {
            return existingA;
        }

        // Check PvE threat before creating a new PvP circle
        List<UUID> pair = List.of(attackerId, defenderId);
        if (posA != null && findBlockingPveThreatForPoint(posA[0], posA[1], posA[2], pair) != null) {
            return null;
        }
        if (posD != null && findBlockingPveThreatForPoint(posD[0], posD[1], posD[2], pair) != null) {
            return null;
        }

        // Ensure original AGI (no stale overrides) when reading A0
        engine.statService().clearEngagementAgiOverride(attackerId);
        engine.statService().clearEngagementAgiOverride(defenderId);
        CombatStatSnapshot origStatsA = snapshotSafe(attackerId);
        CombatStatSnapshot origStatsD = snapshotSafe(defenderId);

        double origAgiA = origStatsA.agi();
        double origAgiD = origStatsD.agi();
        double frozenA0 = (origAgiA + origAgiD) * 0.5;
        double frozenB = config.explicitBaselineOverride()
                ? config.targetBaselineAgi()
                : Math.min(frozenA0, config.targetBaselineAgi());

        double cx = posA != null && posD != null ? (posA[0] + posD[0]) * 0.5 : (posD != null ? posD[0] : (posA != null ? posA[0] : 0.0));
        double cy = posA != null && posD != null ? (posA[1] + posD[1]) * 0.5 : (posD != null ? posD[1] : (posA != null ? posA[1] : 81.0));
        double cz = posA != null && posD != null ? (posA[2] + posD[2]) * 0.5 : (posD != null ? posD[2] : (posA != null ? posA[2] : 0.0));
        double initRadius = computeCircleRadius(2, origAgiA + origAgiD);

        long cid = circleIdSeq.incrementAndGet();
        PvpCircleState circle = new PvpCircleState(
                cid, episodeGenId, serverTick,
                frozenA0, frozenB,
                config.adjustmentRatio(), config.minEngagementAgi(), config.maxEngagementAgi(),
                cx, cy, cz, initRadius
        );

        double engA = circle.computeMemberEngagementAgi(origAgiA);
        double engD = circle.computeMemberEngagementAgi(origAgiD);
        circle.addParticipant(attackerId, engA);
        circle.addParticipant(defenderId, engD);
        circlesById.put(cid, circle);
        memberToCircleId.put(attackerId, cid);
        memberToCircleId.put(defenderId, cid);

        engine.statService().setEngagementAgiOverride(attackerId, engA);
        engine.statService().setEngagementAgiOverride(defenderId, engD);

        logCircleEvent(
                episodeGenId, serverTick, "CIRCLE_CREATED",
                attackerId, defenderId,
                snapshotSafe(attackerId), snapshotSafe(defenderId),
                "1ST_HIT", "", cid, CombatChannelConstants.CIRCLE_ACTIVE,
                String.format("A0=%.2f B=%.2f engA=%.2f engD=%.2f r=%.2f", frozenA0, frozenB, engA, engD, initRadius)
        );
        return circle;
    }

    /**
     * Per-tick update:
     * - Evaluates join/leave every 1 tick
     * - Updates circle center & radius every 4 ticks
     * - Evaluates PvE aggro interruption (ACTIVE -> PAUSED) & resumption (PAUSED -> ACTIVE)
     */
    public void tick(long serverTick, long episodeGenId) {
        List<PvpCircleState> activeCircles = new ArrayList<>(circlesById.values());
        for (PvpCircleState circle : activeCircles) {
            if (circle.state() == CombatChannelConstants.CIRCLE_ENDED) {
                continue;
            }
            if (circle.episodeGenId() != episodeGenId) {
                endCircle(circle, serverTick, "STALE_EPISODE");
                continue;
            }

            // 1. Every 1 tick: evaluate leavers (outside radius, dead, disconnected, safe_waiting_bounds)
            for (UUID memberId : circle.participantsView()) {
                if (!entityAlivePredicate.test(memberId)) {
                    removeMemberAndMaybeEnd(circle, memberId, serverTick, "DEAD_OR_GONE");
                    continue;
                }
                double[] pos = positionOf(memberId);
                if (pos == null) {
                    continue;
                }
                if (isInsideSafeWaitingBounds(pos[0], pos[1], pos[2])) {
                    removeMemberAndMaybeEnd(circle, memberId, serverTick, "ENTERED_SAFE_WAITING");
                    continue;
                }
                double hDist = Math.hypot(pos[0] - circle.centerX(), pos[2] - circle.centerZ());
                double dy = Math.abs(pos[1] - circle.centerY());
                if (hDist > circle.radius() + 0.05 || dy > 4.0) {
                    removeMemberAndMaybeEnd(circle, memberId, serverTick, "LEFT_RADIUS");
                }
            }

            if (circle.state() == CombatChannelConstants.CIRCLE_ENDED || circle.participantCount() < 2) {
                if (circle.state() != CombatChannelConstants.CIRCLE_ENDED) {
                    endCircle(circle, serverTick, "INSUFFICIENT_PARTICIPANTS");
                }
                continue;
            }

            // 2. Every 1 tick: evaluate eligible joiners inside circle radius
            for (UUID candidateId : activeCombatants) {
                if (circle.hasParticipant(candidateId) || !entityAlivePredicate.test(candidateId)) {
                    continue;
                }
                if (getActiveCircleFor(candidateId) != null) {
                    continue;
                }
                double[] pos = positionOf(candidateId);
                if (pos == null || isInsideSafeWaitingBounds(pos[0], pos[1], pos[2])) {
                    continue;
                }
                double hDist = Math.hypot(pos[0] - circle.centerX(), pos[2] - circle.centerZ());
                double dy = Math.abs(pos[1] - circle.centerY());
                if (hDist <= circle.radius() && dy <= 4.0) {
                    addMemberToCircle(circle, candidateId, serverTick, "PROXIMITY_JOIN");
                }
            }

            // 3. Every 4 ticks: update circle center & radius (scaled by participant count & total AGI)
            if ((serverTick - circle.createdTick()) % CombatBalanceConfig.PVP_CIRCLE_GEOMETRY_INTERVAL_TICKS == 0L
                    && serverTick > circle.lastGeometryUpdateTick()) {
                updateCircleGeometry(circle, serverTick);
            }

            // 4. E4: Evaluate PvE Aggro Circle interruption / resumption
            evaluatePveInterruption(circle, serverTick);
        }
    }

    public boolean tryJoinCircle(UUID entityId, long circleId, long serverTick) {
        if (entityId == null || !isPvpEligible(entityId)) {
            return false;
        }
        PvpCircleState circle = circlesById.get(circleId);
        if (circle == null || circle.state() != CombatChannelConstants.CIRCLE_ACTIVE) {
            return false;
        }
        if (circle.hasParticipant(entityId)) {
            return true;
        }
        addMemberToCircle(circle, entityId, serverTick, "EXPLICIT_JOIN");
        return true;
    }

    public boolean leaveCircle(UUID entityId, long serverTick) {
        PvpCircleState circle = getActiveCircleFor(entityId);
        if (circle == null) {
            return false;
        }
        removeMemberAndMaybeEnd(circle, entityId, serverTick, "EXPLICIT_LEAVE");
        return true;
    }

    public void endCircleById(long circleId, long serverTick, String reason) {
        PvpCircleState circle = circlesById.get(circleId);
        if (circle != null && circle.state() != CombatChannelConstants.CIRCLE_ENDED) {
            endCircle(circle, serverTick, reason != null ? reason : "EXPLICIT_END");
        }
    }

    private void addMemberToCircle(PvpCircleState circle, UUID joinerId, long serverTick, String reason) {
        if (circle.hasParticipant(joinerId) || circle.state() == CombatChannelConstants.CIRCLE_ENDED) {
            return;
        }
        engine.statService().clearEngagementAgiOverride(joinerId);
        CombatStatSnapshot origStats = snapshotSafe(joinerId);
        double engAgi = circle.computeMemberEngagementAgi(origStats.agi());
        circle.addParticipant(joinerId, engAgi);
        memberToCircleId.put(joinerId, circle.circleId());
        if (circle.state() == CombatChannelConstants.CIRCLE_ACTIVE) {
            engine.statService().setEngagementAgiOverride(joinerId, engAgi);
        }
        logCircleEvent(
                circle.episodeGenId(), serverTick, "CIRCLE_JOIN",
                joinerId, null, snapshotSafe(joinerId), null,
                reason, "", circle.circleId(), circle.state(),
                String.format("frozenA0=%.2f frozenB=%.2f joinerEngAgi=%.2f", circle.frozenA0(), circle.frozenB(), engAgi)
        );
    }

    private void removeMemberAndMaybeEnd(PvpCircleState circle, UUID leaverId, long serverTick, String reason) {
        if (!circle.removeParticipant(leaverId)) {
            return;
        }
        memberToCircleId.remove(leaverId, circle.circleId());
        engine.statService().clearEngagementAgiOverride(leaverId);
        engine.onCircleEnd(leaverId);
        logCircleEvent(
                circle.episodeGenId(), serverTick, "CIRCLE_LEAVE",
                leaverId, null, snapshotSafe(leaverId), null,
                reason, "", circle.circleId(), circle.state(), ""
        );
        if (circle.participantCount() < 2) {
            endCircle(circle, serverTick, "PARTICIPANTS_BELOW_2");
        }
    }

    private void updateCircleGeometry(PvpCircleState circle, long serverTick) {
        Set<UUID> members = circle.participantsView();
        double sumX = 0.0, sumY = 0.0, sumZ = 0.0;
        int posCount = 0;
        double sumOrigAgi = 0.0;
        for (UUID m : members) {
            sumOrigAgi += snapshotSafe(m).agi();
            double[] p = positionOf(m);
            if (p != null) {
                sumX += p[0];
                sumY += p[1];
                sumZ += p[2];
                posCount++;
            }
        }
        double cx = posCount > 0 ? sumX / posCount : circle.centerX();
        double cy = posCount > 0 ? sumY / posCount : circle.centerY();
        double cz = posCount > 0 ? sumZ / posCount : circle.centerZ();
        double radius = computeCircleRadius(members.size(), sumOrigAgi);
        circle.updateGeometry(cx, cy, cz, radius, serverTick);
    }

    public static double computeCircleRadius(int participantCount, double totalOrigAgi) {
        double raw = CombatBalanceConfig.PVP_CIRCLE_BASE_RADIUS
                + Math.max(0, participantCount - 2) * CombatBalanceConfig.PVP_CIRCLE_EXTRA_PARTICIPANT_RADIUS
                + Math.max(0.0, totalOrigAgi - 20.0) * CombatBalanceConfig.PVP_CIRCLE_AGI_RADIUS_SCALE;
        return Math.max(CombatBalanceConfig.PVP_CIRCLE_MIN_RADIUS,
                Math.min(CombatBalanceConfig.PVP_CIRCLE_MAX_RADIUS, raw));
    }

    private void evaluatePveInterruption(PvpCircleState circle, long serverTick) {
        List<UUID> members = new ArrayList<>(circle.participantsView());
        UUID threateningPve = null;
        for (UUID m : members) {
            double[] p = positionOf(m);
            if (p == null) {
                continue;
            }
            UUID found = findBlockingPveThreatForPoint(p[0], p[1], p[2], members);
            if (found != null) {
                threateningPve = found;
                break;
            }
        }

        if (threateningPve != null && circle.state() == CombatChannelConstants.CIRCLE_ACTIVE) {
            circle.setState(CombatChannelConstants.CIRCLE_PAUSED);
            circle.setPausedByPveSourceId(threateningPve);
            StaggerService stagger = engine.staggerService();
            BladeClashResolver clash = engine.clashResolver();
            for (UUID m : members) {
                engine.cancelActiveAttack(m);
                if (clash != null) {
                    clash.remove(m);
                }
                if (stagger != null) {
                    stagger.onPvpInterruptedByPve(m);
                }
                engine.statService().clearEngagementAgiOverride(m);
            }
            logCircleEvent(
                    circle.episodeGenId(), serverTick, "CIRCLE_PAUSED",
                    threateningPve, members.get(0),
                    null, snapshotSafe(members.get(0)),
                    "PVE_INTERRUPTION", "", circle.circleId(), CombatChannelConstants.CIRCLE_PAUSED,
                    "pveSource=" + threateningPve
            );
        } else if (threateningPve == null && circle.state() == CombatChannelConstants.CIRCLE_PAUSED) {
            circle.setState(CombatChannelConstants.CIRCLE_ACTIVE);
            circle.setPausedByPveSourceId(null);
            for (UUID m : members) {
                Double frozenEng = circle.frozenEngagementAgi(m);
                if (frozenEng != null) {
                    engine.statService().setEngagementAgiOverride(m, frozenEng);
                }
            }
            logCircleEvent(
                    circle.episodeGenId(), serverTick, "CIRCLE_RESUMED",
                    members.get(0), members.size() > 1 ? members.get(1) : null,
                    snapshotSafe(members.get(0)), null,
                    "PVE_CLEARED", "", circle.circleId(), CombatChannelConstants.CIRCLE_ACTIVE,
                    "restored frozen engagementAgi"
            );
        }
    }

    private void endCircle(PvpCircleState circle, long serverTick, String reason) {
        circle.setState(CombatChannelConstants.CIRCLE_ENDED);
        Set<UUID> members = circle.participantsView();
        for (UUID m : members) {
            memberToCircleId.remove(m, circle.circleId());
            engine.statService().clearEngagementAgiOverride(m);
            engine.onCircleEnd(m);
        }
        logCircleEvent(
                circle.episodeGenId(), serverTick, "CIRCLE_ENDED",
                members.isEmpty() ? null : members.iterator().next(), null,
                null, null,
                reason, "", circle.circleId(), CombatChannelConstants.CIRCLE_ENDED, ""
        );
    }

    public void onEpisodeReset() {
        for (PvpCircleState c : circlesById.values()) {
            if (c.state() != CombatChannelConstants.CIRCLE_ENDED) {
                c.setState(CombatChannelConstants.CIRCLE_ENDED);
            }
        }
        circlesById.clear();
        memberToCircleId.clear();
        registeredPveThreats.clear();
        activeCombatants.clear();
        explicitPositions.clear();
    }

    public List<PvpCircleState> allCircles() {
        return List.copyOf(circlesById.values());
    }

    private double[] positionOf(UUID entityId) {
        double[] explicit = explicitPositions.get(entityId);
        if (explicit != null) {
            return explicit;
        }
        return engine.getWorldPosition(entityId);
    }

    private CombatStatSnapshot snapshotSafe(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        if (profileService.hasPersistedProfile(entityId) || engine.statService().hasNpcStatSheet(entityId)) {
            return engine.statService().snapshot(entityId);
        }
        return CombatStatSnapshot.baseline();
    }

    private void logCircleEvent(
            long episodeGenId,
            long tick,
            String eventKind,
            UUID actorId,
            UUID targetId,
            CombatStatSnapshot actorStats,
            CombatStatSnapshot targetStats,
            String inputPhase,
            String dodgeResult,
            long circleId,
            int circleState,
            String detail
    ) {
        CombatJudgmentLogService log = this.judgmentLogService;
        if (log != null) {
            log.record(
                    episodeGenId, tick, eventKind, actorId, targetId,
                    actorStats, targetStats, inputPhase, null, false,
                    "", false, 0.0, 0.0, 0.0, 0.0, false, dodgeResult,
                    circleId, circleState, detail
            );
        }
    }
}
