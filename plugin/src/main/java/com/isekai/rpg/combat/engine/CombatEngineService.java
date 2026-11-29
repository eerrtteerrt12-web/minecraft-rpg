package com.isekai.rpg.combat.engine;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cDebugBladeState;
import com.isekai.rpg.combat.CombatResolverService;
import com.isekai.rpg.combat.CombatStateService;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.DirectDamageRouter.DirectHitOutcome;
import com.isekai.rpg.combat.M3bHitResolutionCoordinator;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.ActiveAttackState.AttackKind;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.movement.CombatMovementState;
import com.isekai.rpg.combat.movement.CombatMovementState.AttackPosture;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.PvpCircleState;
import com.isekai.rpg.combat.pvp.PvpInsightService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.combat.skill.SkillDefinition;
import com.isekai.rpg.combat.skill.SkillDefinition.SkillForm;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeClashHook;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sweep.HitResolutionHook;
import com.isekai.rpg.combat.sweep.HitResolutionHook.BodyHitOutcome;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.DefenseHitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Pure-Java 20-TPS Authoritative Combat Engine Coordinator (M3a: A2, A3, A5, B1-B7).
 * Wires CombatStatService, GearStaminaService, CombatMovementService, CombatStateService,
 * SkillRegistry, BladeSweepEngine, and DirectDamageRouter without any Bukkit.* dependencies.
 */
public final class CombatEngineService {

    public static final double BASE_SLASH_DAMAGE = 6.0;
    public static final double BASE_THRUST_DAMAGE = 5.2;

    private final ProfileService profileService;
    private final CombatStatService statService;
    private final GearStaminaService gearService;
    private final CombatMovementService movementService;
    private final CombatStateService combatStateService;
    private final SkillRegistry skillRegistry;
    private final BladeSweepEngine sweepEngine;
    private final DirectDamageRouter damageRouter;
    private final CombatResolverService combatResolver;

    private final Map<UUID, ActiveAttackState> activeAttacks = new ConcurrentHashMap<>();
    private final Map<UUID, Float> lastBodyYaw = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> lastMoveMask = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastBackInputTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> actionPauseTicks = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> deflectedRecoveryTicks = new ConcurrentHashMap<>();
    private final Map<UUID, float[]> lastWorldPositions = new ConcurrentHashMap<>();
    private final Map<UUID, SkeletonType> entitySkeletonTypes = new ConcurrentHashMap<>();
    private final Set<UUID> deferredStaggerSweepEntities = ConcurrentHashMap.newKeySet();
    private final Set<UUID> pendingDeferredStaggerRemovals = ConcurrentHashMap.newKeySet();
    private final AtomicLong attackIdSeq = new AtomicLong(0L);

    private volatile boolean strictDrawGate = false;
    private volatile long lastKnownEpisodeGenId = 1L;
    private volatile LongSupplier episodeGenIdSupplier = null;
    private volatile LongSupplier canonicalTickProvider = null;
    private volatile BladeClashHook clashHook = BladeClashHook.PASSTHROUGH;
    private volatile HitResolutionHook hitResolutionHookOverride = null;
    private volatile Predicate<UUID> criticalStaggerPredicate = id -> false;
    private volatile StaggerService staggerService;
    private volatile BladeClashResolver clashResolver;
    private volatile TargetDefenseRegistry targetDefenseRegistry;
    private volatile TelegraphService telegraphService;
    private volatile AutoDodgeService autoDodgeService;
    private volatile GolemCombatService golemCombatService;
    private volatile CombatCircleService combatCircleService;
    private volatile PvpInsightService pvpInsightService;
    private volatile HumanoidPvpOpponentService humanoidPvpOpponentService;
    private volatile RangedPvpValidationService rangedPvpValidationService;
    private volatile CombatJudgmentLogService judgmentLogService;
    private volatile M3bHitResolutionCoordinator hitResolutionCoordinator;
    private volatile Consumer<S2cCombatVfxEvent> vfxEventSink = ev -> {};
    private volatile Consumer<UUID> criticalStaggerCallback = id -> {};

