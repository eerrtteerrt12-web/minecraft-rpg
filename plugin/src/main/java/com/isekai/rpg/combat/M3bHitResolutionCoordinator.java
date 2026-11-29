package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.rpg.combat.DirectDamageRouter.DirectHitOutcome;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.HitResolutionHook;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.UnifiedDefenseService;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * M3b Body Hit Resolution Coordinator implementing C1 (vitals + DEX + non-player defense),
 * C3 (Cross Counter consumption & multiplicative Vital x Cross Counter stack),
 * C4 (Stagger accumulation & Critical Stagger trigger),
 * C5 (Soft vs Armored STR/AGI balance), and 0x88 VFX emission.
 */
public final class M3bHitResolutionCoordinator implements HitResolutionHook {

    private final ProfileService profileService;
    private final UnifiedDefenseService defenseService;
    private final CombatStatService statService;
    private final GearStaminaService gearService;
    private final CombatResolverService combatResolver;
    private final DirectDamageRouter damageRouter;
    private final TargetDefenseRegistry targetDefenseRegistry;
    private final BladeClashResolver clashResolver;
    private final StaggerService staggerService;

    public interface HitCircleLookup {
        long circleIdFor(UUID entityId);
        int circleStateFor(UUID entityId);
    }

    private volatile Function<UUID, ActiveAttackState> activeAttackLookup = id -> null;
    private volatile Function<UUID, float[]> attackerPositionLookup = id -> null;
    private volatile Consumer<S2cCombatVfxEvent> vfxSink = ev -> {};
    private volatile LongSupplier episodeGenIdSupplier = () -> 1L;
    private volatile CombatJudgmentLogService judgmentLogService;
    private volatile HitCircleLookup circleLookup = new HitCircleLookup() {
        @Override public long circleIdFor(UUID entityId) { return 0L; }
        @Override public int circleStateFor(UUID entityId) { return CombatChannelConstants.CIRCLE_NONE; }
    };

