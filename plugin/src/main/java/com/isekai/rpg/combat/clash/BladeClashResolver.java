package com.isekai.rpg.combat.clash;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.BladeClashHook;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.BladeContactDetail;
import com.isekai.rpg.core.ClassTraitRules;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.ArmorGrade;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * M3b Blade Clash, Parry, Graze, Equal-Power Clash, Power Overwhelm,
 * Deflect, Fast-Thrust Bypass, and Cross Counter Resolver (C2, C3).
 */
public final class BladeClashResolver implements BladeClashHook {

    public interface ParticipantLookup {
        boolean isFastThrust(UUID entityId, long attackId);
        boolean isDeflectAction(UUID entityId, long attackId);
        boolean hasRecentBackInput(UUID entityId, long serverTick, boolean ctxBackInput);
        long currentEpisodeGenId();
        default int requiredParryTier(UUID entityId, long attackId) { return 0; }
        default boolean isParryableAttack(UUID entityId, long attackId) { return true; }
    }

    public interface ClashActionSink {
        void applyActionPause(UUID entityId, int ticks);
        void applyDeflectedRecovery(UUID entityId, int ticks);
        void applyPushback(UUID entityId, Vec3f contactPoint, double magnitude);
        void emitVfx(S2cCombatVfxEvent event);
    }

    public static final class CrossCounterWindow {
        private final long openTick;
        private final long expiresAtTick;
        private final UUID deflectedSourceId;
        private final long deflectedRecoveryUntilTick;
        private boolean consumed;
        private boolean forfeited;
        private int consecutiveRetreatTicks;

        public CrossCounterWindow(
                long openTick,
                long expiresAtTick,
                UUID deflectedSourceId,
                long deflectedRecoveryUntilTick
        ) {
            this.openTick = openTick;
            this.expiresAtTick = expiresAtTick;
            this.deflectedSourceId = deflectedSourceId;
            this.deflectedRecoveryUntilTick = deflectedRecoveryUntilTick;
        }

        public long openTick() { return openTick; }
        public long expiresAtTick() { return expiresAtTick; }
        public UUID deflectedSourceId() { return deflectedSourceId; }
        public long deflectedRecoveryUntilTick() { return deflectedRecoveryUntilTick; }
        public boolean consumed() { return consumed; }
        public boolean forfeited() { return forfeited; }
        public int consecutiveRetreatTicks() { return consecutiveRetreatTicks; }

        public boolean isOpenAt(long tick) {
            return !consumed && !forfeited && tick >= openTick && tick < expiresAtTick;
        }
    }

    private static final ParticipantLookup NOOP_LOOKUP = new ParticipantLookup() {
        @Override public boolean isFastThrust(UUID entityId, long attackId) { return false; }
        @Override public boolean isDeflectAction(UUID entityId, long attackId) { return false; }
        @Override public boolean hasRecentBackInput(UUID entityId, long serverTick, boolean ctxBackInput) { return ctxBackInput; }
        @Override public long currentEpisodeGenId() { return 1L; }
    };

    private static final ClashActionSink NOOP_SINK = new ClashActionSink() {
        @Override public void applyActionPause(UUID entityId, int ticks) {}
        @Override public void applyDeflectedRecovery(UUID entityId, int ticks) {}
        @Override public void applyPushback(UUID entityId, Vec3f contactPoint, double magnitude) {}
        @Override public void emitVfx(S2cCombatVfxEvent event) {}
    };

    private volatile ProfileService profileService;
    private final CombatStatService statService;
    private final GearStaminaService gearService;
    private final BladeSweepEngine sweepEngine;
    private final StaggerService staggerService;
    private final TargetDefenseRegistry targetDefenseRegistry;

    private final Map<UUID, CrossCounterWindow> crossCounters = new ConcurrentHashMap<>();
    public interface ClashCircleLookup {
        long circleIdFor(UUID entityId);
        int circleStateFor(UUID entityId);
        default boolean isActiveDuel(UUID first, UUID second) { return false; }
    }

