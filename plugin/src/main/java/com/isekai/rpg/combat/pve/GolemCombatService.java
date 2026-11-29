package com.isekai.rpg.combat.pve;

import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.ActiveAttackState.AttackKind;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.movement.CombatMovementState.AttackPosture;
import com.isekai.rpg.combat.pve.GolemCombatOptions.EvadeLateralBias;
import com.isekai.rpg.combat.pve.TelegraphService.ActiveTelegraphState;
import com.isekai.rpg.combat.pve.TerrainSafetyProbe.ProbeResult;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatService.NpcCombatStats;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.entity.HamletIronGolemPattern;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java M3c Golem PvE Combat Coordinator & Base-Form Dodge AI (D1, D2, D5):
 * - Registers HAMLET_IRON_GOLEM defense/shell/vitals in TargetDefenseRegistry + NpcCombatStats
 *   in CombatStatService (zero players/<mob-uuid>.yml creation)
 * - Drives repeatable 5-pattern cycle/selector, weaponed SkeletonType.HAMLET_IRON_GOLEM sweeps,
 *   non-weapon AoE hazard hits through M3b/DirectDamageRouter, and 0x84 pose state
 * - Cancels active attack + telegraphs immediately upon Critical Stagger
 * - Implements D5 GolemSkillEvadeAI inspecting ONLY predictedBaseFormClipId().
 */
public final class GolemCombatService {

    public static final double PVE_EXTENDED_MIN_X = 782.0;
    public static final double PVE_EXTENDED_MIN_Y = 79.0;
    public static final double PVE_EXTENDED_MIN_Z = 639.0;
    public static final double PVE_EXTENDED_MAX_X = 818.5;
    public static final double PVE_EXTENDED_MAX_Y = 86.0;
    public static final double PVE_EXTENDED_MAX_Z = 661.5;

    public static final double SAFE_WAIT_MIN_X = 776.0;
    public static final double SAFE_WAIT_MAX_X = 781.5;
    public static final double SAFE_WAIT_MIN_Z = 640.0;
    public static final double SAFE_WAIT_MAX_Z = 646.5;

    public record GolemPoseSnapshot(
            String clipId,
            float clipTick,
            MotionPhase phase,
            int poseFlags,
            float facingYaw
    ) {
    }

    public record GolemSkillEvadeResult(
            boolean evaded,
            double newX,
            double newY,
            double newZ,
            String observedBaseClipId,
            String reason
    ) {
    }

    public static final class ActiveGolemPatternAttack {
        private final long serial;
        private final HamletIronGolemPattern pattern;
        private final UUID targetId;
        private final float facingYaw;
        private final long prepStartTick;
        private final long activeTick;
        private final long activeEndTick;
        private final long recoveryEndsTick;
        private final List<ActiveTelegraphState> telegraphs;
        private final boolean weaponed;
        private final Set<UUID> resolvedAoETargets = new HashSet<>();

        ActiveGolemPatternAttack(
                long serial,
                HamletIronGolemPattern pattern,
                UUID targetId,
                float facingYaw,
                long prepStartTick,
                List<ActiveTelegraphState> telegraphs,
                boolean weaponed
        ) {
            this.serial = serial;
            this.pattern = pattern;
            this.targetId = targetId;
            this.facingYaw = facingYaw;
            this.prepStartTick = prepStartTick;
            this.activeTick = prepStartTick + Math.max(1, pattern.preparationTicks());
            this.activeEndTick = this.activeTick + Math.max(1, pattern.activeTicks());
            this.recoveryEndsTick = this.activeEndTick + Math.max(0, pattern.recoveryTicks());
            this.telegraphs = List.copyOf(telegraphs);
            this.weaponed = weaponed;
        }

        public long serial() { return serial; }
        public HamletIronGolemPattern pattern() { return pattern; }
        public UUID targetId() { return targetId; }
        public float facingYaw() { return facingYaw; }
        public long prepStartTick() { return prepStartTick; }
        public long activeTick() { return activeTick; }
        public long activeEndTick() { return activeEndTick; }
        public long recoveryEndsTick() { return recoveryEndsTick; }
        public List<ActiveTelegraphState> telegraphs() { return telegraphs; }
        public boolean weaponed() { return weaponed; }
        public boolean markAoETargetResolved(UUID targetId) { return resolvedAoETargets.add(targetId); }
    }

    private final CombatEngineService engine;
    private final TelegraphService telegraphService;
    private final AutoDodgeService autoDodgeService;
    private final GolemCombatOptions options = new GolemCombatOptions();
    private final AtomicLong attackSerialSeq = new AtomicLong(0L);