    public M3bHitResolutionCoordinator(
            ProfileService profileService,
            UnifiedDefenseService defenseService,
            CombatStatService statService,
            GearStaminaService gearService,
            CombatResolverService combatResolver,
            DirectDamageRouter damageRouter,
            TargetDefenseRegistry targetDefenseRegistry,
            BladeClashResolver clashResolver,
            StaggerService staggerService
    ) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.defenseService = Objects.requireNonNull(defenseService, "defenseService must not be null");
        this.statService = Objects.requireNonNull(statService, "statService must not be null");
        this.gearService = Objects.requireNonNull(gearService, "gearService must not be null");
        this.combatResolver = Objects.requireNonNull(combatResolver, "combatResolver must not be null");
        this.damageRouter = Objects.requireNonNull(damageRouter, "damageRouter must not be null");
        this.targetDefenseRegistry = Objects.requireNonNull(targetDefenseRegistry, "targetDefenseRegistry must not be null");
        this.clashResolver = clashResolver;
        this.staggerService = staggerService;
    }

    public void setActiveAttackLookup(Function<UUID, ActiveAttackState> activeAttackLookup) {
        this.activeAttackLookup = activeAttackLookup != null ? activeAttackLookup : id -> null;
    }

    public void setAttackerPositionLookup(Function<UUID, float[]> attackerPositionLookup) {
        this.attackerPositionLookup = attackerPositionLookup != null ? attackerPositionLookup : id -> null;
    }

    public void setVfxSink(Consumer<S2cCombatVfxEvent> vfxSink) {
        this.vfxSink = vfxSink != null ? vfxSink : ev -> {};
    }

    public void setEpisodeGenIdSupplier(LongSupplier episodeGenIdSupplier) {
        this.episodeGenIdSupplier = episodeGenIdSupplier != null ? episodeGenIdSupplier : () -> 1L;
    }

    public void setJudgmentLogService(CombatJudgmentLogService judgmentLogService) {
        this.judgmentLogService = judgmentLogService;
    }

    public void setCircleLookup(HitCircleLookup circleLookup) {
        if (circleLookup != null) {
            this.circleLookup = circleLookup;
        }
    }

    @Override
    public BodyHitOutcome resolveBodyHit(BodyHitContext ctx) {
        if (ctx == null || ctx.targetId() == null) {
            return new BodyHitOutcome(null, 0.0, false, "NONE");
        }
        UUID attackerId = ctx.attackerId();
        UUID targetId = ctx.targetId();
        long tick = ctx.serverTick();
        long episode = episodeGenIdSupplier.getAsLong();

        CombatStatSnapshot attackerStats = snapshotWithoutCreatingMobProfile(attackerId);
        CombatStatSnapshot targetStats = snapshotWithoutCreatingMobProfile(targetId);

        ActiveAttackState atk = attackerId != null ? activeAttackLookup.apply(attackerId) : null;
        GearStaminaState gear = attackerId != null ? gearService.get(attackerId) : null;
        int speedGear = atk != null ? atk.snapshotSpeedGear() : (gear != null ? gear.speedGear() : 0);
        int powerGear = atk != null ? atk.snapshotPowerGear() : (gear != null ? gear.powerGear() : 0);

        boolean isPlayerProfile = profileService.hasPersistedProfile(targetId);
        TargetCombatProfile mobProfile = isPlayerProfile ? null : targetDefenseRegistry.get(targetId);
        ArmorGrade effectiveGrade = mobProfile != null ? mobProfile.armorGrade()
                : (ctx.armorGrade() != null ? ctx.armorGrade() : ArmorGrade.NONE_SHIRT);
        boolean hasDefensePool = isPlayerProfile ? ctx.targetHasDefensePool()
                : (mobProfile != null ? mobProfile.hasDefensePool() : ctx.targetHasDefensePool());
        double shellHardness = isPlayerProfile ? 0.0
                : targetDefenseRegistry.resolveShellHardness(targetId, effectiveGrade, hasDefensePool);

        // C1: Vital multiplier (strictly 1.0 unless physical vital sub-volume contact occurred)
        double vitalMult = VitalZoneResolver.computeVitalMultiplier(ctx.vitalHit(), attackerStats.dex());

        // C3: Single-use Cross Counter consumption & multiplicative Vital x Cross Counter stack
        boolean usedCrossCounter = clashResolver != null && attackerId != null
                && clashResolver.consumeCrossCounterIfValid(attackerId, tick);
        double ccMult = usedCrossCounter
                ? com.isekai.rpg.combat.engine.CombatBalanceConfig.CROSS_COUNTER_MULTIPLIER
                : 1.0;
        double vitalAndCounterMult = vitalMult * ccMult;

        // C5: Soft vs Armored STR/AGI target balance factor
        double balanceMult = combatResolver.computeBalanceTargetFactor(
                attackerStats, speedGear, powerGear, hasDefensePool, effectiveGrade, shellHardness
        );

        double clashWeakMult = ctx.clashOutcome() != null ? ctx.clashOutcome().weakSideBodyDamageMultiplier() : 1.0;
        double rawDmg = ctx.baseDamage() * ctx.powerMultiplier() * clashWeakMult * vitalAndCounterMult * balanceMult;

        double preDefense = 0.0;
        if (hasDefensePool) {
            if (isPlayerProfile) {
                preDefense = defenseService.getDefense(targetId);
            } else {
                preDefense = targetDefenseRegistry.getOrCreate(targetId, true, effectiveGrade).currentDefense();
            }
        }
        double hpPre = damageRouter.currentTargetHp(targetId);

        double kbMag = combatResolver.computeKnockbackMagnitude(rawDmg, effectiveGrade);
        Vec3f pt = ctx.contactPoint() != null ? ctx.contactPoint() : new Vec3f(0f, 1.2f, 0f);
        float[] aPos = attackerId != null ? attackerPositionLookup.apply(attackerId) : null;
        Vec3f kbDir = aPos != null
                ? new Vec3f(pt.x() - aPos[0], 0f, pt.z() - aPos[2])
                : new Vec3f(0f, 0f, 1f);

        DirectHitOutcome res = damageRouter.applyDedicatedHit(
                attackerId,
                targetId,
                rawDmg,
                ctx.location(),
                effectiveGrade,
                hasDefensePool,
                kbMag,
                kbDir
        );

        double postDefense = res.defenseResult() != null ? res.defenseResult().remainingDefense() : preDefense;
        double hpPost = damageRouter.currentTargetHp(targetId);
        boolean shattered = hasDefensePool && preDefense > 0.0
                && res.defenseResult() != null && res.defenseResult().defenseExhausted();

        if (usedCrossCounter) {
            vfxSink.accept(vfx(tick, episode, CombatChannelConstants.VFX_CROSS_COUNTER, pt, 1.2f, targetId));
        }
        if (ctx.vitalHit()) {
            vfxSink.accept(vfx(tick, episode, CombatChannelConstants.VFX_VITAL_HIT, pt, 1.1f, targetId));
        }
        if (shattered) {
            vfxSink.accept(vfx(tick, episode, CombatChannelConstants.VFX_DEFENSE_SHATTER, pt, 1.3f, targetId));
        }

        boolean staggerTriggered = false;
        if (staggerService != null && res.scaledRawDamage() > 0.0) {
            double traitResist = mobProfile != null ? mobProfile.staggerResistance() : 1.0;
            boolean parryFollowUp = ctx.clashOutcome() != null && ctx.clashOutcome().matched()
                    && "POWER_OVERWHELM".equals(ctx.clashOutcome().clashTypeTag());
            staggerTriggered = staggerService.accumulateFromHit(
                    targetId,
                    res.scaledRawDamage(),
                    powerGear,
                    ctx.vitalHit(),
                    usedCrossCounter,
                    parryFollowUp,
                    attackerStats,
                    targetStats,
                    effectiveGrade,
                    traitResist,
                    tick
            );
        }

        String tag = usedCrossCounter
                ? (ctx.vitalHit() ? "CROSS_COUNTER_VITAL" : "CROSS_COUNTER")
                : (ctx.vitalHit() ? "VITAL" : "DIRECT");

        CombatJudgmentLogService log = this.judgmentLogService;
        if (log != null) {
            long cid = circleLookup.circleIdFor(targetId);
            int cstate = circleLookup.circleStateFor(targetId);
            if (cid <= 0L && attackerId != null) {
                cid = circleLookup.circleIdFor(attackerId);
                cstate = circleLookup.circleStateFor(attackerId);
            }
            String inputPhase = atk != null ? (atk.kind().name() + "/" + (atk.awaitingGesture() ? "AWAIT" : "ACTIVE")) : "DIRECT";
            String clashTag = (ctx.clashOutcome() != null && ctx.clashOutcome().matched()) ? ctx.clashOutcome().clashTypeTag() : "";
            log.record(
                    episode, tick, "BODY_HIT", attackerId, targetId,
                    attackerStats, targetStats, inputPhase, ctx.location(), ctx.vitalHit(),
                    clashTag, usedCrossCounter, preDefense, postDefense, hpPre, hpPost,
                    staggerTriggered, "", cid, cstate,
                    "tag=" + tag + " hpApplied=" + res.hpDamageApplied()
            );
        }

        return new BodyHitOutcome(res.defenseResult(), res.hpDamageApplied(), res.lethal(), tag);
    }

    private CombatStatSnapshot snapshotWithoutCreatingMobProfile(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        if (profileService.hasPersistedProfile(entityId) || statService.hasNpcStatSheet(entityId)) {
            return statService.snapshot(entityId);
        }
        return CombatStatSnapshot.baseline();
    }

    private static S2cCombatVfxEvent vfx(
            long tick,
            long episode,
            int eventType,
            Vec3f pt,
            float intensity,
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
                0,
                targetUuid
        );
    }
}