    private volatile ParticipantLookup participantLookup = NOOP_LOOKUP;
    private volatile ClashActionSink actionSink = NOOP_SINK;
    private volatile CombatJudgmentLogService judgmentLogService;
    private volatile ClashCircleLookup circleLookup = new ClashCircleLookup() {
        @Override public long circleIdFor(UUID entityId) { return 0L; }
        @Override public int circleStateFor(UUID entityId) { return CombatChannelConstants.CIRCLE_NONE; }
    };

    public BladeClashResolver(
            CombatStatService statService,
            GearStaminaService gearService,
            BladeSweepEngine sweepEngine,
            StaggerService staggerService,
            TargetDefenseRegistry targetDefenseRegistry
    ) {
        this(null, statService, gearService, sweepEngine, staggerService, targetDefenseRegistry);
    }

    public BladeClashResolver(
            ProfileService profileService,
            CombatStatService statService,
            GearStaminaService gearService,
            BladeSweepEngine sweepEngine,
            StaggerService staggerService,
            TargetDefenseRegistry targetDefenseRegistry
    ) {
        this.profileService = profileService;
        this.statService = Objects.requireNonNull(statService, "statService must not be null");
        this.gearService = Objects.requireNonNull(gearService, "gearService must not be null");
        this.sweepEngine = Objects.requireNonNull(sweepEngine, "sweepEngine must not be null");
        this.staggerService = staggerService;
        this.targetDefenseRegistry = targetDefenseRegistry;
    }

    public void setProfileService(ProfileService profileService) {
        this.profileService = profileService;
    }

    public void setParticipantLookup(ParticipantLookup lookup) {
        this.participantLookup = lookup != null ? lookup : NOOP_LOOKUP;
    }

    public void setActionSink(ClashActionSink sink) {
        this.actionSink = sink != null ? sink : NOOP_SINK;
    }

    public void setJudgmentLogService(CombatJudgmentLogService judgmentLogService) {
        this.judgmentLogService = judgmentLogService;
    }

    public void setCircleLookup(ClashCircleLookup circleLookup) {
        if (circleLookup != null) {
            this.circleLookup = circleLookup;
        }
    }