    private volatile UUID activeGolemId;
    private volatile double golemX;
    private volatile double golemY;
    private volatile double golemZ;
    private volatile float golemYaw;
    private volatile ActiveGolemPatternAttack activeAttack;
    private volatile long recoveryEndsTick;
    private volatile long lastWeaponSweepTick = Long.MIN_VALUE;
    private volatile int patternCycleIndex;
    private volatile long patternSeed = 0L;

    private final Map<UUID, Set<Long>> evadedBaseAttacks = new ConcurrentHashMap<>();

    public GolemCombatService(
            CombatEngineService engine,
            TelegraphService telegraphService,
            AutoDodgeService autoDodgeService
    ) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.telegraphService = Objects.requireNonNull(telegraphService, "telegraphService must not be null");
        this.autoDodgeService = Objects.requireNonNull(autoDodgeService, "autoDodgeService must not be null");
    }

    public GolemCombatOptions options() {
        return options;
    }

    public TelegraphService telegraphService() {
        return telegraphService;
    }

    public AutoDodgeService autoDodgeService() {
        return autoDodgeService;
    }

    public UUID activeGolemId() {
        return activeGolemId;
    }

    public ActiveGolemPatternAttack activeAttack() {
        return activeAttack;
    }

    public double golemX() { return golemX; }
    public double golemY() { return golemY; }
    public double golemZ() { return golemZ; }
    public float golemYaw() { return golemYaw; }

    public long recoveryEndsTick() {
        return recoveryEndsTick;
    }

    public long patternSeed() {
        return patternSeed;
    }

    public void setPatternSeed(long patternSeed) {
        this.patternSeed = patternSeed;
        this.patternCycleIndex = (int) Math.floorMod(patternSeed, Math.max(1, HamletIronGolemPattern.allPatterns().size()));
    }

    public void syncOptionsToLiveGolem() {
        UUID id = this.activeGolemId;
        if (id == null) {
            return;
        }
        TargetDefenseRegistry reg = engine.targetDefenseRegistry();
        if (reg != null) {
            TargetCombatProfile existing = reg.get(id);
            double prevRatio = existing != null && existing.maxDefense() > 0.0
                    ? Math.max(0.0, Math.min(1.0, existing.currentDefense() / existing.maxDefense()))
                    : 1.0;
            reg.register(new TargetCombatProfile(
                    id, true, options.maxDefense(), options.maxDefense() * prevRatio,
                    ArmorGrade.HEAVY, options.shellHardness(), options.exposedVitalMask(), options.staggerResistance()
            ));
        }
        engine.statService().registerNpcStatSheet(id, new NpcCombatStats(
                options.str(), options.agi(), 10.0, options.vit(), options.dex(),
                options.def(), options.reaction(), options.insight()
        ));
        StaggerService stag = engine.staggerService();
        if (stag != null) {
            stag.setThreshold(id, options.staggerThreshold());
        }
    }

    public static boolean isWithinArenaBounds(
            double x, double y, double z,
            double centerX, double centerY, double centerZ,
            double radius, double verticalRange,
            boolean extendedBoundsEnabled
    ) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return false;
        }
        if (x >= SAFE_WAIT_MIN_X && x <= SAFE_WAIT_MAX_X && z >= SAFE_WAIT_MIN_Z && z <= SAFE_WAIT_MAX_Z) {
            return false;
        }
        if (extendedBoundsEnabled) {
            return x >= PVE_EXTENDED_MIN_X && x <= PVE_EXTENDED_MAX_X
                    && y >= PVE_EXTENDED_MIN_Y && y <= PVE_EXTENDED_MAX_Y
                    && z >= PVE_EXTENDED_MIN_Z && z <= PVE_EXTENDED_MAX_Z;
        }
        double maxY = (Math.abs(centerY - 81.0) < 0.01 && verticalRange >= 4.0)
                ? Math.max(centerY + verticalRange, PVE_EXTENDED_MAX_Y)
                : centerY + verticalRange;
        double minY = centerY - verticalRange;
        return y >= minY && y <= maxY && Math.hypot(x - centerX, z - centerZ) <= radius;
    }

    public void registerGolem(UUID golemId, double x, double y, double z, float yaw) {
        Objects.requireNonNull(golemId, "golemId must not be null");
        this.activeGolemId = golemId;
        this.golemX = x;
        this.golemY = y;
        this.golemZ = z;
        this.golemYaw = yaw;
        this.activeAttack = null;
        this.recoveryEndsTick = 0L;

        TargetDefenseRegistry reg = engine.targetDefenseRegistry();
        if (reg != null) {
            reg.register(TargetCombatProfile.ironGolem(
                    golemId, options.maxDefense(), options.shellHardness(), options.exposedVitalMask()
            ));
        }
        engine.statService().registerNpcStatSheet(golemId, new NpcCombatStats(
                options.str(), options.agi(), 10.0, options.vit(), options.dex(),
                options.def(), options.reaction(), options.insight()
        ));
        StaggerService stag = engine.staggerService();
        if (stag != null) {
            stag.setThreshold(golemId, options.staggerThreshold());
        }
        engine.setEntitySkeletonType(golemId, SkeletonType.HAMLET_IRON_GOLEM);
        engine.recordWorldPosition(golemId, x, y, z);
    }

    public void syncGolemTransform(UUID golemId, double x, double y, double z, float yaw) {
        if (golemId == null || !golemId.equals(activeGolemId)) {
            return;
        }
        this.golemX = x;
        this.golemY = y;
        this.golemZ = z;
        this.golemYaw = yaw;
        engine.recordWorldPosition(golemId, x, y, z);
    }

    public void unregisterGolem(UUID golemId) {
        if (golemId == null) {
            return;
        }
        cancelActiveAttack(golemId);
        if (golemId.equals(activeGolemId)) {
            activeGolemId = null;
        }
        evadedBaseAttacks.remove(golemId);
        TargetDefenseRegistry reg = engine.targetDefenseRegistry();
        if (reg != null) {
            reg.remove(golemId);
        }
        CombatStatService stats = engine.statService();
        stats.unregisterNpcStatSheet(golemId);
        StaggerService stag = engine.staggerService();
        if (stag != null) {
            stag.remove(golemId);
        }
        engine.onPlayerDisconnect(golemId);
    }

    public void onCriticalStagger(UUID entityId) {
        if (entityId != null && entityId.equals(activeGolemId)) {
            cancelActiveAttack(entityId);
        }
    }

    public void cancelActiveAttack(UUID golemId) {
        if (golemId == null) {
            return;
        }
        if (golemId.equals(activeGolemId)) {
            this.activeAttack = null;
        }
        engine.cancelActiveAttack(golemId);
        telegraphService.cancelTelegraphsForSource(golemId);
    }

    public HamletIronGolemPattern selectNextPattern() {
        String locked = options.lockedPatternId();
        if (locked != null) {
            HamletIronGolemPattern found = HamletIronGolemPattern.byId(locked);
            if (found != null) {
                return options.resolvePattern(found);
            }
        }
        List<HamletIronGolemPattern> all = HamletIronGolemPattern.allPatterns();
        HamletIronGolemPattern next = all.get(Math.floorMod(patternCycleIndex++, all.size()));
        return options.resolvePattern(next);
    }

    public ActiveGolemPatternAttack startPatternAttack(
            UUID golemId,
            HamletIronGolemPattern requestedPattern,
            UUID targetId,
            double gx, double gy, double gz,
            float facingYaw,
            long serverTick,
            long episodeGenId
    ) {
        if (golemId == null || engine.isCriticallyStaggered(golemId)) {
            return null;
        }
        HamletIronGolemPattern pattern = options.resolvePattern(requestedPattern);
        this.golemX = gx;
        this.golemY = gy;
        this.golemZ = gz;
        this.golemYaw = facingYaw;
        engine.recordWorldPosition(golemId, gx, gy, gz);

        List<ActiveTelegraphState> telegraphs = telegraphService.spawnPatternTelegraphs(
                episodeGenId, golemId, pattern, gx, gy, gz, facingYaw, serverTick, options.exposedVitalMask());

        boolean isWeaponed = (pattern.weaponed() && pattern.parryable())
                || (options.weaponedVariant() && !(pattern.weaponed() && !pattern.parryable()));
        long serial = attackSerialSeq.incrementAndGet();
        ActiveGolemPatternAttack atk = new ActiveGolemPatternAttack(
                serial, pattern, targetId, facingYaw, serverTick, telegraphs, isWeaponed
        );
        this.activeAttack = atk;
        this.recoveryEndsTick = atk.recoveryEndsTick();

        if (isWeaponed) {
            int powerGear = options.effectivePowerGear(pattern);
            float powerMult = CombatBalanceConfig.POWER_MULT_BY_GEAR[Math.max(0, Math.min(3, powerGear))];
            ActiveAttackState weaponAtk = new ActiveAttackState(
                    serial,
                    episodeGenId,
                    AttackKind.SLASH,
                    AttackPosture.STANDING,
                    pattern.clipId(),
                    pattern.clipId(),
                    serverTick,
                    1.0f,
                    powerMult,
                    0,
                    powerGear,
                    pattern.damage(),
                    0,
                    0f, 0f, 0f, 0f, 0f,
                    false, false, false, false,
                    null, false, 0, null, null, null
            );
            engine.registerNpcActiveAttack(golemId, SkeletonType.HAMLET_IRON_GOLEM, weaponAtk);
        }
        return atk;
    }

    public void tickGolemStatsAndStagger(UUID golemId, long serverTick) {
        if (golemId == null) {
            return;
        }
        CombatStatSnapshot stats = engine.statService().snapshot(golemId);
        StaggerService stag = engine.staggerService();
        if (stag != null) {
            stag.tickEntity(golemId, stats, serverTick);
        }
        if (engine.isCriticallyStaggered(golemId)) {
            cancelActiveAttack(golemId);
        }
    }

    /**
     * Advances a weaponed Golem attack sweep via CombatEngineService + BladeSweepEngine + BladeClashResolver.
     */
    public List<SweepTickEvent> stepWeaponedSweep(
            UUID golemId,
            long serverTick,
            List<ArticulatedTargetVolume> targets
    ) {
        if (golemId == null || !golemId.equals(activeGolemId)) {
            return List.of();
        }
        ActiveGolemPatternAttack atk = this.activeAttack;
        if (atk == null || !atk.weaponed() || engine.isCriticallyStaggered(golemId)) {
            return List.of();
        }
        if (lastWeaponSweepTick == serverTick) {
            return List.of();
        }
        lastWeaponSweepTick = serverTick;
        ActiveAttackState weaponAtk = engine.getActiveAttack(golemId);
        if (weaponAtk != null && serverTick >= atk.prepStartTick()) {
            weaponAtk.setClipTick((float) (serverTick - atk.prepStartTick()));
        }
        List<SweepTickEvent> events = engine.stepActiveAttackSweep(
                golemId,
                SkeletonType.HAMLET_IRON_GOLEM,
                serverTick,
                golemX, golemY, golemZ,
                atk.facingYaw(), 0.0f,
                targets,
                Integer.MAX_VALUE,
                null
        );
        if (engine.getActiveAttack(golemId) == null && serverTick >= atk.activeEndTick()) {
            this.activeAttack = null;
            telegraphService.cancelTelegraphsForSource(golemId);
        }
        return events;
    }

    /**
     * Evaluates D5 Base-Form Dodge AI against an attacking player's ActiveAttackState.
     * STRICT INVARIANT: inspects ONLY attackerAttack.predictedBaseFormClipId(), never actualClipId().
     */
    public GolemSkillEvadeResult evaluateBaseFormDodgeAI(
            UUID golemId,
            UUID attackerId,
            ActiveAttackState attackerAttack,
            double ax, double ay, double az,
            float attackerYaw,
            double gx, double gy, double gz,
            TerrainSafetyProbe probe,
            long serverTick
    ) {
        if (!options.baseFormDodgeAiEnabled() || golemId == null || attackerAttack == null) {
            return new GolemSkillEvadeResult(false, gx, gy, gz, null, "DISABLED_OR_NULL");
        }
        if (engine.isCriticallyStaggered(golemId) || engine.getActionPauseTicks(golemId) > 0) {
            return new GolemSkillEvadeResult(false, gx, gy, gz, attackerAttack.predictedBaseFormClipId(), "STAGGERED_OR_PAUSED");
        }
        String predictedBaseClip = attackerAttack.predictedBaseFormClipId();
        if (!JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT.equals(predictedBaseClip)) {
            return new GolemSkillEvadeResult(false, gx, gy, gz, predictedBaseClip, "NOT_BASE_SKILL");
        }

        Set<Long> evadedSet = evadedBaseAttacks.computeIfAbsent(golemId, id -> ConcurrentHashMap.newKeySet());
        if (!evadedSet.add(attackerAttack.attackId())) {
            return new GolemSkillEvadeResult(false, gx, gy, gz, predictedBaseClip, "ALREADY_EVADED");
        }

        double yawRad = Math.toRadians(attackerYaw);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double leftX = Math.cos(yawRad);  // MC +X at yaw=0
        double leftZ = Math.sin(yawRad);

        double dx = gx - ax;
        double dz = gz - az;
        double fwdDist = dx * fwdX + dz * fwdZ;
        double latDist = dx * leftX + dz * leftZ;
        if (fwdDist < -0.3 || fwdDist > 2.75 || Math.abs(latDist) > 1.15 || Math.abs(gy - ay) > 2.0) {
            return new GolemSkillEvadeResult(false, gx, gy, gz, predictedBaseClip, "OUT_OF_STRAIGHT_CORRIDOR");
        }

        TerrainSafetyProbe safeProbe = probe != null ? probe : TerrainSafetyProbe.flat(gy);
        double evadeDist = 1.45;
        double firstDir = (options.evadeLateralBias() == EvadeLateralBias.RIGHT_OF_ATTACKER) ? -1.0 : 1.0;

        for (double dirSign : new double[]{firstDir, -firstDir}) {
            double targetX = gx + leftX * dirSign * evadeDist;
            double targetZ = gz + leftZ * dirSign * evadeDist;
            if (safeProbe.probePath(gx, gy, gz, targetX, gy, targetZ, 0.70f, 2.70f) == ProbeResult.SAFE) {
                this.golemX = targetX;
                this.golemY = gy;
                this.golemZ = targetZ;
                engine.recordWorldPosition(golemId, targetX, gy, targetZ);
                return new GolemSkillEvadeResult(true, targetX, gy, targetZ, predictedBaseClip, "EVADED_STRAIGHT_CORRIDOR");
            }
        }
        return new GolemSkillEvadeResult(false, gx, gy, gz, predictedBaseClip, "EVADE_BLOCKED");
    }

    /**
     * Returns the authoritative 0x84 pose snapshot for HAMLET_IRON_GOLEM on serverTick.
     */
    public GolemPoseSnapshot buildPoseSnapshot(UUID golemId, long serverTick, float fallbackYaw) {
        int flags = CombatChannelConstants.POSE_FLAG_VISIBLE;
        if (engine.isCriticallyStaggered(golemId)) {
            flags |= CombatChannelConstants.POSE_FLAG_STAGGERED;
        }
        ActiveAttackState weaponAtk = engine.getActiveAttack(golemId);
        ActiveGolemPatternAttack patAtk = (golemId != null && golemId.equals(activeGolemId)) ? this.activeAttack : null;

        boolean drawn = options.weaponedVariant() || (patAtk != null && patAtk.weaponed()) || weaponAtk != null;
        if (drawn) {
            flags |= CombatChannelConstants.POSE_FLAG_COMBAT_DRAWN;
        }

        if (weaponAtk != null) {
            String clipId = weaponAtk.clipId();
            float clipTick = (patAtk != null && serverTick >= patAtk.prepStartTick())
                    ? (float) (serverTick - patAtk.prepStartTick())
                    : weaponAtk.clipTick();
            MotionPhase phase = JointPoseEvaluator.phaseForClip(clipId, clipTick);
            float yaw = patAtk != null ? patAtk.facingYaw() : fallbackYaw;
            return new GolemPoseSnapshot(clipId, clipTick, phase, flags, yaw);
        }

        if (patAtk != null) {
            String clipId = patAtk.pattern().clipId();
            float clipTick = Math.max(0.0f, (float) (serverTick - patAtk.prepStartTick()));
            MotionPhase phase = JointPoseEvaluator.phaseForClip(clipId, clipTick);
            return new GolemPoseSnapshot(clipId, clipTick, phase, flags, patAtk.facingYaw());
        }

        return new GolemPoseSnapshot(
                JointPoseEvaluator.CLIP_IDLE_STANCE,
                (float) (serverTick % 100L),
                MotionPhase.RECOVERY,
                flags,
                fallbackYaw
        );
    }

    public void onEpisodeReset() {
        if (activeGolemId != null) {
            cancelActiveAttack(activeGolemId);
            TargetDefenseRegistry reg = engine.targetDefenseRegistry();
            if (reg != null) {
                reg.resetTarget(activeGolemId);
            }
            StaggerService stag = engine.staggerService();
            if (stag != null) {
                stag.resetEntity(activeGolemId);
            }
        }
        activeAttack = null;
        recoveryEndsTick = 0L;
        lastWeaponSweepTick = Long.MIN_VALUE;
        patternCycleIndex = (int) Math.floorMod(patternSeed, Math.max(1, HamletIronGolemPattern.allPatterns().size()));
        evadedBaseAttacks.clear();
        telegraphService.onEpisodeReset();
        autoDodgeService.onEpisodeReset();
    }
}
