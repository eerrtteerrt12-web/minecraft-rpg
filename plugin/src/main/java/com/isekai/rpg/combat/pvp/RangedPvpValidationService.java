package com.isekai.rpg.combat.pvp;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.CombatResolverService;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.DirectDamageRouter.DirectHitOutcome;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.HitLocation;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java E5 In-Flight Ranged / Magic PvP Hit-Time Circle Validation Service:
 * - Tracks launch origin, launch coordinates, launchCircleId, episodeGenId, and skillOrProjectileId.
 * - At impact tick, verifies:
 *   1. Tracked launch exists & episodeGenId matches current episode
 *   2. Skill/projectile is in allowed PvP ranged allowlist
 *   3. Euclidean launch->impact distance >= 8.0 blocks
 *   4. launchCircleId > 0 and that exact launchCircleId is currently CIRCLE_ACTIVE or CIRCLE_PAUSED
 *      with both attacker and target still members of that circle.
 * - Strictly rejects pre-circle launches (launchCircleId == 0) and launches whose original circle
 *   is CIRCLE_ENDED (even if a new circle started between the same players; never creates a new circle).
 */
public final class RangedPvpValidationService {

    public enum RangedValidationOutcome {
        ACCEPTED,
        REJECT_UNTRACKED,
        REJECT_STALE_EPISODE,
        REJECT_DISALLOWED_SKILL,
        REJECT_NOT_PVP,
        REJECT_DISTANCE_UNDER_8,
        REJECT_PRE_CIRCLE_LAUNCH,
        REJECT_CIRCLE_ENDED_OR_NOT_MEMBER
    }

    public record TrackedRangedLaunch(
            UUID projectileId,
            UUID attackerId,
            String skillOrProjectileId,
            double launchX,
            double launchY,
            double launchZ,
            long launchTick,
            long launchCircleId,
            long episodeGenId
    ) {
    }

    public record RangedImpactResult(
            boolean accepted,
            RangedValidationOutcome outcome,
            long launchCircleId,
            int circleStateAtImpact,
            double distanceBlocks,
            double hpDamageApplied,
            boolean lethal
    ) {
    }

    private final CombatEngineService engine;
    private final ProfileService profileService;
    private final CombatCircleService circleService;
    private final DirectDamageRouter damageRouter;
    private final CombatResolverService combatResolver;

    private final Map<UUID, TrackedRangedLaunch> trackedLaunches = new ConcurrentHashMap<>();
    private final Map<UUID, TrackedRangedLaunch> staleEpisodeLaunches = new ConcurrentHashMap<>();
    private final Set<String> allowedSkillOrProjectileIds = ConcurrentHashMap.newKeySet();
    private volatile CombatJudgmentLogService judgmentLogService;

    public RangedPvpValidationService(
            CombatEngineService engine,
            ProfileService profileService,
            CombatCircleService circleService,
            DirectDamageRouter damageRouter,
            CombatResolverService combatResolver
    ) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.circleService = Objects.requireNonNull(circleService, "circleService must not be null");
        this.damageRouter = Objects.requireNonNull(damageRouter, "damageRouter must not be null");
        this.combatResolver = Objects.requireNonNull(combatResolver, "combatResolver must not be null");