    @Override
    public BladeClashOutcome resolveBladeClash(BladeClashContext ctx) {
        if (ctx == null || ctx.attackerId() == null || ctx.defenderId() == null) {
            return BladeClashOutcome.NO_CLASH;
        }
        long tick = ctx.serverTick();
        UUID aId = ctx.attackerId();
        UUID dId = ctx.defenderId();
        long aAtkId = ctx.attackerAttackId();
        long dAtkId = ctx.defenderAttackId();

        BladeContactDetail detail = sweepEngine.getContactDetail(aAtkId, dAtkId, 0);
        CombatStatSnapshot statsA = snapshotWithoutCreatingMobProfile(aId);
        CombatStatSnapshot statsD = snapshotWithoutCreatingMobProfile(dId);

        double powA = effectivePower(ctx.attackerPowerGear(), statsA);
        double powD = effectivePower(ctx.defenderPowerGear(), statsD);

        boolean aFastThrust = ctx.attackerFastThrust() || participantLookup.isFastThrust(aId, aAtkId);
        boolean dFastThrust = participantLookup.isFastThrust(dId, dAtkId);

        boolean aBack = participantLookup.hasRecentBackInput(aId, tick, ctx.attackerBackInput());
        boolean dBack = participantLookup.hasRecentBackInput(dId, tick, ctx.defenderBackInput());
        boolean aDownshift = hasRecentPowerDownshift(aId, tick, ctx.attackerPowerGear());
        boolean dDownshift = hasRecentPowerDownshift(dId, tick, ctx.defenderPowerGear());

        boolean aDeflectIntent = aBack && aDownshift;
        boolean dDeflectIntent = dBack && dDownshift;
        boolean aParryable = participantLookup.isParryableAttack(aId, aAtkId);
        boolean dParryable = participantLookup.isParryableAttack(dId, dAtkId);
        int reqTierOnA = participantLookup.requiredParryTier(aId, aAtkId);
        int reqTierOnD = participantLookup.requiredParryTier(dId, dAtkId);

        Vec3f pt = ctx.contactPoint() != null ? ctx.contactPoint() : new Vec3f(0f, 1.2f, 0f);
        long episode = participantLookup.currentEpisodeGenId();

        // 1. Graze: outer-radius or extreme-tip glancing contact
        if (detail != null && aParryable && dParryable) {
            boolean outerDist = detail.minDistance() > detail.clashRadius() * CombatBalanceConfig.BLADE_GRAZE_DIST_RATIO;
            boolean tipGlance = Math.max(detail.attackerBladeFrac(), detail.defenderBladeFrac()) > CombatBalanceConfig.BLADE_GRAZE_TIP_FRAC;
            if (outerDist || tipGlance) {
                actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_GRAZE, pt, 0.7f, 0, dId));
                BladeClashOutcome out = new BladeClashOutcome(
                        true, false, false, false,
                        CombatBalanceConfig.GRAZE_BODY_DAMAGE_MULT,
                        "GRAZE"
                );
                logClash(episode, tick, aId, dId, statsA, statsD, out, "dist=" + detail.minDistance());
                return out;
            }
        }

        // 2. Fast Thrust Bypass vs wide deflect
        if (aFastThrust && dDeflectIntent && !dFastThrust) {
            BladeClashOutcome out = new BladeClashOutcome(true, false, false, true, 1.0, "FAST_THRUST_BYPASS");
            logClash(episode, tick, aId, dId, statsA, statsD, out, "aFastThrust");
            return out;
        }
        if (dFastThrust && aDeflectIntent && !aFastThrust) {
            BladeClashOutcome out = new BladeClashOutcome(true, true, true, false, 1.0, "FAST_THRUST_BYPASS");
            logClash(episode, tick, dId, aId, statsD, statsA, out, "dFastThrust");
            return out;
        }

        // 3. Deflect (lowering Power Gear + back input <= 3 ticks before blade-first contact)
        if (dDeflectIntent && !aDeflectIntent && aParryable
                && powD <= powA * (1.0 + CombatBalanceConfig.EQUAL_CLASH_POWER_TOLERANCE)) {
            int recTicks = computeDeflectedRecoveryTicks(statsA);
            actionSink.applyDeflectedRecovery(aId, recTicks);
            openDeflectCrossCounterWindow(dId, aId, recTicks, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_DEFLECT, pt, 1.0f, 0, dId));
            BladeClashOutcome out = new BladeClashOutcome(true, true, true, true, 0.0, "DEFLECT");
            logClash(episode, tick, dId, aId, statsD, statsA, out, "recTicks=" + recTicks);
            return out;
        }
        if (aDeflectIntent && !dDeflectIntent && dParryable
                && powA <= powD * (1.0 + CombatBalanceConfig.EQUAL_CLASH_POWER_TOLERANCE)) {
            int recTicks = computeDeflectedRecoveryTicks(statsD);
            actionSink.applyDeflectedRecovery(dId, recTicks);
            openDeflectCrossCounterWindow(aId, dId, recTicks, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_DEFLECT, pt, 1.0f, 0, aId));
            BladeClashOutcome out = new BladeClashOutcome(true, true, true, true, 0.0, "DEFLECT");
            logClash(episode, tick, aId, dId, statsA, statsD, out, "recTicks=" + recTicks);
            return out;
        }

        // 3.5. Parry tier & parryability enforcement (e.g., HEAVY_CLEAVE tier 3 requires powerGear >= 3)
        double maxPow = Math.max(powA, powD);
        double diffRatio = Math.abs(powA - powD) / Math.max(1e-6, maxPow);
        if (!aParryable || (reqTierOnA > 0 && ctx.defenderPowerGear() < reqTierOnA)) {
            actionSink.applyPushback(dId, pt, CombatBalanceConfig.POWER_OVERWHELM_KNOCKBACK);
            accumulateClashStagger(dId, Math.max(0.25, diffRatio), statsD, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_POWER_OVERWHELM, pt, 1.0f, 0, dId));
            BladeClashOutcome out = new BladeClashOutcome(
                    true, false, false, true,
                    CombatBalanceConfig.POWER_OVERWHELM_WEAK_MULT,
                    "POWER_OVERWHELM"
            );
            logClash(episode, tick, aId, dId, statsA, statsD, out,
                    "TIER_INSUFFICIENT:req=" + reqTierOnA + ",actual=" + ctx.defenderPowerGear());
            return out;
        }
        if (!dParryable || (reqTierOnD > 0 && ctx.attackerPowerGear() < reqTierOnD)) {
            actionSink.applyPushback(aId, pt, CombatBalanceConfig.POWER_OVERWHELM_KNOCKBACK);
            accumulateClashStagger(aId, Math.max(0.25, diffRatio), statsA, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_POWER_OVERWHELM, pt, 1.0f, 0, aId));
            BladeClashOutcome out = new BladeClashOutcome(
                    true, true, true, false,
                    CombatBalanceConfig.POWER_OVERWHELM_WEAK_MULT,
                    "POWER_OVERWHELM"
            );
            logClash(episode, tick, dId, aId, statsD, statsA, out,
                    "TIER_INSUFFICIENT:req=" + reqTierOnD + ",actual=" + ctx.attackerPowerGear());
            return out;
        }

        // 4. Equal-Power Clash (<= 10% effective power difference for PvP; matching required tier for PvE up to 18% STR variance)
        boolean pveTierMatch = (reqTierOnA > 0 && ctx.defenderPowerGear() >= reqTierOnA && ctx.attackerPowerGear() == ctx.defenderPowerGear())
                || (reqTierOnD > 0 && ctx.attackerPowerGear() >= reqTierOnD && ctx.attackerPowerGear() == ctx.defenderPowerGear());
        double equalTolerance = pveTierMatch ? 0.18 : CombatBalanceConfig.EQUAL_CLASH_POWER_TOLERANCE;
        if (diffRatio <= equalTolerance) {
            int basePause = CombatBalanceConfig.EQUAL_CLASH_PAUSE_TICKS;
            boolean activeDuel = !pveTierMatch && circleLookup.isActiveDuel(aId, dId);
            int aPause = parryPauseTicks(aId, activeDuel, basePause);
            int dPause = parryPauseTicks(dId, activeDuel, basePause);
            actionSink.applyActionPause(aId, aPause);
            actionSink.applyActionPause(dId, dPause);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_EQUAL_CLASH, pt, 1.0f,
                    CombatBalanceConfig.EQUAL_CLASH_PAUSE_TICKS, dId));
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_HITSTOP, pt, 1.0f,
                    CombatBalanceConfig.EQUAL_CLASH_PAUSE_TICKS, dId));
            BladeClashOutcome out = new BladeClashOutcome(true, true, true, true, 0.0, "EQUAL_CLASH");
            logClash(episode, tick, aId, dId, statsA, statsD, out, "pause=" + aPause + "/" + dPause);
            return out;
        }

        // 5. Power Overwhelm (> 10% difference without valid deflect)
        if (powA > powD) {
            actionSink.applyPushback(dId, pt, CombatBalanceConfig.POWER_OVERWHELM_KNOCKBACK);
            accumulateClashStagger(dId, diffRatio, statsD, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_POWER_OVERWHELM, pt, 1.0f, 0, dId));
            BladeClashOutcome out = new BladeClashOutcome(
                    true, false, false, true,
                    CombatBalanceConfig.POWER_OVERWHELM_WEAK_MULT,
                    "POWER_OVERWHELM"
            );
            logClash(episode, tick, aId, dId, statsA, statsD, out, "winner=" + aId);
            return out;
        } else {
            actionSink.applyPushback(aId, pt, CombatBalanceConfig.POWER_OVERWHELM_KNOCKBACK);
            accumulateClashStagger(aId, diffRatio, statsA, tick);
            actionSink.emitVfx(vfx(tick, episode, CombatChannelConstants.VFX_POWER_OVERWHELM, pt, 1.0f, 0, aId));
            BladeClashOutcome out = new BladeClashOutcome(
                    true, true, true, false,
                    CombatBalanceConfig.POWER_OVERWHELM_WEAK_MULT,
                    "POWER_OVERWHELM"
            );
            logClash(episode, tick, dId, aId, statsD, statsA, out, "winner=" + dId);
            return out;
        }
    }

    private int parryPauseTicks(UUID fighter, boolean activeDuel, int basePause) {
        if (!activeDuel || profileService == null) {
            return basePause;
        }
        String classId = profileService.find(fighter).map(PlayerRpgProfile::getActiveClassId).orElse(null);
        return ClassTraitRules.parryPauseTicks(classId, true, basePause);
    }

    private void logClash(
            long episode,
            long tick,
            UUID actorId,
            UUID targetId,
            CombatStatSnapshot actorStats,
            CombatStatSnapshot targetStats,
            BladeClashOutcome outcome,
            String detail
    ) {
        CombatJudgmentLogService log = this.judgmentLogService;
        if (log == null) {
            return;
        }
        long cid = circleLookup.circleIdFor(actorId);
        int cstate = circleLookup.circleStateFor(actorId);
        if (cid <= 0L) {
            cid = circleLookup.circleIdFor(targetId);
            cstate = circleLookup.circleStateFor(targetId);
        }
        log.record(
                episode, tick, "BLADE_CLASH", actorId, targetId,
                actorStats, targetStats, "BLADE_CLASH/ACTIVE",
                null, false, outcome.clashTypeTag(), false,
                0.0, 0.0, 0.0, 0.0, false, "",
                cid, cstate, detail
        );
    }

    public void openDeflectCrossCounterWindow(
            UUID deflectorId,
            UUID deflectedAttackerId,
            int deflectedRecoveryTicks,
            long serverTick
    ) {
        if (deflectorId == null) {
            return;
        }
        long recUntil = serverTick + Math.max(1, deflectedRecoveryTicks);
        crossCounters.put(deflectorId, new CrossCounterWindow(
                serverTick,
                serverTick + CombatBalanceConfig.CROSS_COUNTER_WINDOW_TICKS,
                deflectedAttackerId,
                recUntil
        ));
    }

    /**
     * External hook for M3c/M3d narrow manual or auto-dodge Cross Counter opening (C3).
     */
    public void openDodgeCrossCounterWindow(UUID entityId, long serverTick) {
        if (entityId == null) {
            return;
        }
        crossCounters.put(entityId, new CrossCounterWindow(
                serverTick,
                serverTick + CombatBalanceConfig.CROSS_COUNTER_WINDOW_TICKS,
                null,
                -1L
        ));
    }

    public boolean isCrossCounterWindowOpen(UUID entityId, long serverTick) {
        CrossCounterWindow w = entityId == null ? null : crossCounters.get(entityId);
        return w != null && w.isOpenAt(serverTick);
    }

    public CrossCounterWindow getCrossCounterWindow(UUID entityId) {
        return entityId == null ? null : crossCounters.get(entityId);
    }

    public boolean consumeCrossCounterIfValid(UUID entityId, long serverTick) {
        CrossCounterWindow w = entityId == null ? null : crossCounters.get(entityId);
        if (w == null || !w.isOpenAt(serverTick)) {
            return false;
        }
        w.consumed = true;
        return true;
    }

    /**
     * Returns true if attacker has an active Cross Counter and target has NOT recovered posture.
     * High AGI + Control deflected targets recover posture sooner and can attempt guard/parry.
     */
    public boolean isCrossCounterUnavoidableAgainst(UUID attackerId, UUID targetId, long serverTick) {
        CrossCounterWindow w = attackerId == null ? null : crossCounters.get(attackerId);
        if (w == null || !w.isOpenAt(serverTick)) {
            return false;
        }
        if (w.deflectedSourceId != null && w.deflectedSourceId.equals(targetId)
                && serverTick >= w.deflectedRecoveryUntilTick) {
            return false;
        }
        return true;
    }

    /**
     * Enforces C3 continuous-retreat forfeit: continuous backward movement without attacking
     * closes an open Cross Counter window early.
     */
    public void recordPostDeflectMovementTick(
            UUID entityId,
            boolean retreatingBack,
            boolean currentlyAttacking,
            long serverTick
    ) {
        CrossCounterWindow w = entityId == null ? null : crossCounters.get(entityId);
        if (w == null || !w.isOpenAt(serverTick)) {
            return;
        }
        if (currentlyAttacking) {
            w.consecutiveRetreatTicks = 0;
            return;
        }
        if (retreatingBack) {
            w.consecutiveRetreatTicks++;
            if (w.consecutiveRetreatTicks >= CombatBalanceConfig.CROSS_COUNTER_RETREAT_FORFEIT_TICKS) {
                w.forfeited = true;
            }
        } else {
            w.consecutiveRetreatTicks = 0;
        }
    }

    public void remove(UUID entityId) {
        if (entityId != null) {
            crossCounters.remove(entityId);
        }
    }

    public void resetAllForEpisode() {
        crossCounters.clear();
    }

    public static int computeDeflectedRecoveryTicks(CombatStatSnapshot deflectedStats) {
        if (deflectedStats == null) {
            return CombatBalanceConfig.DEFLECTED_BASE_RECOVERY_TICKS;
        }
        double agiCtrl = deflectedStats.effectiveCombatAgi() + deflectedStats.effectiveControl();
        return Math.max(
                2,
                (int) Math.round(CombatBalanceConfig.DEFLECTED_BASE_RECOVERY_TICKS
                        - Math.max(0.0, agiCtrl - 20.0) * 0.25)
        );
    }

    private CombatStatSnapshot snapshotWithoutCreatingMobProfile(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        ProfileService ps = this.profileService;
        if (ps != null) {
            if (ps.hasPersistedProfile(entityId) || statService.hasNpcStatSheet(entityId)) {
                return statService.snapshot(entityId);
            }
            return CombatStatSnapshot.baseline();
        }
        return statService.snapshot(entityId);
    }

    private boolean hasRecentPowerDownshift(UUID entityId, long serverTick, int currentPowerGear) {
        GearStaminaState st = gearService.get(entityId);
        if (st == null) {
            return false;
        }
        long downTick = st.lastPowerDownshiftTick();
        if (downTick < 0L || serverTick < downTick) {
            return false;
        }
        return (serverTick - downTick) <= CombatBalanceConfig.DEFLECT_WINDOW_TICKS
                && currentPowerGear < st.lastPowerDownshiftFromTier();
    }

    private void accumulateClashStagger(
            UUID weakerId,
            double diffRatio,
            CombatStatSnapshot weakerStats,
            long serverTick
    ) {
        if (staggerService == null) {
            return;
        }
        TargetCombatProfile profile = targetDefenseRegistry != null ? targetDefenseRegistry.get(weakerId) : null;
        ArmorGrade grade = profile != null ? profile.armorGrade() : ArmorGrade.NONE_SHIRT;
        double traitRes = profile != null ? profile.staggerResistance() : 1.0;
        staggerService.accumulateFromPowerMismatchClash(
                weakerId, diffRatio, weakerStats, grade, traitRes, serverTick
        );
    }

    private static double effectivePower(int powerGear, CombatStatSnapshot stats) {
        int tier = clampGear(powerGear);
        double str = stats != null ? stats.str() : 10.0;
        return CombatBalanceConfig.POWER_MULT_BY_GEAR[tier] * (1.0 + Math.max(0.0, str - 10.0) * 0.03);
    }

    private static int clampGear(int tier) {
        return Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, tier));
    }

    private static S2cCombatVfxEvent vfx(
            long tick,
            long episode,
            int eventType,
            Vec3f pt,
            float intensity,
            int hitstopTicks,
            UUID targetUuid
    ) {
        return new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION,
                tick,
                episode,
                eventType,
                pt.x(), pt.y(), pt.z(),
                0f, 1f, 0f,
                intensity,
                hitstopTicks,
                targetUuid
        );
    }
}