    public CombatEngineService(
            ProfileService profileService,
            CombatStatService statService,
            GearStaminaService gearService,
            CombatMovementService movementService,
            CombatStateService combatStateService,
            SkillRegistry skillRegistry,
            BladeSweepEngine sweepEngine,
            DirectDamageRouter damageRouter,
            CombatResolverService combatResolver
    ) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.statService = Objects.requireNonNull(statService, "statService must not be null");
        this.gearService = Objects.requireNonNull(gearService, "gearService must not be null");
        this.movementService = Objects.requireNonNull(movementService, "movementService must not be null");
        this.combatStateService = Objects.requireNonNull(combatStateService, "combatStateService must not be null");
        this.skillRegistry = Objects.requireNonNull(skillRegistry, "skillRegistry must not be null");
        this.sweepEngine = Objects.requireNonNull(sweepEngine, "sweepEngine must not be null");
        this.damageRouter = Objects.requireNonNull(damageRouter, "damageRouter must not be null");
        this.combatResolver = Objects.requireNonNull(combatResolver, "combatResolver must not be null");
    }

    public CombatStatService statService() { return statService; }
    public GearStaminaService gearService() { return gearService; }
    public CombatMovementService movementService() { return movementService; }
    public CombatStateService combatStateService() { return combatStateService; }
    public SkillRegistry skillRegistry() { return skillRegistry; }
    public BladeSweepEngine sweepEngine() { return sweepEngine; }
    public DirectDamageRouter damageRouter() { return damageRouter; }

    public void setStrictDrawGate(boolean strictDrawGate) {
        this.strictDrawGate = strictDrawGate;
    }

    public boolean isStrictDrawGate() {
        return strictDrawGate;
    }

    public void setClashHook(BladeClashHook clashHook) {
        this.clashHook = clashHook != null ? clashHook : BladeClashHook.PASSTHROUGH;
    }

    public void setHitResolutionHookOverride(HitResolutionHook hook) {
        this.hitResolutionHookOverride = hook;
    }

    public HitResolutionHook activeHitResolutionHook() {
        HitResolutionHook override = this.hitResolutionHookOverride;
        if (override != null) {
            return override;
        }
        return ctx -> {
            double rawDmg = ctx.baseDamage() * ctx.powerMultiplier() * ctx.clashOutcome().weakSideBodyDamageMultiplier();
            double kbMag = combatResolver.computeKnockbackMagnitude(rawDmg, ctx.armorGrade());
            DirectHitOutcome res = damageRouter.applyDedicatedHit(
                    ctx.attackerId(),
                    ctx.targetId(),
                    rawDmg,
                    ctx.location(),
                    ctx.armorGrade(),
                    ctx.targetHasDefensePool(),
                    kbMag,
                    new Vec3f(0f, 0f, 1f)
            );
            return new BodyHitOutcome(res.defenseResult(), res.hpDamageApplied(), res.lethal(), "DIRECT");
        };
    }

    public void setCriticalStaggerPredicate(Predicate<UUID> predicate) {
        this.criticalStaggerPredicate = predicate != null ? predicate : id -> false;
    }

    public void setVfxEventSink(Consumer<S2cCombatVfxEvent> sink) {
        this.vfxEventSink = sink != null ? sink : ev -> {};
    }

    public void setCriticalStaggerCallback(Consumer<UUID> callback) {
        this.criticalStaggerCallback = callback != null ? callback : id -> {};
    }

    public void emitVfxEvent(S2cCombatVfxEvent event) {
        if (event != null) {
            vfxEventSink.accept(event);
        }
    }

    public CombatResolverService combatResolver() { return combatResolver; }
    public StaggerService staggerService() { return staggerService; }
    public BladeClashResolver clashResolver() { return clashResolver; }
    public TargetDefenseRegistry targetDefenseRegistry() { return targetDefenseRegistry; }
    public TelegraphService telegraphService() { return telegraphService; }
    public AutoDodgeService autoDodgeService() { return autoDodgeService; }
    public GolemCombatService golemCombatService() { return golemCombatService; }
    public CombatCircleService combatCircleService() { return combatCircleService; }
    public PvpInsightService pvpInsightService() { return pvpInsightService; }
    public HumanoidPvpOpponentService humanoidPvpOpponentService() { return humanoidPvpOpponentService; }
    public RangedPvpValidationService rangedPvpValidationService() { return rangedPvpValidationService; }
    public CombatJudgmentLogService judgmentLogService() { return judgmentLogService; }

    public void setDeflectedRecoveryTicks(UUID entityId, int ticks) {
        if (entityId == null) {
            return;
        }
        if (ticks <= 0) {
            deflectedRecoveryTicks.remove(entityId);
        } else {
            deflectedRecoveryTicks.merge(entityId, ticks, Math::max);
        }
    }

    public void setActionPauseTicks(UUID entityId, int ticks) {
        if (entityId == null) {
            return;
        }
        if (ticks <= 0) {
            actionPauseTicks.remove(entityId);
        } else {
            actionPauseTicks.put(entityId, ticks);
        }
    }

    public void setEpisodeGenIdSupplier(LongSupplier supplier) {
        this.episodeGenIdSupplier = supplier;
    }

    public void setCanonicalTickProvider(LongSupplier provider) {
        this.canonicalTickProvider = provider;
    }

    public void setLastKnownEpisodeGenId(long episodeGenId) {
        if (episodeGenId >= 1L) {
            this.lastKnownEpisodeGenId = episodeGenId;
        }
    }

    public long currentEpisodeGenId() {
        LongSupplier sup = this.episodeGenIdSupplier;
        return sup != null ? sup.getAsLong() : lastKnownEpisodeGenId;
    }

    public long advanceCanonicalPaperTick(long localFallbackTick) {
        LongSupplier prov = this.canonicalTickProvider;
        return prov != null ? prov.getAsLong() : localFallbackTick;
    }

    public void enableM3cModules(
            TelegraphService telegraphService,
            AutoDodgeService autoDodgeService,
            GolemCombatService golemCombatService
    ) {
        this.telegraphService = telegraphService;
        this.autoDodgeService = autoDodgeService;
        this.golemCombatService = golemCombatService;
        if (autoDodgeService != null) {
            autoDodgeService.setCrossCounterOpener(this::openDodgeCrossCounterWindow);
            autoDodgeService.setVfxSink(this::emitVfxEvent);
            autoDodgeService.setEpisodeGenIdSupplier(this::currentEpisodeGenId);
            wireAutoDodgeLogSink(autoDodgeService);
        }
    }

    public void enableM3dModules(
            CombatCircleService circleService,
            PvpInsightService insightService,
            HumanoidPvpOpponentService opponentService,
            RangedPvpValidationService rangedService,
            CombatJudgmentLogService logService
    ) {
        this.combatCircleService = circleService;
        this.pvpInsightService = insightService;
        this.humanoidPvpOpponentService = opponentService;
        this.rangedPvpValidationService = rangedService;
        this.judgmentLogService = logService;

        if (opponentService != null) {
            damageRouter.setNonPlayerHpHandler(opponentService);
        }
        if (circleService != null) {
            if (opponentService != null) {
                circleService.setHumanoidOpponentPredicate(opponentService::hasOpponent);
                circleService.setEntityAlivePredicate(id -> !opponentService.hasOpponent(id) || opponentService.isOpponentAlive(id));
                circleService.setDodgePositionConsumer((id, x, y, z, t) -> opponentService.onAutoDodged(id, x, y, z));
            }
            circleService.setJudgmentLogService(logService);
        }
        if (insightService != null && opponentService != null) {
            insightService.setNpcHpLookup(opponentService::getHpAndMaxForInsight);
        }
        if (rangedService != null) {
            rangedService.setJudgmentLogService(logService);
        }
        if (clashResolver != null) {
            clashResolver.setJudgmentLogService(logService);
            if (circleService != null) {
                clashResolver.setCircleLookup(new BladeClashResolver.ClashCircleLookup() {
                    @Override public long circleIdFor(UUID entityId) { return circleService.activeOrPausedCircleIdFor(entityId); }
                    @Override public int circleStateFor(UUID entityId) { return circleService.circleStateFor(entityId); }
                    @Override public boolean isActiveDuel(UUID first, UUID second) {
                        var circle = circleService.getActiveCircleFor(first);
                        return circle != null && circle == circleService.getActiveCircleFor(second)
                                && circle.state() == CombatChannelConstants.CIRCLE_ACTIVE && circle.participantCount() == 2;
                    }
                });
            }
        }
        if (hitResolutionCoordinator != null) {
            hitResolutionCoordinator.setJudgmentLogService(logService);
            if (circleService != null) {
                hitResolutionCoordinator.setCircleLookup(new M3bHitResolutionCoordinator.HitCircleLookup() {
                    @Override public long circleIdFor(UUID entityId) { return circleService.activeOrPausedCircleIdFor(entityId); }
                    @Override public int circleStateFor(UUID entityId) { return circleService.circleStateFor(entityId); }
                });
            }
        }
        if (autoDodgeService != null) {
            wireAutoDodgeLogSink(autoDodgeService);
        }
    }

    private void wireAutoDodgeLogSink(AutoDodgeService ads) {
        ads.setDecisionSink(dec -> {
            CombatJudgmentLogService log = this.judgmentLogService;
            if (log == null || dec == null) {
                return;
            }
            CombatStatSnapshot stats = snapshotSafe(dec.entityId());
            long cid = combatCircleService != null ? combatCircleService.activeOrPausedCircleIdFor(dec.entityId()) : 0L;
            int cstate = combatCircleService != null ? combatCircleService.circleStateFor(dec.entityId()) : CombatChannelConstants.CIRCLE_NONE;
            log.record(
                    currentEpisodeGenId(),
                    dec.serverTick(),
                    "AUTO_DODGE",
                    dec.entityId(),
                    null,
                    stats,
                    null,
                    dec.telegraphId() < 0 ? "PVP_INSTANT_DODGE" : "PVE_TELEGRAPH_DODGE",
                    null,
                    false,
                    "",
                    false,
                    0.0, 0.0, 0.0, 0.0,
                    false,
                    dec.dodged() ? "DODGED" : dec.failureReason().name(),
                    cid,
                    cstate,
                    String.format("narrow=%s stamSpent=%.1f", dec.narrowDodge(), dec.staminaSpent())
            );
        });
    }

    public void setEntitySkeletonType(UUID entityId, SkeletonType skeletonType) {
        if (entityId != null && skeletonType != null) {
            entitySkeletonTypes.put(entityId, skeletonType);
        }
    }

    public SkeletonType getEntitySkeletonType(UUID entityId) {
        return entityId == null ? SkeletonType.PLAYER : entitySkeletonTypes.getOrDefault(entityId, SkeletonType.PLAYER);
    }

    public void registerNpcActiveAttack(UUID npcId, SkeletonType skeletonType, ActiveAttackState attack) {
        if (npcId != null && attack != null) {
            if (skeletonType != null) {
                entitySkeletonTypes.put(npcId, skeletonType);
            }
            activeAttacks.put(npcId, attack);
        }
    }

    public void cancelActiveAttack(UUID entityId) {
        if (entityId != null) {
            activeAttacks.remove(entityId);
        }
    }

    public void enableM3bModules(
            TargetDefenseRegistry targetDefenseRegistry,
            StaggerService staggerService,
            BladeClashResolver clashResolver,
            M3bHitResolutionCoordinator coordinator
    ) {
        this.targetDefenseRegistry = targetDefenseRegistry;
        this.staggerService = staggerService;
        this.clashResolver = clashResolver;
        this.hitResolutionCoordinator = coordinator;
        if (targetDefenseRegistry != null) {
            damageRouter.setTargetDefenseRegistry(targetDefenseRegistry);
        }
        combatResolver.setStatService(statService);
        if (staggerService != null) {
            setCriticalStaggerPredicate(staggerService::isCriticallyStaggered);
            staggerService.setCriticalStaggerTriggeredListener((entityId, tick) -> {
                if (entityId != null && deferredStaggerSweepEntities.contains(entityId)) {
                    pendingDeferredStaggerRemovals.add(entityId);
                } else if (entityId != null) {
                    activeAttacks.remove(entityId);
                }
                gearService.forceClearBufferOnStagger(entityId);
                movementService.cancelActiveBurstsOnStagger(entityId);
                GolemCombatService golemSvc = this.golemCombatService;
                if (golemSvc != null) {
                    golemSvc.onCriticalStagger(entityId);
                }
                criticalStaggerCallback.accept(entityId);
                float[] pos = lastWorldPositions.getOrDefault(entityId, new float[]{0f, 0f, 0f});
                CombatJudgmentLogService log = this.judgmentLogService;
                if (log != null) {
                    long cid = combatCircleService != null ? combatCircleService.activeOrPausedCircleIdFor(entityId) : 0L;
                    int cstate = combatCircleService != null ? combatCircleService.circleStateFor(entityId) : CombatChannelConstants.CIRCLE_NONE;
                    log.record(
                            currentEpisodeGenId(), tick, "STAGGER_CANCEL", entityId, null,
                            snapshotSafe(entityId), null, "CRITICAL_STAGGER", null, false,
                            "", false, 0.0, 0.0, 0.0, 0.0, true, "", cid, cstate,
                            "critical stagger cancelled active actions & buffers"
                    );
                }
                emitVfxEvent(new S2cCombatVfxEvent(
                        JointMotionSchema.SCHEMA_VERSION,
                        tick,
                        currentEpisodeGenId(),
                        CombatChannelConstants.VFX_CRITICAL_STAGGER,
                        pos[0], pos[1] + 1.0f, pos[2],
                        0f, 1f, 0f,
                        1.2f,
                        0,
                        entityId
                ));
            });
        }
        if (clashResolver != null) {
            clashResolver.setProfileService(this.profileService);
            clashResolver.setParticipantLookup(new BladeClashResolver.ParticipantLookup() {
                @Override
                public boolean isFastThrust(UUID entityId, long attackId) {
                    ActiveAttackState st = entityId != null ? activeAttacks.get(entityId) : null;
                    return st != null && st.attackId() == attackId && st.isFastThrust();
                }

                @Override
                public boolean isDeflectAction(UUID entityId, long attackId) {
                    ActiveAttackState st = entityId != null ? activeAttacks.get(entityId) : null;
                    return st != null && st.attackId() == attackId && st.kind() == AttackKind.DEFLECT_BACK;
                }

                @Override
                public boolean hasRecentBackInput(UUID entityId, long serverTick, boolean ctxBackInput) {
                    if (ctxBackInput) {
                        return true;
                    }
                    Long lastTick = entityId != null ? lastBackInputTick.get(entityId) : null;
                    return lastTick != null && serverTick >= lastTick
                            && (serverTick - lastTick) <= CombatBalanceConfig.DEFLECT_WINDOW_TICKS;
                }

                @Override
                public long currentEpisodeGenId() {
                    return CombatEngineService.this.currentEpisodeGenId();
                }

                @Override
                public int requiredParryTier(UUID entityId, long attackId) {
                    GolemCombatService gSvc = golemCombatService;
                    if (gSvc != null && entityId != null && entityId.equals(gSvc.activeGolemId())) {
                        GolemCombatService.ActiveGolemPatternAttack gAtk = gSvc.activeAttack();
                        if (gAtk != null && gAtk.serial() == attackId) {
                            return gAtk.pattern().parryTierRequired();
                        }
                    }
                    return 0;
                }

                @Override
                public boolean isParryableAttack(UUID entityId, long attackId) {
                    GolemCombatService gSvc = golemCombatService;
                    if (gSvc != null && entityId != null && entityId.equals(gSvc.activeGolemId())) {
                        GolemCombatService.ActiveGolemPatternAttack gAtk = gSvc.activeAttack();
                        if (gAtk != null && gAtk.serial() == attackId) {
                            return gAtk.pattern().parryable();
                        }
                    }
                    return true;
                }
            });
            clashResolver.setActionSink(new BladeClashResolver.ClashActionSink() {
                @Override
                public void applyActionPause(UUID entityId, int ticks) {
                    if (entityId != null && ticks > 0) {
                        actionPauseTicks.merge(entityId, ticks, Math::max);
                    }
                }

                @Override
                public void applyDeflectedRecovery(UUID entityId, int ticks) {
                    if (entityId != null && ticks > 0) {
                        deflectedRecoveryTicks.merge(entityId, ticks, Math::max);
                    }
                }

                @Override
                public void applyPushback(UUID entityId, Vec3f contactPoint, double magnitude) {
                    if (entityId != null && magnitude > 0.0) {
                        float[] pos = lastWorldPositions.get(entityId);
                        double dx = 0.0;
                        double dz = -1.0;
                        if (pos != null && contactPoint != null) {
                            dx = pos[0] - contactPoint.x();
                            dz = pos[2] - contactPoint.z();
                        }
                        movementService.applyPushbackImpulse(entityId, dx, dz, magnitude);
                    }
                }

                @Override
                public void emitVfx(S2cCombatVfxEvent event) {
                    emitVfxEvent(event);
                }
            });
            setClashHook(clashResolver);
        }
        if (coordinator != null) {
            coordinator.setActiveAttackLookup(activeAttacks::get);
            coordinator.setAttackerPositionLookup(lastWorldPositions::get);
            coordinator.setVfxSink(this::emitVfxEvent);
            coordinator.setEpisodeGenIdSupplier(this::currentEpisodeGenId);
            setHitResolutionHookOverride(coordinator);
        }
    }

    public boolean isCriticallyStaggered(UUID entityId) {
        return entityId != null && criticalStaggerPredicate.test(entityId);
    }

    public int getActionPauseTicks(UUID entityId) {
        return entityId == null ? 0 : actionPauseTicks.getOrDefault(entityId, 0);
    }

    public int getDeflectedRecoveryTicks(UUID entityId) {
        return entityId == null ? 0 : deflectedRecoveryTicks.getOrDefault(entityId, 0);
    }

    public void recordWorldPosition(UUID entityId, double x, double y, double z) {
        if (entityId != null && Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)) {
            lastWorldPositions.put(entityId, new float[]{(float) x, (float) y, (float) z});
        }
    }

    public double[] getWorldPosition(UUID entityId) {
        float[] pos = entityId == null ? null : lastWorldPositions.get(entityId);
        return pos != null ? new double[]{pos[0], pos[1], pos[2]} : null;
    }

    public void setBodyYaw(UUID entityId, float bodyYaw) {
        if (entityId != null && Float.isFinite(bodyYaw)) {
            lastBodyYaw.put(entityId, bodyYaw);
        }
    }

    private CombatStatSnapshot snapshotSafe(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        if (profileService.hasPersistedProfile(entityId) || statService.hasNpcStatSheet(entityId)) {
            return statService.snapshot(entityId);
        }
        return CombatStatSnapshot.baseline();
    }

    public void openDodgeCrossCounterWindow(UUID entityId, long serverTick) {
        if (clashResolver != null && entityId != null) {
            clashResolver.openDodgeCrossCounterWindow(entityId, serverTick);
        }
    }

    public void onCircleEnd(UUID entityId) {
        if (entityId == null) {
            return;
        }
        if (staggerService != null) {
            staggerService.onCircleEnd(entityId);
        }
        if (clashResolver != null) {
            clashResolver.remove(entityId);
        }
    }

    public ActiveAttackState getActiveAttack(UUID entityId) {
        return entityId == null ? null : activeAttacks.get(entityId);
    }

    public boolean isSwinging(UUID entityId) {
        return entityId != null && activeAttacks.containsKey(entityId);
    }

    public boolean isActionLocked(UUID entityId) {
        if (entityId == null) {
            return false;
        }
        return activeAttacks.containsKey(entityId)
                || movementService.isTransitionLocked(entityId)
                || combatStateService.isTransitioning(entityId)
                || actionPauseTicks.getOrDefault(entityId, 0) > 0
                || deflectedRecoveryTicks.getOrDefault(entityId, 0) > 0;
    }

    public boolean isDedicatedCombatActive(UUID entityId) {
        return isSwinging(entityId) || combatStateService.isDedicatedCombatActive(entityId);
    }

    public ActiveAttackState processInputFrame(
            UUID entityId,
            C2sInputFrame frame,
            long currentServerTick,
            long currentEpisodeGenId
    ) {
        if (entityId == null || frame == null) {
            return null;
        }
        if (frame.episodeGenId() != currentEpisodeGenId) {
            return null;
        }
        this.lastKnownEpisodeGenId = currentEpisodeGenId;
        CombatStatSnapshot stats = statService.snapshot(entityId);
        boolean staggered = criticalStaggerPredicate.test(entityId);
        boolean actionPaused = actionPauseTicks.getOrDefault(entityId, 0) > 0;
        boolean deflectedRecovering = deflectedRecoveryTicks.getOrDefault(entityId, 0) > 0;
        lastMoveMask.put(entityId, frame.moveMask());
        float yaw = lastBodyYaw.getOrDefault(entityId, 0.0f);

        int flags = frame.flags();
        int action = frame.attackAction();
        boolean hasBackInput = (frame.moveMask() & CombatChannelConstants.MOVE_MASK_BACK) != 0
                || (flags & CombatChannelConstants.IN_FLAG_BACK_INPUT) != 0
                || action == CombatChannelConstants.ACTION_DEFLECT_BACK;
        if (!staggered && hasBackInput) {
            lastBackInputTick.put(entityId, currentServerTick);
        }

        // Flush any buffered gear from a just-finished action before same-moment gear/dash/attack (B2)
        if (staggered) {
            gearService.forceClearBufferOnStagger(entityId);
            activeAttacks.remove(entityId);
            movementService.cancelActiveBurstsOnStagger(entityId);
        } else if (!isActionLocked(entityId)) {
            gearService.flushBufferIfUnlocked(entityId, stats, false, currentEpisodeGenId, currentServerTick);
        }

        // Draw / Sheathe stance commands (A5, blocked during Critical Stagger C4 and equal-clash pause C2)
        if (!staggered && !actionPaused) {
            if (action == CombatChannelConstants.ACTION_TOGGLE_COMBAT || (flags & CombatChannelConstants.IN_FLAG_DRAW_TOGGLE) != 0) {
                combatStateService.toggleDrawSheathe(entityId, stats.effectiveCombatAgi());
            } else if ((flags & CombatChannelConstants.IN_FLAG_SHEATHE) != 0) {
                combatStateService.requestSheathe(entityId, stats.effectiveCombatAgi());
            } else if ((flags & CombatChannelConstants.IN_FLAG_DRAW) != 0) {
                combatStateService.requestDraw(entityId, stats.effectiveCombatAgi());
            }
        }

        // Gear command (B1, B2) — applied immediately if unlocked BEFORE dash/attack, else buffered 4 ticks
        if (frame.speedGearCmd() != 0 || frame.powerGearCmd() != 0) {
            gearService.handleGearDeltaCommand(
                    entityId,
                    frame.speedGearCmd(),
                    frame.powerGearCmd(),
                    frame.reboundMeta(),
                    isActionLocked(entityId),
                    staggered,
                    frame.episodeGenId(),
                    currentEpisodeGenId,
                    stats,
                    currentServerTick
            );
        }

        if (staggered || actionPaused || deflectedRecovering) {
            return null;
        }

        // Movement actions: Roll, Dash, Jump (B3, gated by B6 stationary/dodge-lock windows)
        ActiveAttackState existing = activeAttacks.get(entityId);
        boolean canDodgeNow = (existing == null || existing.canDodge());
        if (canDodgeNow) {
            boolean dodgeStarted = false;
            if (action == CombatChannelConstants.ACTION_ROLL || (flags & CombatChannelConstants.IN_FLAG_ROLL) != 0) {
                if (movementService.tryStartRoll(entityId, frame.moveMask(), yaw, staggered).accepted()) {
                    dodgeStarted = true;
                }
            }
            if (frame.dashDir() != CombatChannelConstants.DASH_NONE) {
                if (movementService.tryStartDash(entityId, frame.dashDir(), yaw, frame.moveMask(), stats, gearService, staggered).accepted()) {
                    dodgeStarted = true;
                }
            }
            if ((frame.moveMask() & CombatChannelConstants.MOVE_MASK_JUMP) != 0
                    || (flags & CombatChannelConstants.IN_FLAG_JUMP) != 0) {
                if (movementService.tryStartJump(entityId, frame.moveMask(), frame.jumpHoldTicks(), yaw, stats, gearService, staggered).accepted()) {
                    dodgeStarted = true;
                }
            }
            if (dodgeStarted) {
                AutoDodgeService ads = this.autoDodgeService;
                if (ads != null) {
                    float[] pos = lastWorldPositions.getOrDefault(entityId, new float[]{0f, 0f, 0f});
                    ads.onManualDodgeStarted(entityId, pos[0], pos[1], pos[2], currentServerTick);
                }
                if (existing != null) {
                    activeAttacks.remove(entityId);
                    existing = null;
                }
            }
        }

        // Active attack update (skill gesture selection or mouse-delta curve)
        if (existing != null) {
            if (existing.kind() == AttackKind.SKILL && existing.awaitingGesture()) {
                SkillForm resolved = skillRegistry.resolveGestureForm(
                        entityId, existing.skillDef(), stats.effectiveControl(),
                        frame.skillGestureDir(), frame.mouseDeltaYaw()
                );
                if (resolved != null) {
                    existing.commitSkillForm(resolved, skillRegistry.clipForForm(existing.skillDef(), resolved));
                }
            } else if (frame.mouseDeltaYaw() != 0f || frame.mouseDeltaPitch() != 0f) {
                existing.applyCurveDelta(frame.mouseDeltaYaw(), frame.mouseDeltaPitch());
            }
            return null;
        }

        if (actionPauseTicks.getOrDefault(entityId, 0) > 0
                || deflectedRecoveryTicks.getOrDefault(entityId, 0) > 0) {
            return null;
        }

        // Initiate new attack action
        ActiveAttackState started = switch (action) {
            case CombatChannelConstants.ACTION_SLASH -> startBasicSlash(entityId, frame, currentServerTick, currentEpisodeGenId, stats);
            case CombatChannelConstants.ACTION_THRUST -> startFastThrust(entityId, frame, currentServerTick, currentEpisodeGenId, stats);
            case CombatChannelConstants.ACTION_SKILL -> startSkillAttack(entityId, frame, currentServerTick, currentEpisodeGenId, stats);
            case CombatChannelConstants.ACTION_DEFLECT_BACK -> startDeflectBack(entityId, frame, currentServerTick, currentEpisodeGenId, stats);
            case CombatChannelConstants.ACTION_TEST_PELVIS_ROT -> startTestPelvis(entityId, currentServerTick, currentEpisodeGenId);
            case CombatChannelConstants.ACTION_TEST_WRIST_ROT -> startTestWrist(entityId, currentServerTick, currentEpisodeGenId);
            default -> null;
        };
        if (started != null) {
            CombatJudgmentLogService log = this.judgmentLogService;
            if (log != null) {
                long cid = combatCircleService != null ? combatCircleService.activeOrPausedCircleIdFor(entityId) : 0L;
                int cstate = combatCircleService != null ? combatCircleService.circleStateFor(entityId) : CombatChannelConstants.CIRCLE_NONE;
                log.record(
                        currentEpisodeGenId, currentServerTick, "INPUT", entityId, null,
                        stats, null, started.kind().name() + "/PREP", null, false,
                        "", false, 0.0, 0.0, 0.0, 0.0, false, "", cid, cstate,
                        "clip=" + started.clipId() + " speedG=" + started.snapshotSpeedGear() + " powerG=" + started.snapshotPowerGear()
                );
            }
        }
        return started;
    }

    private ActiveAttackState startBasicSlash(
            UUID entityId,
            C2sInputFrame frame,
            long tick,
            long episodeGenId,
            CombatStatSnapshot stats
    ) {
        if (!combatStateService.canInitiateAttack(entityId, strictDrawGate)) {
            return null;
        }
        AttackPosture posture = movementService.classifyAttackPosture(entityId, frame.moveMask());
        String clipId = clipForSlashPosture(posture);
        GearStaminaState gear = gearService.getOrCreate(entityId, stats);

        float speedScale = gearService.actionSpeedMultiplier(entityId, stats);
        float powerMult = gearService.powerMultiplier(entityId, stats);
        int snapSpeedGear = gear.speedGear();
        int snapPowerGear = gear.powerGear();
        gearService.consumePowerSwingStamina(entityId, snapPowerGear, stats);
        int curveWindow = computeCurveWindowTicks(stats.effectiveControl());
        float maxCurveYaw = computeMaxCurveYaw(posture, stats.effectiveControl());
        float maxCurvePitch = computeMaxCurvePitch(posture, stats.effectiveControl());
        float wobbleAmp = computeWobbleAmpDeg(posture, stats);
        boolean backInput = (frame.moveMask() & CombatChannelConstants.MOVE_MASK_BACK) != 0
                || (frame.flags() & CombatChannelConstants.IN_FLAG_BACK_INPUT) != 0;

        long atkId = attackIdSeq.incrementAndGet();
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.SLASH, posture, clipId, clipId, tick,
                speedScale, powerMult, snapSpeedGear, snapPowerGear, BASE_SLASH_DAMAGE,
                curveWindow, maxCurveYaw, maxCurvePitch,
                frame.mouseDeltaYaw(), frame.mouseDeltaPitch(),
                wobbleAmp, false, false,
                backInput,
                false, null, false, 0, null, null, null
        );
        activeAttacks.put(entityId, atk);
        return atk;
    }

    private ActiveAttackState startFastThrust(
            UUID entityId,
            C2sInputFrame frame,
            long tick,
            long episodeGenId,
            CombatStatSnapshot stats
    ) {
        if (!combatStateService.canInitiateAttack(entityId, strictDrawGate)) {
            return null;
        }
        AttackPosture posture = movementService.classifyAttackPosture(entityId, frame.moveMask());
        GearStaminaState gear = gearService.getOrCreate(entityId, stats);

        float speedScale = gearService.actionSpeedMultiplier(entityId, stats);
        float powerMult = gearService.powerMultiplier(entityId, stats);
        int snapSpeedGear = gear.speedGear();
        int snapPowerGear = gear.powerGear();
        gearService.consumePowerSwingStamina(entityId, snapPowerGear, stats);
        float wobbleAmp = computeWobbleAmpDeg(posture, stats) * 0.5f;
        boolean backInput = (frame.moveMask() & CombatChannelConstants.MOVE_MASK_BACK) != 0
                || (frame.flags() & CombatChannelConstants.IN_FLAG_BACK_INPUT) != 0;

        long atkId = attackIdSeq.incrementAndGet();
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.THRUST, posture,
                JointPoseEvaluator.CLIP_FAST_THRUST, JointPoseEvaluator.CLIP_FAST_THRUST, tick,
                speedScale, powerMult, snapSpeedGear, snapPowerGear, BASE_THRUST_DAMAGE,
                2, 12.0f, 10.0f,
                frame.mouseDeltaYaw() * 0.25f, frame.mouseDeltaPitch() * 0.25f,
                wobbleAmp, true, true,
                backInput,
                false, null, false, 0, null, null, null
        );
        activeAttacks.put(entityId, atk);
        return atk;
    }

    private ActiveAttackState startSkillAttack(
            UUID entityId,
            C2sInputFrame frame,
            long tick,
            long episodeGenId,
            CombatStatSnapshot stats
    ) {
        if (!combatStateService.canInitiateAttack(entityId, strictDrawGate)) {
            return null;
        }
        SkillDefinition def = skillRegistry.getPrimarySkill();
        GearStaminaState gear = gearService.getOrCreate(entityId, stats);
        float speedScale = gearService.actionSpeedMultiplier(entityId, stats);
        float powerMult = gearService.powerMultiplier(entityId, stats);
        int snapSpeedGear = gear.speedGear();
        int snapPowerGear = gear.powerGear();
        gearService.consumePowerSwingStamina(entityId, snapPowerGear, stats);
        boolean curveUnlocked = skillRegistry.isCurveUnlocked(def, stats.effectiveControl());

        SkillForm initialForm = skillRegistry.resolveGestureForm(
                entityId, def, stats.effectiveControl(), frame.skillGestureDir(), frame.mouseDeltaYaw());
        boolean awaiting = curveUnlocked && initialForm == null;
        SkillForm chosen = awaiting ? SkillForm.STRAIGHT : (initialForm != null ? initialForm : SkillForm.STRAIGHT);
        String clipId = skillRegistry.clipForForm(def, chosen);
        int windowTicks = awaiting ? skillRegistry.getGestureWindowTicks(entityId) : 0;

        long atkId = attackIdSeq.incrementAndGet();
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.SKILL, AttackPosture.STANDING,
                clipId, def.straightClipId(), tick,
                speedScale, powerMult, snapSpeedGear, snapPowerGear, def.baseDamage(),
                4, 45.0f, 35.0f, 0f, 0f,
                0f, false, false, false, def.stationary(),
                def, awaiting, windowTicks, chosen, null, null
        );
        activeAttacks.put(entityId, atk);
        return atk;
    }

    private ActiveAttackState startDeflectBack(
            UUID entityId,
            C2sInputFrame frame,
            long tick,
            long episodeGenId,
            CombatStatSnapshot stats
    ) {
        if (!combatStateService.canInitiateAttack(entityId, strictDrawGate)) {
            return null;
        }
        GearStaminaState gear = gearService.getOrCreate(entityId, stats);
        float speedScale = gearService.actionSpeedMultiplier(entityId, stats);
        float powerMult = gearService.powerMultiplier(entityId, stats);
        int snapSpeedGear = gear.speedGear();
        int snapPowerGear = gear.powerGear();
        gearService.consumePowerSwingStamina(entityId, snapPowerGear, stats);
        long atkId = attackIdSeq.incrementAndGet();
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.DEFLECT_BACK, AttackPosture.STANDING,
                JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ, JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ, tick,
                speedScale,
                powerMult,
                snapSpeedGear, snapPowerGear, BASE_SLASH_DAMAGE * 0.75,
                2, 20f, 15f, 0f, 0f,
                0f, false, false, true, false,
                null, false, 0, null, null, null
        );
        // Deflect counter-stance starts 1 tick before ACTIVE release so natural tick-by-tick combat
        // at Speed Gear 0..3 sweeps through the active parry arc within <= DEFLECT_WINDOW_TICKS (3 ticks).
        atk.setClipTick(3.0f);
        activeAttacks.put(entityId, atk);
        return atk;
    }

    private ActiveAttackState startTestPelvis(UUID entityId, long tick, long episodeGenId) {
        long atkId = attackIdSeq.incrementAndGet();
        JointTransform pelvisRot = JointTransform.fromEulerDeg(0f, 0f, 0f, 0f, 45f, 0f);
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.TEST_PELVIS, AttackPosture.STANDING,
                JointPoseEvaluator.CLIP_PELVIS_TEST, JointPoseEvaluator.CLIP_PELVIS_TEST, tick,
                1.0f, 1.0f, 0, 0, BASE_SLASH_DAMAGE,
                0, 0f, 0f, 0f, 0f, 0f, false, false, false, false,
                null, false, 0, null,
                new float[]{pelvisRot.qx(), pelvisRot.qy(), pelvisRot.qz(), pelvisRot.qw()}, null
        );
        activeAttacks.put(entityId, atk);
        return atk;
    }

    private ActiveAttackState startTestWrist(UUID entityId, long tick, long episodeGenId) {
        long atkId = attackIdSeq.incrementAndGet();
        JointTransform wristRot = JointTransform.fromEulerDeg(0f, 0f, 0f, 0f, 60f, 0f);
        ActiveAttackState atk = new ActiveAttackState(
                atkId, episodeGenId, AttackKind.TEST_WRIST, AttackPosture.STANDING,
                JointPoseEvaluator.CLIP_WRIST_TEST, JointPoseEvaluator.CLIP_WRIST_TEST, tick,
                1.0f, 1.0f, 0, 0, BASE_SLASH_DAMAGE,
                0, 0f, 0f, 0f, 0f, 0f, false, false, false, false,
                null, false, 0, null,
                null, new float[]{wristRot.qx(), wristRot.qy(), wristRot.qz(), wristRot.qw()}
        );
        activeAttacks.put(entityId, atk);
        return atk;
    }

    public void tickEntityState(UUID entityId, long serverTick, long currentEpisodeGenId, float bodyYaw) {
        if (entityId == null) {
            return;
        }
        this.lastKnownEpisodeGenId = currentEpisodeGenId;
        lastBodyYaw.put(entityId, bodyYaw);
        CombatStatSnapshot stats = statService.snapshot(entityId);
        if (staggerService != null) {
            staggerService.tickEntity(entityId, stats, serverTick);
        }
        actionPauseTicks.computeIfPresent(entityId, (id, rem) -> rem > 1 ? rem - 1 : null);
        deflectedRecoveryTicks.computeIfPresent(entityId, (id, rem) -> rem > 1 ? rem - 1 : null);

        boolean staggered = criticalStaggerPredicate.test(entityId);
        ActiveAttackState atkBeforeTick = activeAttacks.get(entityId);
        int rawMoveMask = lastMoveMask.getOrDefault(entityId, 0);
        int moveMask = (atkBeforeTick != null && atkBeforeTick.isStationary() && !atkBeforeTick.canMove())
                ? 0
                : rawMoveMask;

        combatStateService.tickEntity(entityId, serverTick);
        movementService.tickMovement(entityId, moveMask, bodyYaw, gearService, stats, staggered);
        gearService.tick(
                entityId,
                stats,
                isActionLocked(entityId),
                staggered,
                isSwinging(entityId),
                movementService.isTransitionLocked(entityId),
                currentEpisodeGenId,
                serverTick
        );

        if (clashResolver != null) {
            CombatMovementState mv = movementService.get(entityId);
            boolean retreatingBack = (rawMoveMask & CombatChannelConstants.MOVE_MASK_BACK) != 0
                    || lastBackInputTick.getOrDefault(entityId, -100L) == serverTick
                    || (mv != null && mv.dashDir() == CombatChannelConstants.DASH_BACK && mv.dashBurstRemaining() > 0);
            clashResolver.recordPostDeflectMovementTick(
                    entityId, retreatingBack, activeAttacks.containsKey(entityId), serverTick);
        }

        ActiveAttackState atk = activeAttacks.get(entityId);
        if (atk != null) {
            if (staggered) {
                activeAttacks.remove(entityId);
                gearService.forceClearBufferOnStagger(entityId);
                return;
            }
            if (atk.kind() == AttackKind.SKILL && atk.awaitingGesture() && atk.tickGestureCountdown()) {
                SkillForm fallback = skillRegistry.getDefaultSkillForm(entityId);
                atk.commitSkillForm(fallback, skillRegistry.clipForForm(atk.skillDef(), fallback));
            }
            atk.updateWobbleForTick();
        }
    }

    public List<SweepTickEvent> stepActiveAttackSweep(
            UUID attackerId,
            long serverTick,
            double wx,
            double wy,
            double wz,
            float yaw,
            float pitch,
            List<ArticulatedTargetVolume> targets,
            int maxHitsPerTick,
            S2cDebugBladeState[] outDebugState
    ) {
        return stepActiveAttackSweep(
                attackerId,
                getEntitySkeletonType(attackerId),
                serverTick,
                wx, wy, wz,
                yaw, pitch,
                targets,
                maxHitsPerTick,
                outDebugState
        );
    }

    public List<SweepTickEvent> stepActiveAttackSweep(
            UUID attackerId,
            SkeletonType skeletonType,
            long serverTick,
            double wx,
            double wy,
            double wz,
            float yaw,
            float pitch,
            List<ArticulatedTargetVolume> targets,
            int maxHitsPerTick,
            S2cDebugBladeState[] outDebugState
    ) {
        if (attackerId == null) {
            return List.of();
        }
        SkeletonType effectiveSkel = skeletonType != null ? skeletonType : getEntitySkeletonType(attackerId);
        recordWorldPosition(attackerId, wx, wy, wz);
        if (criticalStaggerPredicate.test(attackerId) && !deferredStaggerSweepEntities.contains(attackerId)) {
            activeAttacks.remove(attackerId);
            return List.of();
        }
        ActiveAttackState atk = activeAttacks.get(attackerId);
        if (atk == null) {
            return List.of();
        }
        atk.updateWobbleForTick();
        MotionPhase phase = JointPoseEvaluator.phaseForClip(atk.clipId(), atk.clipTick());
        JointPoseSample sample = JointPoseEvaluator.evaluate(
                effectiveSkel,
                atk.clipId(),
                phase,
                atk.clipTick(),
                serverTick,
                wx, wy, wz,
                yaw, pitch,
                atk.curveYaw(), atk.curvePitch(),
                atk.pelvisOverride(), atk.wristOverride()
        );

        Vec3f currBase = sample.bladeBase();
        Vec3f currTip = sample.bladeTip();
        Vec3f prevBase = atk.prevBase() != null ? atk.prevBase() : currBase;
        Vec3f prevTip = atk.prevTip() != null ? atk.prevTip() : currTip;

        HitResolutionHook hitHook = hitResolutionHookOverride != null
                ? hitResolutionHookOverride
                : ctx -> {
            double rawDmg = ctx.baseDamage() * ctx.powerMultiplier() * ctx.clashOutcome().weakSideBodyDamageMultiplier();
            double kbMag = combatResolver.computeKnockbackMagnitude(rawDmg, ctx.armorGrade());
            Vec3f dir = new Vec3f(
                    ctx.contactPoint().x() - (float) wx,
                    0f,
                    ctx.contactPoint().z() - (float) wz
            );
            DirectHitOutcome res = damageRouter.applyDedicatedHit(
                    ctx.attackerId(),
                    ctx.targetId(),
                    rawDmg,
                    ctx.location(),
                    ctx.armorGrade(),
                    ctx.targetHasDefensePool(),
                    kbMag,
                    dir
            );
            return new BodyHitOutcome(res.defenseResult(), res.hpDamageApplied(), res.lethal(), "DIRECT");
        };

        List<SweepTickEvent> events = List.of();
        if (phase == MotionPhase.ACTIVE && !atk.awaitingGesture() && targets != null && !targets.isEmpty()) {
            List<ArticulatedTargetVolume> effectiveTargets = targets;
            CombatCircleService circleSvc = this.combatCircleService;
            if (circleSvc != null) {
                effectiveTargets = new ArrayList<>(targets.size());
                for (ArticulatedTargetVolume t : targets) {
                    if (t == null) {
                        continue;
                    }
                    if (circleSvc.isPvpMeleeBlocked(attackerId, t.targetId())) {
                        continue;
                    }
                    if (BladeSweepEngine.wouldSweepHitTarget(prevBase, prevTip, currBase, currTip, t)) {
                        if (circleSvc.tryEvaluatePreHitPvpAutoDodge(
                                attackerId, t.targetId(), atk.attackId(), prevBase, prevTip, currBase, currTip, serverTick)) {
                            continue;
                        }
                    }
                    effectiveTargets.add(t);
                }
            }
            if (!effectiveTargets.isEmpty()) {
                events = sweepEngine.sweepAndResolve(
                        serverTick,
                        attackerId,
                        attackerId,
                        atk.attackId(),
                        0,
                        prevBase, prevTip, currBase, currTip,
                        atk.baseDamage(),
                        atk.powerMultiplier(),
                        atk.snapshotPowerGear(),
                        atk.isFastThrust(),
                        atk.isBackInput(),
                        effectiveTargets,
                        maxHitsPerTick,
                        clashHook,
                        hitHook
                );
                if (circleSvc != null) {
                    for (SweepTickEvent ev : events) {
                        if (!ev.bladeClash() && ev.bodyOutcome() != null && ev.targetId() != null) {
                            circleSvc.onPvpHitLanded(attackerId, ev.targetId(), serverTick, currentEpisodeGenId());
                        }
                    }
                }
            }
        }

        boolean contactOccurred = false;
        boolean attackerStopped = false;
        Vec3f contactPt = new Vec3f(0f, 0f, 0f);
        UUID hitTarget = null;
        for (SweepTickEvent ev : events) {
            if (ev.bladeClash() && ev.clashOutcome() != null) {
                if (ev.clashOutcome().attackerStopped()) {
                    attackerStopped = true;
                }
                if (ev.clashOutcome().defenderStopped() && ev.targetId() != null) {
                    activeAttacks.remove(ev.targetId());
                }
            } else if (!ev.bladeClash() && !contactOccurred) {
                contactOccurred = true;
                contactPt = ev.contactPoint();
                hitTarget = ev.targetId();
                atk.recordConfirmation(serverTick, contactPt, hitTarget);
            }
        }

        if (outDebugState != null && outDebugState.length > 0) {
            outDebugState[0] = new S2cDebugBladeState(
                    JointMotionSchema.SCHEMA_VERSION,
                    serverTick,
                    atk.attackId(),
                    0,
                    hitTarget != null ? hitTarget : atk.lastTargetUuid(),
                    currBase.x(), currBase.y(), currBase.z(),
                    currTip.x(), currTip.y(), currTip.z(),
                    prevTip.x(), prevTip.y(), prevTip.z(),
                    contactOccurred,
                    contactPt.x(), contactPt.y(), contactPt.z(),
                    atk.confirmedAtTick(),
                    CombatChannelConstants.REJECT_NONE
            );
        }

        atk.setPrevBlade(currBase, currTip);
        if (attackerStopped) {
            activeAttacks.remove(attackerId);
        } else {
            if (!atk.awaitingGesture()) {
                atk.setClipTick(atk.clipTick() + atk.speedScale());
            }
            if (atk.isFinished()) {
                activeAttacks.remove(attackerId);
            }
        }
        return events;
    }

    public S2cCombatSnapshot buildCombatSnapshot(UUID playerId, long serverTick, int lastSeq, long episodeGenId) {
        CombatStatSnapshot stats = statService.snapshot(playerId);
        GearStaminaState gear = gearService.getOrCreate(playerId, stats);
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        CombatStateService.EntityCombatStance stance = combatStateService.getOrCreate(playerId);
        ActiveAttackState atk = activeAttacks.get(playerId);

        int flags = 0;
        if (atk != null) flags |= CombatChannelConstants.SNAP_FLAG_SWING_ACTIVE;
        if (stance.mode() == CombatMode.DRAWN) flags |= CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN;
        if (stance.mode() == CombatMode.DRAWING) flags |= CombatChannelConstants.SNAP_FLAG_DRAWING;
        if (stance.mode() == CombatMode.SHEATHING) flags |= CombatChannelConstants.SNAP_FLAG_SHEATHING;
        if (criticalStaggerPredicate.test(playerId)) flags |= CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER;
        if (combatStateService.isLockedOn(playerId, serverTick)) flags |= CombatChannelConstants.SNAP_FLAG_LOCKED_ON;
        if (atk != null && atk.awaitingGesture()) flags |= CombatChannelConstants.SNAP_FLAG_SKILL_WINDOW_OPEN;
        if (gear.zeroStaminaLocked()) flags |= CombatChannelConstants.SNAP_FLAG_ZERO_STAMINA_LOCK;

        float staggerVal = staggerService != null ? (float) staggerService.getStagger(playerId) : 0f;
        float staggerThreshVal = staggerService != null
                ? (float) staggerService.getStaggerThreshold(playerId)
                : (float) CombatBalanceConfig.STAGGER_THRESHOLD_BASE;

        return new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                serverTick,
                lastSeq,
                episodeGenId,
                flags,
                (float) gear.stamina(),
                (float) gear.maxStamina(),
                gear.speedGear(),
                gear.powerGear(),
                gear.bufSpeedGear(),
                gear.bufPowerGear(),
                gear.bufRemTicks(),
                (float) profile.getCurrentDefense(),
                (float) profile.maxDefense(),
                (float) profile.getCurrentHp(),
                (float) profile.humanMaxHp(),
                staggerVal,
                staggerThreshVal,
                (float) stats.effectiveCombatAgi(),
                (float) stats.effectiveControl()
        );
    }

    public static String clipForSlashPosture(AttackPosture posture) {
        return switch (posture) {
            case WALKING -> JointPoseEvaluator.CLIP_SLASH_WALK;
            case POST_ROLL -> JointPoseEvaluator.CLIP_SLASH_POST_ROLL;
            case SPRINTING -> JointPoseEvaluator.CLIP_SLASH_RUN;
            case POST_DASH -> JointPoseEvaluator.CLIP_SLASH_POST_DASH;
            case POST_JUMP -> JointPoseEvaluator.CLIP_SLASH_POST_JUMP;
            case STANDING -> JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ;
        };
    }

    public static int computeCurveWindowTicks(double effectiveControl) {
        int raw = 2 + (int) Math.floor((effectiveControl - 6.0) / 4.0);
        return Math.max(CombatBalanceConfig.MIN_CURVE_WINDOW_TICKS,
                Math.min(CombatBalanceConfig.MAX_CURVE_WINDOW_TICKS, raw));
    }

    public static float computeMaxCurveYaw(AttackPosture posture, double effectiveControl) {
        float base = Math.max(15f, Math.min(45f, 20f + (float) (effectiveControl - 10.0) * 1.5f));
        return posture == AttackPosture.POST_DASH ? base * 0.75f : base;
    }

    public static float computeMaxCurvePitch(AttackPosture posture, double effectiveControl) {
        float base = Math.max(12f, Math.min(35f, 15f + (float) (effectiveControl - 10.0) * 1.2f));
        return posture == AttackPosture.POST_DASH ? base * 0.75f : base;
    }

    public static float computeWobbleAmpDeg(AttackPosture posture, CombatStatSnapshot stats) {
        double maxSpeedPowerStat = Math.max(stats.str(), stats.effectiveCombatAgi());
        double minPrecisionStat = Math.min(stats.dex(), stats.effectiveControl());
        double excess = Math.max(0.0, maxSpeedPowerStat - minPrecisionStat - CombatBalanceConfig.WOBBLE_GRACE_MARGIN);
        float walkExtra = (posture == AttackPosture.WALKING)
                ? Math.max(0.5f, 3.0f - (float) Math.max(0.0, stats.dex() - 10.0) * 0.1f)
                : 0.0f;
        return (float) Math.min(CombatBalanceConfig.MAX_WOBBLE_DEG, excess * 0.90) + walkExtra;
    }

    public void onPlayerDisconnect(UUID playerId) {
        if (playerId != null) {
            activeAttacks.remove(playerId);
            lastBodyYaw.remove(playerId);
            lastMoveMask.remove(playerId);
            lastBackInputTick.remove(playerId);
            actionPauseTicks.remove(playerId);
            deflectedRecoveryTicks.remove(playerId);
            lastWorldPositions.remove(playerId);
            entitySkeletonTypes.remove(playerId);
            deferredStaggerSweepEntities.remove(playerId);
            pendingDeferredStaggerRemovals.remove(playerId);
            if (autoDodgeService != null) {
                autoDodgeService.removeEntity(playerId);
            }
            gearService.remove(playerId);
            movementService.remove(playerId);
            combatStateService.remove(playerId);
            statService.clearEpisodeOverrides(playerId);
            if (staggerService != null) {
                staggerService.remove(playerId);
            }
            if (clashResolver != null) {
                clashResolver.remove(playerId);
            }
            if (targetDefenseRegistry != null) {
                targetDefenseRegistry.remove(playerId);
            }
            if (pvpInsightService != null) {
                pvpInsightService.onPlayerDisconnect(playerId);
            }
            if (combatCircleService != null) {
                combatCircleService.unregisterCombatant(playerId);
            }
        }
    }

    public void onEpisodeReset() {
        activeAttacks.clear();
        lastBodyYaw.clear();
        lastMoveMask.clear();
        lastBackInputTick.clear();
        actionPauseTicks.clear();
        deflectedRecoveryTicks.clear();
        lastWorldPositions.clear();
        deferredStaggerSweepEntities.clear();
        pendingDeferredStaggerRemovals.clear();
        sweepEngine.clearEpisodeState();
        gearService.resetAllForEpisode();
        movementService.resetAllForEpisode();
        combatStateService.resetAllForEpisode();
        statService.clearAllRuntimeOverrides();
        if (staggerService != null) {
            staggerService.resetAllForEpisode();
        }
        if (clashResolver != null) {
            clashResolver.resetAllForEpisode();
        }
        if (targetDefenseRegistry != null) {
            targetDefenseRegistry.resetAllForEpisode();
        }
        if (golemCombatService != null) {
            golemCombatService.onEpisodeReset();
        } else {
            if (telegraphService != null) {
                telegraphService.onEpisodeReset();
            }
            if (autoDodgeService != null) {
                autoDodgeService.onEpisodeReset();
            }
        }
        if (rangedPvpValidationService != null) {
            rangedPvpValidationService.onEpisodeReset();
        }
        if (pvpInsightService != null) {
            pvpInsightService.onEpisodeReset();
        }
        if (combatCircleService != null) {
            combatCircleService.onEpisodeReset();
        }
        if (humanoidPvpOpponentService != null) {
            humanoidPvpOpponentService.onEpisodeReset();
        }
    }

    /**
     * Resolves two simultaneous active swings in the same tick, executing mutual body hits
     * when blades bypass each other and cancelling both swings afterward if mutual hits occurred (C3).
     */
    public List<SweepTickEvent> stepSimultaneousMutualSweeps(
            UUID fighterA, double ax, double ay, double az, float ayaw, float apitch,
            List<ArticulatedTargetVolume> targetsForA,
            UUID fighterB, double bx, double by, double bz, float byaw, float bpitch,
            List<ArticulatedTargetVolume> targetsForB,
            long serverTick
    ) {
        recordWorldPosition(fighterA, ax, ay, az);
        recordWorldPosition(fighterB, bx, by, bz);

        boolean aPreStaggered = fighterA != null && criticalStaggerPredicate.test(fighterA);
        boolean bPreStaggered = fighterB != null && criticalStaggerPredicate.test(fighterB);
        if (!aPreStaggered && fighterA != null) {
            deferredStaggerSweepEntities.add(fighterA);
        }
        if (!bPreStaggered && fighterB != null) {
            deferredStaggerSweepEntities.add(fighterB);
        }

        List<SweepTickEvent> eventsA;
        List<SweepTickEvent> eventsB;
        try {
            eventsA = stepActiveAttackSweep(
                    fighterA, serverTick, ax, ay, az, ayaw, apitch, targetsForA, Integer.MAX_VALUE, null);
            eventsB = stepActiveAttackSweep(
                    fighterB, serverTick, bx, by, bz, byaw, bpitch, targetsForB, Integer.MAX_VALUE, null);
        } finally {
            if (fighterA != null) {
                deferredStaggerSweepEntities.remove(fighterA);
                if (pendingDeferredStaggerRemovals.remove(fighterA)
                        || (!aPreStaggered && criticalStaggerPredicate.test(fighterA))) {
                    activeAttacks.remove(fighterA);
                }
            }
            if (fighterB != null) {
                deferredStaggerSweepEntities.remove(fighterB);
                if (pendingDeferredStaggerRemovals.remove(fighterB)
                        || (!bPreStaggered && criticalStaggerPredicate.test(fighterB))) {
                    activeAttacks.remove(fighterB);
                }
            }
        }

        boolean aHitB = false;
        boolean bHitA = false;
        if (fighterB != null) {
            for (SweepTickEvent ev : eventsA) {
                if (!ev.bladeClash() && fighterB.equals(ev.targetId())) {
                    aHitB = true;
                }
            }
        }
        if (fighterA != null) {
            for (SweepTickEvent ev : eventsB) {
                if (!ev.bladeClash() && fighterA.equals(ev.targetId())) {
                    bHitA = true;
                }
            }
        }
        if (aHitB && bHitA) {
            activeAttacks.remove(fighterA);
            activeAttacks.remove(fighterB);
        }
        List<SweepTickEvent> combined = new ArrayList<>(eventsA.size() + eventsB.size());
        combined.addAll(eventsA);
        combined.addAll(eventsB);
        return combined;
    }
}