        allowedSkillOrProjectileIds.add("TRIAL_RANGED_BOLT");
        allowedSkillOrProjectileIds.add("ARCANE_BOLT");
        allowedSkillOrProjectileIds.add("RANGED_TEST_SHOT");
        allowedSkillOrProjectileIds.add("ARROW");
        allowedSkillOrProjectileIds.add("SPECTRAL_ARROW");
        allowedSkillOrProjectileIds.add("TIPPED_ARROW");
        allowedSkillOrProjectileIds.add("TRIDENT");
        allowedSkillOrProjectileIds.add("SNOWBALL");
        allowedSkillOrProjectileIds.add("WIND_CHARGE");
    }

    public void setJudgmentLogService(CombatJudgmentLogService judgmentLogService) {
        this.judgmentLogService = judgmentLogService;
    }

    public void allowSkillOrProjectile(String id) {
        if (id != null && !id.isBlank()) {
            allowedSkillOrProjectileIds.add(id.trim().toUpperCase(Locale.ROOT));
        }
    }

    public boolean isAllowedSkillOrProjectile(String id) {
        return id != null && !id.isBlank()
                && allowedSkillOrProjectileIds.contains(id.trim().toUpperCase(Locale.ROOT));
    }

    public Set<String> allowedSkillsView() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(allowedSkillOrProjectileIds));
    }

    public boolean isTracked(UUID projectileId) {
        return projectileId != null
                && (trackedLaunches.containsKey(projectileId) || staleEpisodeLaunches.containsKey(projectileId));
    }

    public TrackedRangedLaunch getTracked(UUID projectileId) {
        if (projectileId == null) {
            return null;
        }
        TrackedRangedLaunch l = trackedLaunches.get(projectileId);
        return l != null ? l : staleEpisodeLaunches.get(projectileId);
    }

    public TrackedRangedLaunch registerLaunch(
            UUID projectileId,
            UUID attackerId,
            String skillOrProjectileId,
            double launchX,
            double launchY,
            double launchZ,
            long launchTick,
            long episodeGenId
    ) {
        if (projectileId == null || attackerId == null) {
            return null;
        }
        long launchCircleId = circleService.activeOrPausedCircleIdFor(attackerId);
        TrackedRangedLaunch launch = new TrackedRangedLaunch(
                projectileId,
                attackerId,
                skillOrProjectileId != null ? skillOrProjectileId.trim().toUpperCase(Locale.ROOT) : "",
                launchX, launchY, launchZ,
                launchTick,
                launchCircleId,
                episodeGenId
        );
        trackedLaunches.put(projectileId, launch);
        return launch;
    }

    public RangedImpactResult validateAndApplyImpact(
            UUID projectileId,
            UUID targetId,
            double impactX,
            double impactY,
            double impactZ,
            double rawDamage,
            HitLocation hitLocation,
            ArmorGrade targetArmorGrade,
            boolean targetHasDefensePool,
            long serverTick,
            long currentEpisodeGenId
    ) {
        TrackedRangedLaunch stale = projectileId != null ? staleEpisodeLaunches.remove(projectileId) : null;
        TrackedRangedLaunch launch = projectileId != null ? trackedLaunches.remove(projectileId) : null;
        boolean resetMarked = false;
        if (launch == null && stale != null) {
            launch = stale;
            resetMarked = true;
        }
        if (launch == null) {
            return reject(null, targetId, RangedValidationOutcome.REJECT_UNTRACKED, 0L,
                    CombatChannelConstants.CIRCLE_NONE, 0.0, serverTick, currentEpisodeGenId, "untracked");
        }
        double dx = impactX - launch.launchX();
        double dy = impactY - launch.launchY();
        double dz = impactZ - launch.launchZ();
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (resetMarked || launch.episodeGenId() != currentEpisodeGenId) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_STALE_EPISODE, launch.launchCircleId(),
                    CombatChannelConstants.CIRCLE_NONE, dist, serverTick, currentEpisodeGenId,
                    "stale episode " + launch.episodeGenId() + " != " + currentEpisodeGenId);
        }
        if (!isAllowedSkillOrProjectile(launch.skillOrProjectileId())) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_DISALLOWED_SKILL, launch.launchCircleId(),
                    CombatChannelConstants.CIRCLE_NONE, dist, serverTick, currentEpisodeGenId,
                    "disallowed=" + launch.skillOrProjectileId());
        }
        if (targetId == null || targetId.equals(launch.attackerId())
                || !circleService.isPvpEligible(launch.attackerId())
                || !circleService.isPvpEligible(targetId)) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_NOT_PVP, launch.launchCircleId(),
                    CombatChannelConstants.CIRCLE_NONE, dist, serverTick, currentEpisodeGenId, "not PvP pair");
        }
        if (!Double.isFinite(dist) || dist < CombatBalanceConfig.RANGED_PVP_MIN_DISTANCE_BLOCKS) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_DISTANCE_UNDER_8, launch.launchCircleId(),
                    CombatChannelConstants.CIRCLE_NONE, dist, serverTick, currentEpisodeGenId,
                    String.format(Locale.ROOT, "dist=%.2f < 8.0", dist));
        }
        if (launch.launchCircleId() <= 0L) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_PRE_CIRCLE_LAUNCH, 0L,
                    CombatChannelConstants.CIRCLE_NONE, dist, serverTick, currentEpisodeGenId,
                    "launched before circle existed");
        }

        PvpCircleState circle = circleService.getCircleById(launch.launchCircleId());
        int stateAtImpact = circle != null ? circle.state() : CombatChannelConstants.CIRCLE_ENDED;
        boolean validCircle = circle != null
                && (stateAtImpact == CombatChannelConstants.CIRCLE_ACTIVE
                || stateAtImpact == CombatChannelConstants.CIRCLE_PAUSED)
                && circle.hasParticipant(launch.attackerId())
                && circle.hasParticipant(targetId);
        if (!validCircle) {
            return reject(launch, targetId, RangedValidationOutcome.REJECT_CIRCLE_ENDED_OR_NOT_MEMBER,
                    launch.launchCircleId(), stateAtImpact, dist, serverTick, currentEpisodeGenId,
                    "original circleId=" + launch.launchCircleId() + " state=" + stateAtImpact);
        }

        double hpPre = damageRouter.currentTargetHp(targetId);
        double kbMag = combatResolver.computeKnockbackMagnitude(rawDamage, targetArmorGrade);
        Vec3f kbDir = new Vec3f((float) dx, 0f, (float) dz);
        DirectHitOutcome hit = damageRouter.applyDedicatedHit(
                launch.attackerId(),
                targetId,
                Math.max(0.0, rawDamage),
                hitLocation != null ? hitLocation : HitLocation.TORSO,
                targetArmorGrade != null ? targetArmorGrade : ArmorGrade.NONE_SHIRT,
                targetHasDefensePool,
                kbMag,
                kbDir
        );
        double hpPost = damageRouter.currentTargetHp(targetId);

        CombatJudgmentLogService log = this.judgmentLogService;
        if (log != null) {
            log.record(
                    currentEpisodeGenId,
                    serverTick,
                    "RANGED_VALIDATION",
                    launch.attackerId(),
                    targetId,
                    snapshotSafe(launch.attackerId()),
                    snapshotSafe(targetId),
                    "RANGED_IMPACT/" + launch.skillOrProjectileId(),
                    hitLocation != null ? hitLocation : HitLocation.TORSO,
                    false,
                    "",
                    false,
                    hit.defenseResult() != null ? hit.defenseResult().remainingDefense() + hit.defenseResult().absorbedByDefense() : 0.0,
                    hit.defenseResult() != null ? hit.defenseResult().remainingDefense() : 0.0,
                    hpPre,
                    hpPost,
                    false,
                    "ACCEPTED",
                    launch.launchCircleId(),
                    stateAtImpact,
                    String.format(Locale.ROOT, "dist=%.2f hpApplied=%.2f", dist, hit.hpDamageApplied())
            );
        }

        return new RangedImpactResult(
                true,
                RangedValidationOutcome.ACCEPTED,
                launch.launchCircleId(),
                stateAtImpact,
                dist,
                hit.hpDamageApplied(),
                hit.lethal()
        );
    }

    private RangedImpactResult reject(
            TrackedRangedLaunch launch,
            UUID targetId,
            RangedValidationOutcome outcome,
            long circleId,
            int circleState,
            double dist,
            long serverTick,
            long episodeGenId,
            String detail
    ) {
        CombatJudgmentLogService log = this.judgmentLogService;
        if (log != null) {
            UUID atkId = launch != null ? launch.attackerId() : null;
            String skill = launch != null ? launch.skillOrProjectileId() : "UNTRACKED";
            log.record(
                    episodeGenId,
                    serverTick,
                    "RANGED_VALIDATION",
                    atkId,
                    targetId,
                    snapshotSafe(atkId),
                    snapshotSafe(targetId),
                    "RANGED_IMPACT/" + skill,
                    null,
                    false,
                    "",
                    false,
                    0.0, 0.0, 0.0, 0.0,
                    false,
                    outcome.name(),
                    circleId,
                    circleState,
                    detail
            );
        }
        return new RangedImpactResult(false, outcome, circleId, circleState, dist, 0.0, false);
    }

    private CombatStatSnapshot snapshotSafe(UUID id) {
        if (id == null) {
            return CombatStatSnapshot.baseline();
        }
        if (profileService.hasPersistedProfile(id) || engine.statService().hasNpcStatSheet(id)) {
            return engine.statService().snapshot(id);
        }
        return CombatStatSnapshot.baseline();
    }

    public void removeTracked(UUID projectileId) {
        if (projectileId != null) {
            trackedLaunches.remove(projectileId);
            staleEpisodeLaunches.remove(projectileId);
        }
    }

    public void onEpisodeReset() {
        if (!trackedLaunches.isEmpty()) {
            if (staleEpisodeLaunches.size() > 512) {
                staleEpisodeLaunches.clear();
            }
            staleEpisodeLaunches.putAll(trackedLaunches);
            trackedLaunches.clear();
        }
    }
}
