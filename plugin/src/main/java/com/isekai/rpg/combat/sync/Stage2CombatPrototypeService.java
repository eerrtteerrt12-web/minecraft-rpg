package com.isekai.rpg.combat.sync;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cDebugBladeState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPoseStream;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.rpg.combat.CombatResolverService;
import com.isekai.rpg.combat.CombatStateService;
import com.isekai.rpg.combat.CombatStateService.CombatMode;
import com.isekai.rpg.combat.CombatStateService.LockonCandidate;
import com.isekai.rpg.combat.DirectDamageRouter;
import com.isekai.rpg.combat.M3bHitResolutionCoordinator;
import com.isekai.rpg.combat.clash.BladeClashResolver;
import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.defense.VitalZoneResolver;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.log.CombatJudgmentLogService;
import com.isekai.rpg.combat.movement.CombatMovementService;
import com.isekai.rpg.combat.movement.CombatMovementState;
import com.isekai.rpg.combat.pve.AutoDodgeService;
import com.isekai.rpg.combat.pve.GolemCombatService;
import com.isekai.rpg.combat.pve.PaperTerrainSafetyProbe;
import com.isekai.rpg.combat.pve.TelegraphService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.PvpInsightService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.combat.skill.SkillRegistry;
import com.isekai.rpg.combat.stagger.StaggerService;
import com.isekai.rpg.combat.stat.CombatStatService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume;
import com.isekai.rpg.combat.sweep.BladeSweepEngine;
import com.isekai.rpg.combat.sweep.BladeSweepEngine.SweepTickEvent;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.entity.EntityIntelligenceRegistry;
import com.isekai.rpg.entity.HamletIronGolemSpawner;
import com.isekai.rpg.entity.StarterZoneEntityTagger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.BiFunction;

/**
 * Authoritative Stage 2 + M3a combat sync service:
 * - Generalized pendingEarlyInputs queue for all timestamped actions
 * - Delegates state/gear/movement/skills/sweep/damage to CombatEngineService
 * - Multi-target cleave on live Paper & stepSwingCleaveHeadless (while keeping stepSwingHeadless 1-hit/tick for M1 test compat)
 * - Broadcasts S2C_POSE_STREAM, S2C_COMBAT_SNAPSHOT, S2C_DEBUG_BLADE_STATE + JSONL logs
 */
public final class Stage2CombatPrototypeService {

    public static final float DEFAULT_TARGET_HALF_WIDTH = 0.30f;
    public static final float DEFAULT_TARGET_HEIGHT = 1.80f;
    public static final double BASE_SLASH_DAMAGE = CombatEngineService.BASE_SLASH_DAMAGE;
    private static final int SWEEP_SUBSTEPS = 16;
    private static final int MAX_EARLY_QUEUE_PER_PLAYER = 16;

    public record AttackHitKey(UUID sessionId, long attackId, int hitSeq, UUID targetUuid) {
    }

    public record TargetVolume(
            UUID uuid,
            double x,
            double y,
            double z,
            float halfWidth,
            float height
    ) {
        public static TargetVolume standardHumanoid(UUID uuid, double x, double y, double z) {
            return new TargetVolume(uuid, x, y, z, DEFAULT_TARGET_HALF_WIDTH, DEFAULT_TARGET_HEIGHT);
        }
    }

    public record SweepHitResult(
            boolean hit,
            Vec3f contactPoint,
            double relativeY
    ) {
    }

    public static final class ActiveSwing {
        private final ActiveAttackState backing;

        public ActiveSwing(ActiveAttackState backing) {
            this.backing = backing;
        }

        public long attackId() { return backing.attackId(); }
        public String clipId() { return backing.clipId(); }
        public float clipTick() { return backing.clipTick(); }
        public long confirmedAtTick() { return backing.confirmedAtTick(); }
        public ActiveAttackState backing() { return backing; }
    }

    private final IsekaiRpgRuntime runtime;
    private final CombatMessengerService messenger;
    private final CombatEngineService engine;
    private final Map<UUID, Deque<C2sInputFrame>> pendingEarlyInputs = new ConcurrentHashMap<>();
    private final Deque<S2cCombatVfxEvent> pendingVfxEvents = new ConcurrentLinkedDeque<>();

    private volatile Plugin plugin;
    private volatile boolean debugLoggingEnabled;
    private volatile Path debugLogPath;
    private volatile BiFunction<UUID, Double, List<LockonCandidate>> headlessLockonCandidatesProvider;
    private volatile int lastAdvancedBukkitTick = Integer.MIN_VALUE;

    public Stage2CombatPrototypeService(IsekaiRpgRuntime runtime, CombatMessengerService messenger) {
        this(runtime, messenger, resolveOrCreateEngine(runtime));
    }

    public Stage2CombatPrototypeService(
            IsekaiRpgRuntime runtime,
            CombatMessengerService messenger,
            CombatEngineService engine
    ) {
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
        this.messenger = Objects.requireNonNull(messenger, "messenger must not be null");
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        if (this.engine.telegraphService() == null) {
            TelegraphService teleSvc = new TelegraphService();
            AutoDodgeService autoDodge = new AutoDodgeService(this.engine.gearService(), teleSvc);
            GolemCombatService golemSvc = new GolemCombatService(this.engine, teleSvc, autoDodge);
            this.engine.enableM3cModules(teleSvc, autoDodge, golemSvc);
        }
        if (this.engine.combatCircleService() == null) {
            ensureM3dModules(this.engine, runtime);
        }
        this.engine.setEpisodeGenIdSupplier(this.messenger::getCurrentEpisodeGenId);
        this.engine.setCanonicalTickProvider(this::resolveTickForPaperAndEncounter);
        this.engine.setLastKnownEpisodeGenId(this.messenger.getCurrentEpisodeGenId());
        this.engine.setCriticalStaggerCallback(pid -> {
            if (pid != null) {
                pendingEarlyInputs.remove(pid);
                if (this.engine.golemCombatService() != null) {
                    this.engine.golemCombatService().onCriticalStagger(pid);
                }
            }
        });
        this.engine.setVfxEventSink(ev -> {
            if (ev != null && pendingVfxEvents.size() < 256) {
                pendingVfxEvents.addLast(ev);
            }
        });
    }

    private static CombatEngineService resolveOrCreateEngine(IsekaiRpgRuntime runtime) {
        Object existing = runtime.combatEngineService();
        if (existing instanceof CombatEngineService ces) {
            return ces;
        }
        Object svc = runtime.combatService();
        CombatResolverService resolver = (svc instanceof CombatResolverService crs)
                ? crs
                : new CombatResolverService(runtime.defenseService(), runtime.defaultDefenseService(), runtime.profileService());
        CombatStatService statSvc = new CombatStatService(runtime.profileService());
        GearStaminaService gearSvc = new GearStaminaService();
        BladeSweepEngine sweepSvc = new BladeSweepEngine();
        DirectDamageRouter router = new DirectDamageRouter(
                runtime.defenseService(), runtime.defaultDefenseService(), runtime.profileService(), resolver);
        CombatEngineService created = new CombatEngineService(
                runtime.profileService(),
                statSvc,
                gearSvc,
                new CombatMovementService(),
                new CombatStateService(),
                new SkillRegistry(),
                sweepSvc,
                router,
                resolver
        );
        TargetDefenseRegistry targetReg = new TargetDefenseRegistry();
        StaggerService staggerSvc = new StaggerService();
        BladeClashResolver clashResolver = new BladeClashResolver(
                runtime.profileService(), statSvc, gearSvc, sweepSvc, staggerSvc, targetReg);
        M3bHitResolutionCoordinator coordinator = new M3bHitResolutionCoordinator(
                runtime.profileService(),
                runtime.defenseService(),
                statSvc,
                gearSvc,
                resolver,
                router,
                targetReg,
                clashResolver,
                staggerSvc
        );
        created.enableM3bModules(targetReg, staggerSvc, clashResolver, coordinator);
        TelegraphService teleSvc = new TelegraphService();
        AutoDodgeService autoDodge = new AutoDodgeService(gearSvc, teleSvc);
        GolemCombatService golemSvc = new GolemCombatService(created, teleSvc, autoDodge);
        created.enableM3cModules(teleSvc, autoDodge, golemSvc);
        return created;
    }

    private static void ensureM3dModules(CombatEngineService engine, IsekaiRpgRuntime runtime) {
        Object svc = runtime.combatService();
        CombatResolverService resolver = (svc instanceof CombatResolverService crs)
                ? crs
                : new CombatResolverService(runtime.defenseService(), runtime.defaultDefenseService(), runtime.profileService());
        CombatJudgmentLogService logSvc = new CombatJudgmentLogService();
        CombatCircleService circleSvc = new CombatCircleService(engine, runtime.profileService());
        PvpInsightService insightSvc = new PvpInsightService(engine, runtime.profileService(), circleSvc);
        HumanoidPvpOpponentService oppSvc = new HumanoidPvpOpponentService(engine, circleSvc);
        RangedPvpValidationService rangedSvc = new RangedPvpValidationService(
                engine, runtime.profileService(), circleSvc, engine.damageRouter(), resolver
        );
        engine.enableM3dModules(circleSvc, insightSvc, oppSvc, rangedSvc, logSvc);
    }

    public CombatEngineService engine() {
        return engine;
    }

    public TelegraphService telegraphService() {
        return engine.telegraphService();
    }

    public AutoDodgeService autoDodgeService() {
        return engine.autoDodgeService();
    }

    public GolemCombatService golemCombatService() {
        return engine.golemCombatService();
    }

    public CombatCircleService combatCircleService() {
        return engine.combatCircleService();
    }

    public PvpInsightService pvpInsightService() {
        return engine.pvpInsightService();
    }

    public HumanoidPvpOpponentService humanoidPvpOpponentService() {
        return engine.humanoidPvpOpponentService();
    }

    public RangedPvpValidationService rangedPvpValidationService() {
        return engine.rangedPvpValidationService();
    }

    public CombatJudgmentLogService judgmentLogService() {
        return engine.judgmentLogService();
    }

    public void attachPlugin(Plugin plugin, boolean debugEnabled) {
        this.plugin = plugin;
        this.debugLoggingEnabled = debugEnabled;
        engine.damageRouter().attachPlugin(plugin);
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        if (oppSvc != null) {
            oppSvc.attachPlugin(plugin);
        }
        CombatCircleService circleSvc = engine.combatCircleService();
        if (circleSvc != null) {
            circleSvc.setDodgePositionConsumer((id, nx, ny, nz, t) -> {
                if (oppSvc != null && oppSvc.hasOpponent(id)) {
                    oppSvc.onAutoDodged(id, nx, ny, nz);
                    return;
                }
                if (Bukkit.getServer() != null) {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null && p.isOnline()) {
                        Location cur = p.getLocation();
                        double dx = nx - cur.getX();
                        double dz = nz - cur.getZ();
                        if (Math.hypot(dx, dz) > 1e-4) {
                            p.setVelocity(new org.bukkit.util.Vector(dx, Math.max(p.getVelocity().getY(), 0.08), dz));
                        }
                    }
                }
            });
        }
        if (plugin != null && debugEnabled) {
            Path logDir = plugin.getDataFolder().toPath().resolve("logs");
            try {
                Files.createDirectories(logDir);
                this.debugLogPath = logDir.resolve("stage2-sync.jsonl");
            } catch (IOException ignored) {
                this.debugLogPath = null;
            }
        }
    }

    public void setDebugLoggingPath(Path path) {
        this.debugLogPath = path;
        this.debugLoggingEnabled = path != null;
    }

    public void setHeadlessLockonCandidatesProvider(BiFunction<UUID, Double, List<LockonCandidate>> provider) {
        this.headlessLockonCandidatesProvider = provider;
    }

    public ActiveSwing getActiveSwing(UUID playerId) {
        ActiveAttackState atk = engine.getActiveAttack(playerId);
        return atk != null ? new ActiveSwing(atk) : null;
    }

    public boolean hasConfirmedHit(UUID sessionId, long attackId, int hitSeq, UUID targetUuid) {
        return engine.sweepEngine().hasConfirmedHit(sessionId, attackId, hitSeq, targetUuid);
    }

    public void onHandshakeReceived(UUID playerId, C2sHandshake hs) {
        CombatMessengerService.SessionSyncState st = messenger.getSession(playerId);
        boolean ok = st != null && st.isAccepted();
        appendJsonl(String.format(
                Locale.ROOT,
                "{\"event\":\"handshake\",\"tick\":%d,\"player\":\"%s\",\"accepted\":%s,\"clientVersion\":\"%s\",\"schema\":%d,\"layoutHash\":\"%s\",\"rejectReason\":\"%s\"}",
                messenger.getCurrentServerTick(),
                playerId,
                ok,
                escapeJson(hs.clientModVersion()),
                hs.schemaVersion(),
                Long.toHexString(hs.jointLayoutHash()),
                escapeJson(st != null ? st.getRejectReason() : "")
        ));
    }

    public S2cLockonResult handleLockonQuery(UUID playerId, C2sLockonQuery query) {
        long tick = messenger.getCurrentServerTick();
        long episode = messenger.getCurrentEpisodeGenId();
        boolean eligible = messenger.isCombatEligible(playerId);
        double reqX = 0.0, reqEyeY = 1.62, reqZ = 0.0;
        List<LockonCandidate> candidates = List.of();
        if (Bukkit.getServer() != null) {
            Player p = Bukkit.getPlayer(playerId);
            if (p != null && p.isOnline()) {
                Location eye = p.getEyeLocation();
                reqX = eye.getX();
                reqEyeY = eye.getY();
                reqZ = eye.getZ();
                candidates = CombatStateService.collectPaperLockonCandidates(p, query != null ? query.maxRange() : 12.0);
            }
        } else if (headlessLockonCandidatesProvider != null) {
            candidates = headlessLockonCandidatesProvider.apply(playerId, query != null ? (double) query.maxRange() : 12.0);
        }
        boolean staggered = engine.isCriticallyStaggered(playerId);
        return engine.combatStateService().validateLockon(
                playerId, query, tick, episode, eligible, staggered, reqX, reqEyeY, reqZ, candidates
        );
    }

    public S2cDebugBladeState handleInputFrame(UUID playerId, InputValidationResult validation) {
        C2sInputFrame frame = validation.frame();
        long tick = messenger.getCurrentServerTick();
        if (!validation.accepted()) {
            S2cDebugBladeState rejected = new S2cDebugBladeState(
                    JointMotionSchema.SCHEMA_VERSION,
                    tick,
                    0L,
                    0,
                    null,
                    0f, 0f, 0f,
                    0f, 0f, 0f,
                    0f, 0f, 0f,
                    false,
                    0f, 0f, 0f,
                    -1L,
                    validation.rejectReason()
            );
            appendJsonl(String.format(
                    Locale.ROOT,
                    "{\"event\":\"input_rejected\",\"tick\":%d,\"player\":\"%s\",\"seq\":%d,\"action\":%d,\"rejectReason\":%d}",
                    tick, playerId, frame.seq(), frame.attackAction(), validation.rejectReason()
            ));
            sendToPlayer(playerId, rejected);
            return rejected;
        }

        if (engine.isCriticallyStaggered(playerId)) {
            pendingEarlyInputs.remove(playerId);
            dispatchValidatedFrame(playerId, frame, tick);
            return null;
        }

        // Generalized early-input queue for ALL timestamped actions (M1-C)
        if (frame.estServerTick() > tick) {
            Deque<C2sInputFrame> q = pendingEarlyInputs.computeIfAbsent(playerId, k -> new ConcurrentLinkedDeque<>());
            if (q.size() < MAX_EARLY_QUEUE_PER_PLAYER) {
                q.addLast(frame);
            }
            return null;
        }

        dispatchValidatedFrame(playerId, frame, tick);
        return null;
    }

    private void dispatchValidatedFrame(UUID playerId, C2sInputFrame frame, long tick) {
        long episode = messenger.getCurrentEpisodeGenId();
        ActiveAttackState started = engine.processInputFrame(playerId, frame, tick, episode);
        if (started != null) {
            appendJsonl(String.format(
                    Locale.ROOT,
                    "{\"event\":\"swing_start\",\"tick\":%d,\"player\":\"%s\",\"attackId\":%d,\"seq\":%d,\"clip\":\"%s\"}",
                    tick, playerId, started.attackId(), frame.seq(), started.clipId()
            ));
        }
    }

    public int drainPendingEarlyInputs(long tick) {
        if (pendingEarlyInputs.isEmpty()) {
            return 0;
        }
        int activated = 0;
        long currentEpisode = messenger.getCurrentEpisodeGenId();
        for (Map.Entry<UUID, Deque<C2sInputFrame>> entry : pendingEarlyInputs.entrySet()) {
            UUID playerId = entry.getKey();
            Deque<C2sInputFrame> q = entry.getValue();
            if (q == null || q.isEmpty()) {
                continue;
            }
            if (engine.isCriticallyStaggered(playerId)) {
                q.clear();
                continue;
            }
            List<C2sInputFrame> deferred = new ArrayList<>();
            C2sInputFrame frame;
            while ((frame = q.pollFirst()) != null) {
                if (frame.episodeGenId() != currentEpisode) {
                    continue;
                }
                if (frame.estServerTick() <= tick) {
                    if (Bukkit.getServer() != null) {
                        Player p = Bukkit.getPlayer(playerId);
                        if (p == null || !p.isOnline()) {
                            continue;
                        }
                    }
                    dispatchValidatedFrame(playerId, frame, tick);
                    activated++;
                } else {
                    deferred.add(frame);
                }
            }
            for (C2sInputFrame rem : deferred) {
                if (q.size() < MAX_EARLY_QUEUE_PER_PLAYER) {
                    q.addLast(rem);
                }
            }
        }
        return activated;
    }

    public void onPlayerDisconnect(UUID playerId) {
        if (playerId != null) {
            pendingEarlyInputs.remove(playerId);
            engine.onPlayerDisconnect(playerId);
        }
    }

    public void onEpisodeReset(long newEpisodeGenId) {
        pendingEarlyInputs.clear();
        pendingVfxEvents.clear();
        engine.setLastKnownEpisodeGenId(newEpisodeGenId);
        engine.onEpisodeReset();
    }

    public long resolveTickForPaperAndEncounter() {
        if (Bukkit.getServer() == null) {
            return messenger.advanceServerTick();
        }
        int bukkitTick = Bukkit.getCurrentTick();
        if (lastAdvancedBukkitTick != bukkitTick) {
            lastAdvancedBukkitTick = bukkitTick;
            return messenger.advanceServerTick();
        }
        return messenger.getCurrentServerTick();
    }

    public void clearPendingEarlyInputs() {
        pendingEarlyInputs.clear();
    }

    /**
     * Pure-Java single-tick evaluation and swept collision step preserving 1-hit/tick legacy behavior
     * for M1JointAndSyncTest compatibility.
     */
    public S2cDebugBladeState stepSwingHeadless(
            UUID attackerId,
            double wx,
            double wy,
            double wz,
            float yaw,
            float pitch,
            List<TargetVolume> targets,
            ArmorGrade targetArmorGrade
    ) {
        long tick = messenger.getCurrentServerTick();
        ActiveAttackState atk = engine.getActiveAttack(attackerId);
        if (atk == null) {
            return null;
        }

        ArmorGrade grade = targetArmorGrade != null ? targetArmorGrade : ArmorGrade.NONE_SHIRT;
        List<ArticulatedTargetVolume> artTargets = new ArrayList<>(targets != null ? targets.size() : 0);
        if (targets != null) {
            for (TargetVolume tv : targets) {
                if (tv != null) {
                    artTargets.add(ArticulatedTargetVolume.fromLegacyAabb(
                            tv.uuid(), SkeletonType.HUMANOID_OPPONENT, grade, true,
                            tv.x(), tv.y(), tv.z(), tv.halfWidth(), tv.height()
                    ));
                }
            }
        }

        float clipTickBefore = atk.clipTick();
        String clipId = atk.clipId();
        MotionPhase phaseBefore = JointPoseEvaluator.phaseForClip(clipId, clipTickBefore);
        S2cDebugBladeState[] outDbg = new S2cDebugBladeState[1];
        List<SweepTickEvent> events = engine.stepActiveAttackSweep(
                attackerId, tick, wx, wy, wz, yaw, pitch, artTargets, 1, outDbg
        );
        S2cDebugBladeState dbg = outDbg[0];
        logSweepAndTick(tick, attackerId, atk, clipId, clipTickBefore, phaseBefore, events, dbg);
        return dbg;
    }

    /**
     * Full multi-target cleave headless step (A2, M1-C) with Integer.MAX_VALUE hits per tick.
     */
    public List<SweepTickEvent> stepSwingCleaveHeadless(
            UUID attackerId,
            double wx,
            double wy,
            double wz,
            float yaw,
            float pitch,
            List<ArticulatedTargetVolume> targets
    ) {
        long tick = messenger.getCurrentServerTick();
        ActiveAttackState atk = engine.getActiveAttack(attackerId);
        if (atk == null) {
            return List.of();
        }
        float clipTickBefore = atk.clipTick();
        String clipId = atk.clipId();
        MotionPhase phaseBefore = JointPoseEvaluator.phaseForClip(clipId, clipTickBefore);
        S2cDebugBladeState[] outDbg = new S2cDebugBladeState[1];
        List<SweepTickEvent> events = engine.stepActiveAttackSweep(
                attackerId, tick, wx, wy, wz, yaw, pitch, targets, Integer.MAX_VALUE, outDbg
        );
        logSweepAndTick(tick, attackerId, atk, clipId, clipTickBefore, phaseBefore, events, outDbg[0]);
        return events;
    }

    private void logSweepAndTick(
            long tick,
            UUID attackerId,
            ActiveAttackState atk,
            String clipId,
            float clipTickBefore,
            MotionPhase phaseBefore,
            List<SweepTickEvent> events,
            S2cDebugBladeState dbg
    ) {
        for (SweepTickEvent ev : events) {
            if (!ev.bladeClash() && ev.bodyOutcome() != null && ev.bodyOutcome().defenseResult() != null) {
                DefenseHitResult defRes = ev.bodyOutcome().defenseResult();
                appendJsonl(String.format(
                        Locale.ROOT,
                        "{\"event\":\"hit_confirmed\",\"tick\":%d,\"attacker\":\"%s\",\"target\":\"%s\",\"attackId\":%d,\"hitSeq\":0,\"contact\":[%.4f,%.4f,%.4f],\"absorbed\":%.2f,\"overflow\":%.2f,\"remDef\":%.2f}",
                        tick, attackerId, ev.targetId(), atk.attackId(),
                        ev.contactPoint().x(), ev.contactPoint().y(), ev.contactPoint().z(),
                        defRes.absorbedByDefense(), defRes.overflowHpDamage(), defRes.remainingDefense()
                ));
            }
        }
        if (dbg != null) {
            appendJsonl(String.format(
                    Locale.ROOT,
                    "{\"event\":\"blade_tick\",\"tick\":%d,\"attacker\":\"%s\",\"attackId\":%d,\"clip\":\"%s\",\"clipTick\":%.1f,\"phase\":\"%s\",\"base\":[%.4f,%.4f,%.4f],\"tip\":[%.4f,%.4f,%.4f],\"contact\":%s}",
                    tick, attackerId, atk.attackId(), clipId, clipTickBefore, phaseBefore.name(),
                    dbg.baseX(), dbg.baseY(), dbg.baseZ(),
                    dbg.tipX(), dbg.tipY(), dbg.tipZ(),
                    dbg.contactOccurred()
            ));
        }
    }

    /**
     * Live Paper 20-TPS tick loop with multi-target cleave, real gear/stamina snapshots,
     * speed/stationary movement sync, and generalized early-input drain.
     */
    public void tickLivePaper() {
        long tick = resolveTickForPaperAndEncounter();
        if (Bukkit.getServer() == null) {
            return;
        }
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (online.isEmpty()) {
            pendingEarlyInputs.clear();
            return;
        }

        long episode = messenger.getCurrentEpisodeGenId();
        TelegraphService teleSvc = engine.telegraphService();
        AutoDodgeService autoDodgeSvc = engine.autoDodgeService();
        GolemCombatService golemSvc = engine.golemCombatService();
        CombatCircleService circleSvc = engine.combatCircleService();
        HumanoidPvpOpponentService oppSvc = engine.humanoidPvpOpponentService();
        PvpInsightService insightSvc = engine.pvpInsightService();
        // Phase 0: Drain any pending early inputs scheduled for this tick before state/pose/snapshot assembly
        int earlyActivated = drainPendingEarlyInputs(tick);

        // Phase 1: Telegraph & TerrainSafetyProbe
        if (teleSvc != null) {
            teleSvc.tick(tick);
        }
        if (circleSvc != null) {
            circleSvc.setTerrainSafetyProbe(new PaperTerrainSafetyProbe(online.get(0).getWorld()));
        }

        // Phase 2: Golem transform sync + record all online player positions + record all alive bot positions
        if (golemSvc != null && golemSvc.activeGolemId() != null) {
            org.bukkit.entity.Entity gEnt = Bukkit.getEntity(golemSvc.activeGolemId());
            if (gEnt instanceof IronGolem ig && ig.isValid() && !ig.isDead()) {
                Location gLoc = ig.getLocation();
                golemSvc.syncGolemTransform(ig.getUniqueId(), gLoc.getX(), gLoc.getY(), gLoc.getZ(), gLoc.getYaw());
                engine.recordWorldPosition(ig.getUniqueId(), gLoc.getX(), gLoc.getY(), gLoc.getZ());
            }
        }
        for (Player p : online) {
            UUID pid = p.getUniqueId();
            Location loc = p.getLocation();
            engine.recordWorldPosition(pid, loc.getX(), loc.getY(), loc.getZ());
            if (circleSvc != null) {
                circleSvc.recordCombatantPosition(pid, loc.getX(), loc.getY(), loc.getZ());
            }
        }
        if (oppSvc != null && !oppSvc.allOpponents().isEmpty()) {
            oppSvc.syncAllPaperPositions();
        }

        // Phase 3: Circle update BEFORE entity state ticking and weapon sweeps (0-tick PvE interruption lag)
        if (circleSvc != null) {
            circleSvc.tick(tick, episode);
        }

        // Phase 4: Player tickEntityState, autoDodgeSvc, syncPaperMovementAttributes, and bot tickInputsAndMovementOnly
        for (Player p : online) {
            UUID pid = p.getUniqueId();
            Location loc = p.getLocation();
            engine.tickEntityState(pid, tick, episode, loc.getYaw());
            if (autoDodgeSvc != null && !autoDodgeSvc.wasPaperEvaluated(pid, tick)) {
                ActiveAttackState curAtk = engine.getActiveAttack(pid);
                boolean lockedOrStaggered = engine.isCriticallyStaggered(pid)
                        || engine.getActionPauseTicks(pid) > 0
                        || engine.getDeflectedRecoveryTicks(pid) > 0
                        || (curAtk != null && !curAtk.canDodge());
                AutoDodgeService.AutoDodgeDecision dodgeDec = autoDodgeSvc.evaluateTick(
                        pid,
                        engine.statService().snapshot(pid),
                        loc.getX(), loc.getY(), loc.getZ(),
                        lockedOrStaggered,
                        tick,
                        new PaperTerrainSafetyProbe(p.getWorld())
                );
                autoDodgeSvc.markPaperEvaluated(pid, tick);
                if (dodgeDec != null && dodgeDec.dodged()) {
                    double dx = dodgeDec.stepX() - loc.getX();
                    double dz = dodgeDec.stepZ() - loc.getZ();
                    if (Math.hypot(dx, dz) > 1e-4) {
                        p.setVelocity(new org.bukkit.util.Vector(dx, Math.max(p.getVelocity().getY(), 0.08), dz));
                    }
                    engine.recordWorldPosition(pid, dodgeDec.stepX(), dodgeDec.stepY(), dodgeDec.stepZ());
                    if (circleSvc != null) {
                        circleSvc.recordCombatantPosition(pid, dodgeDec.stepX(), dodgeDec.stepY(), dodgeDec.stepZ());
                    }
                }
            }
            syncPaperMovementAttributes(p);
        }
        if (oppSvc != null && !oppSvc.allOpponents().isEmpty()) {
            oppSvc.tickInputsAndMovementOnly(tick, episode);
        }

        // Phase 5: Assemble player, bot, and Golem poseEntries (0x84) BEFORE sweeps advance clipTick
        List<PoseEntityEntry> poseEntries = new ArrayList<>(online.size() + 8);
        Set<UUID> streamedEntityIds = new LinkedHashSet<>();

        for (Player p : online) {
            UUID pid = p.getUniqueId();
            streamedEntityIds.add(pid);
            Location loc = p.getLocation();
            ActiveAttackState atk = engine.getActiveAttack(pid);
            CombatStateService.EntityCombatStance stance = engine.combatStateService().getOrCreate(pid);
            int poseFlags = CombatChannelConstants.POSE_FLAG_VISIBLE;
            if (stance.mode() == CombatMode.DRAWN) poseFlags |= CombatChannelConstants.POSE_FLAG_COMBAT_DRAWN;
            if (stance.mode() == CombatMode.DRAWING || stance.mode() == CombatMode.SHEATHING) poseFlags |= CombatChannelConstants.POSE_FLAG_TRANSITIONING;
            if (engine.isCriticallyStaggered(pid)) poseFlags |= CombatChannelConstants.POSE_FLAG_STAGGERED;
            if (engine.combatStateService().isLockedOn(pid, tick)) poseFlags |= CombatChannelConstants.POSE_FLAG_LOCKED_ON;

            String clipId = atk != null ? atk.clipId() : JointPoseEvaluator.CLIP_IDLE_STANCE;
            float clipTick = atk != null ? atk.clipTick() : (tick % 100L);
            MotionPhase phase = atk != null
                    ? JointPoseEvaluator.phaseForClip(clipId, clipTick)
                    : MotionPhase.RECOVERY;
            float curveYaw = atk != null ? atk.curveYaw() : 0f;
            float curvePitch = atk != null ? atk.curvePitch() : 0f;
            float[] pOv = atk != null ? atk.pelvisOverride() : null;
            float[] wOv = atk != null ? atk.wristOverride() : null;

            if (poseEntries.size() < 255) {
                poseEntries.add(new PoseEntityEntry(
                        pid,
                        SkeletonType.PLAYER,
                        clipId,
                        clipTick,
                        phase,
                        loc.getX(),
                        loc.getY(),
                        loc.getZ(),
                        loc.getYaw(),
                        loc.getPitch(),
                        curveYaw,
                        curvePitch,
                        poseFlags,
                        0,
                        wOv != null ? wOv[0] : 0f,
                        wOv != null ? wOv[1] : 0f,
                        wOv != null ? wOv[2] : 0f,
                        wOv != null ? wOv[3] : 1f,
                        pOv != null ? pOv[0] : 0f,
                        pOv != null ? pOv[1] : 0f,
                        pOv != null ? pOv[2] : 0f,
                        pOv != null ? pOv[3] : 1f
                ));
            }
        }

        // Stream nearby living non-player opponents (humanoid sparring mobs & Iron Golem) for 11-joint rendering
        for (Player viewer : online) {
            if (poseEntries.size() >= 255) {
                break;
            }
            Location vLoc = viewer.getLocation();
            for (LivingEntity le : viewer.getWorld().getLivingEntities()) {
                if (poseEntries.size() >= 255) {
                    break;
                }
                if (le instanceof Player || le.isDead()) {
                    continue;
                }
                UUID eid = le.getUniqueId();
                if (!streamedEntityIds.add(eid)) {
                    continue;
                }
                Location lLoc = le.getLocation();
                if (lLoc.distanceSquared(vLoc) > 576.0) {
                    continue;
                }
                engine.recordWorldPosition(eid, lLoc.getX(), lLoc.getY(), lLoc.getZ());
                SkeletonType skelType = (le instanceof IronGolem)
                        ? SkeletonType.HAMLET_IRON_GOLEM
                        : SkeletonType.HUMANOID_OPPONENT;
                if (le instanceof IronGolem && golemSvc != null) {
                    golemSvc.syncGolemTransform(eid, lLoc.getX(), lLoc.getY(), lLoc.getZ(), lLoc.getYaw());
                    GolemCombatService.GolemPoseSnapshot gSnap = golemSvc.buildPoseSnapshot(eid, tick, lLoc.getYaw());
                    poseEntries.add(new PoseEntityEntry(
                            eid,
                            skelType,
                            gSnap.clipId(),
                            gSnap.clipTick(),
                            gSnap.phase(),
                            lLoc.getX(),
                            lLoc.getY(),
                            lLoc.getZ(),
                            gSnap.facingYaw(),
                            lLoc.getPitch(),
                            0f,
                            0f,
                            gSnap.poseFlags(),
                            0,
                            0f, 0f, 0f, 1f,
                            0f, 0f, 0f, 1f
                    ));
                } else {
                    ActiveAttackState npcAtk = engine.getActiveAttack(eid);
                    CombatStateService.EntityCombatStance npcStance = engine.combatStateService().getOrCreate(eid);
                    int npcPoseFlags = CombatChannelConstants.POSE_FLAG_VISIBLE;
                    if (npcStance.mode() == CombatMode.DRAWN) {
                        npcPoseFlags |= CombatChannelConstants.POSE_FLAG_COMBAT_DRAWN;
                    }
                    if (npcStance.mode() == CombatMode.DRAWING || npcStance.mode() == CombatMode.SHEATHING) {
                        npcPoseFlags |= CombatChannelConstants.POSE_FLAG_TRANSITIONING;
                    }
                    if (engine.isCriticallyStaggered(eid)) {
                        npcPoseFlags |= CombatChannelConstants.POSE_FLAG_STAGGERED;
                    }
                    if (engine.combatStateService().isLockedOn(eid, tick)) {
                        npcPoseFlags |= CombatChannelConstants.POSE_FLAG_LOCKED_ON;
                    }
                    String npcClipId = npcAtk != null ? npcAtk.clipId() : JointPoseEvaluator.CLIP_IDLE_STANCE;
                    float npcClipTick = npcAtk != null ? npcAtk.clipTick() : (float) (tick % 100L);
                    MotionPhase npcPhase = npcAtk != null
                            ? JointPoseEvaluator.phaseForClip(npcClipId, npcClipTick)
                            : MotionPhase.RECOVERY;
                    float npcCurveYaw = npcAtk != null ? npcAtk.curveYaw() : 0f;
                    float npcCurvePitch = npcAtk != null ? npcAtk.curvePitch() : 0f;
                    float[] npcPOv = npcAtk != null ? npcAtk.pelvisOverride() : null;
                    float[] npcWOv = npcAtk != null ? npcAtk.wristOverride() : null;
                    poseEntries.add(new PoseEntityEntry(
                            eid,
                            skelType,
                            npcClipId,
                            npcClipTick,
                            npcPhase,
                            lLoc.getX(),
                            lLoc.getY(),
                            lLoc.getZ(),
                            lLoc.getYaw(),
                            lLoc.getPitch(),
                            npcCurveYaw,
                            npcCurvePitch,
                            npcPoseFlags,
                            0,
                            npcWOv != null ? npcWOv[0] : 0f,
                            npcWOv != null ? npcWOv[1] : 0f,
                            npcWOv != null ? npcWOv[2] : 0f,
                            npcWOv != null ? npcWOv[3] : 1f,
                            npcPOv != null ? npcPOv[0] : 0f,
                            npcPOv != null ? npcPOv[1] : 0f,
                            npcPOv != null ? npcPOv[2] : 0f,
                            npcPOv != null ? npcPOv[3] : 1f
                    ));
                }
            }
        }

        // Phase 6: Execute player stepActiveAttackSweep, bot stepAllSweeps, and Golem stepWeaponedSweep
        List<S2cDebugBladeState> debugStates = new ArrayList<>();
        for (Player p : online) {
            UUID pid = p.getUniqueId();
            ActiveAttackState atk = engine.getActiveAttack(pid);
            if (atk != null) {
                Location loc = p.getLocation();
                List<ArticulatedTargetVolume> targets = collectNearbyArticulatedTargets(p, tick);
                float clipTickBefore = atk.clipTick();
                String clipBefore = atk.clipId();
                MotionPhase phaseBefore = JointPoseEvaluator.phaseForClip(clipBefore, clipTickBefore);
                S2cDebugBladeState[] outDbg = new S2cDebugBladeState[1];
                List<SweepTickEvent> events = engine.stepActiveAttackSweep(
                        pid, tick, loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch(),
                        targets, Integer.MAX_VALUE, outDbg
                );
                S2cDebugBladeState dbg = outDbg[0];
                logSweepAndTick(tick, pid, atk, clipBefore, clipTickBefore, phaseBefore, events, dbg);
                if (dbg != null) {
                    debugStates.add(dbg);
                }
            }
        }
        if (oppSvc != null && !oppSvc.allOpponents().isEmpty()) {
            Map<UUID, List<ArticulatedTargetVolume>> botTargets = new HashMap<>();
            for (HumanoidPvpOpponentService.HumanoidOpponentState bot : oppSvc.allOpponents()) {
                if (!bot.alive()) {
                    continue;
                }
                org.bukkit.entity.Entity e = Bukkit.getEntity(bot.opponentId());
                if (e instanceof LivingEntity le && !le.isDead()) {
                    botTargets.put(bot.opponentId(), collectNearbyArticulatedTargets(le, tick));
                }
            }
            oppSvc.stepAllSweeps(tick, botTargets);
        }
        if (golemSvc != null && golemSvc.activeGolemId() != null && engine.getActiveAttack(golemSvc.activeGolemId()) != null) {
            org.bukkit.entity.Entity gEnt = Bukkit.getEntity(golemSvc.activeGolemId());
            if (gEnt instanceof LivingEntity le && !le.isDead()) {
                golemSvc.stepWeaponedSweep(le.getUniqueId(), tick, collectNearbyArticulatedTargets(le, tick));
            }
        }

        // Phase 7: Drain pendingVfxEvents, transmit packets, clear cancellations, drain early inputs
        List<S2cCombatVfxEvent> vfxBatch = new ArrayList<>();
        S2cCombatVfxEvent vfxEv;
        while ((vfxEv = pendingVfxEvents.pollFirst()) != null) {
            vfxBatch.add(vfxEv);
        }

        for (Player viewer : online) {
            CombatMessengerService.SessionSyncState st = messenger.getSession(viewer.getUniqueId());
            if (st == null || !st.isAccepted()) {
                continue;
            }
            S2cPoseStream viewerPoseStream = buildPerViewerPoseStream(viewer.getUniqueId(), poseEntries, tick);
            messenger.sendPacket(viewer, viewerPoseStream);
            if (teleSvc != null) {
                CombatStatSnapshot viewerStats = engine.statService().snapshot(viewer.getUniqueId());
                for (S2cTelegraphEvent tgEv : teleSvc.collectPacketsForObserver(
                        viewerStats.reaction(), viewerStats.insight(), tick)) {
                    messenger.sendPacket(viewer, tgEv);
                }
            }
            if (insightSvc != null) {
                S2cPvpInsightSnapshot insPkt = insightSvc.pollPacketForObserver(viewer.getUniqueId(), tick, episode);
                if (insPkt != null) {
                    messenger.sendPacket(viewer, insPkt);
                }
            }
            for (S2cDebugBladeState dbg : debugStates) {
                messenger.sendPacket(viewer, dbg);
            }
            for (S2cCombatVfxEvent ev : vfxBatch) {
                messenger.sendPacket(viewer, ev);
            }
            if ((tick % 5L) == 0L || earlyActivated > 0 || !debugStates.isEmpty() || !vfxBatch.isEmpty()) {
                messenger.sendPacket(viewer, engine.buildCombatSnapshot(
                        viewer.getUniqueId(), tick, st.getLastProcessedSeq(), episode));
            }
        }
        if (teleSvc != null) {
            teleSvc.clearBroadcastedCancellations();
        }
    }

    public List<S2cCombatVfxEvent> drainPendingVfxEvents() {
        List<S2cCombatVfxEvent> out = new ArrayList<>();
        S2cCombatVfxEvent ev;
        while ((ev = pendingVfxEvents.pollFirst()) != null) {
            out.add(ev);
        }
        return out;
    }

    /**
     * Builds an observer-specific S2cPoseStream where each target's vitalMask is
     * strictly filtered by the viewer's own Insight stat (C1).
     */
    public S2cPoseStream buildPerViewerPoseStream(UUID viewerId, List<PoseEntityEntry> baseEntries, long tick) {
        double viewerInsight = engine.statService().snapshot(viewerId).insight();
        TargetDefenseRegistry targetReg = engine.targetDefenseRegistry();
        List<PoseEntityEntry> filtered = new ArrayList<>(baseEntries.size());
        for (PoseEntityEntry e : baseEntries) {
            int exposedMask = targetReg != null
                    ? targetReg.resolveExposedVitalMask(e.entityUuid())
                    : (VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO);
            int visibleMask = e.entityUuid().equals(viewerId)
                    ? 0
                    : VitalZoneResolver.resolveVisibleVitalMask(viewerInsight, exposedMask);
            filtered.add(new PoseEntityEntry(
                    e.entityUuid(),
                    e.skeletonType(),
                    e.clipId(),
                    e.clipTick(),
                    e.phase(),
                    e.wx(), e.wy(), e.wz(),
                    e.yaw(), e.pitch(),
                    e.curveYaw(), e.curvePitch(),
                    e.flags(),
                    visibleMask,
                    e.wristQx(), e.wristQy(), e.wristQz(), e.wristQw(),
                    e.pelvisQx(), e.pelvisQy(), e.pelvisQz(), e.pelvisQw()
            ));
        }
        return new S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, tick, filtered);
    }

    private void syncPaperMovementAttributes(Player p) {
        UUID pid = p.getUniqueId();
        CombatStatSnapshot stats = engine.statService().snapshot(pid);
        ActiveAttackState atk = engine.getActiveAttack(pid);
        AttributeInstance moveAttr = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (moveAttr != null) {
            double baseSpeed = 0.1;
            if (engine.isCriticallyStaggered(pid)) {
                baseSpeed = 0.03;
            } else if (atk != null && atk.isStationary()) {
                baseSpeed = 0.0;
            } else {
                baseSpeed = 0.1 * engine.gearService().moveSpeedMultiplier(pid, stats);
            }
            if (Math.abs(moveAttr.getBaseValue() - baseSpeed) > 1e-4) {
                moveAttr.setBaseValue(baseSpeed);
            }
        }
        CombatMovementState.PaperImpulse impulse = engine.movementService().consumePendingPaperImpulse(pid);
        if (impulse != null) {
            p.setVelocity(new org.bukkit.util.Vector(
                    impulse.vx(),
                    Math.max(p.getVelocity().getY(), impulse.vy()),
                    impulse.vz()
            ));
        }
    }

    public static boolean resolveTargetHasDefensePool(boolean isPlayer, String pdcEntityKey, String pdcArmorGrade) {
        if (isPlayer) {
            return true;
        }
        String normKey = EntityIntelligenceRegistry.normalizeKey(pdcEntityKey);
        if (HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(normKey)) {
            return true;
        }
        return pdcArmorGrade != null && !pdcArmorGrade.isBlank();
    }

    public static ArmorGrade resolveNonPlayerArmorGrade(String pdcEntityKey, String pdcArmorGrade) {
        if (pdcArmorGrade != null && !pdcArmorGrade.isBlank()) {
            try {
                return ArmorGrade.valueOf(pdcArmorGrade.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        String normKey = EntityIntelligenceRegistry.normalizeKey(pdcEntityKey);
        if (HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(normKey)) {
            return ArmorGrade.HEAVY;
        }
        return ArmorGrade.NONE_SHIRT;
    }

    private List<ArticulatedTargetVolume> collectNearbyArticulatedTargets(LivingEntity attacker, long tick) {
        List<ArticulatedTargetVolume> list = new ArrayList<>();
        Location aLoc = attacker.getLocation();
        for (LivingEntity le : attacker.getWorld().getLivingEntities()) {
            if (le.getUniqueId().equals(attacker.getUniqueId()) || le.isDead()) {
                continue;
            }
            Location lLoc = le.getLocation();
            if (lLoc.distanceSquared(aLoc) <= 36.0) {
                float hw = (float) Math.max(0.25, le.getWidth() * 0.5);
                float h = (float) Math.max(0.5, le.getHeight());
                SkeletonType skel = (le instanceof IronGolem)
                        ? SkeletonType.HAMLET_IRON_GOLEM
                        : (le instanceof Player ? SkeletonType.PLAYER : SkeletonType.HUMANOID_OPPONENT);
                boolean isPlayer = le instanceof Player;
                PersistentDataContainer pdc = le.getPersistentDataContainer();
                String pdcEntityKey = pdc.get(StarterZoneEntityTagger.KEY_ENTITY_KEY, PersistentDataType.STRING);
                String normKey = EntityIntelligenceRegistry.normalizeKey(pdcEntityKey);
                if (HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(normKey)
                        && attacker instanceof Player attackerPlayer
                        && attackerPlayer.getGameMode() != GameMode.SURVIVAL
                        && attackerPlayer.getGameMode() != GameMode.ADVENTURE) {
                    continue;
                }
                String pdcArmorGrade = pdc.get(ArmorGradeResolver.KEY_ARMOR_GRADE, PersistentDataType.STRING);
                TargetCombatProfile regProfile = (!isPlayer && engine.targetDefenseRegistry() != null)
                        ? engine.targetDefenseRegistry().get(le.getUniqueId())
                        : null;
                ArmorGrade grade = isPlayer
                        ? ArmorGradeResolver.resolvePlayerArmor((Player) le)
                        : (regProfile != null ? regProfile.armorGrade() : resolveNonPlayerArmorGrade(pdcEntityKey, pdcArmorGrade));
                boolean hasDefensePool = isPlayer
                        || (regProfile != null ? regProfile.hasDefensePool() : resolveTargetHasDefensePool(false, pdcEntityKey, pdcArmorGrade));

                ActiveAttackState oppAtk = engine.getActiveAttack(le.getUniqueId());
                if (oppAtk != null) {
                    MotionPhase oppPhase = JointPoseEvaluator.phaseForClip(oppAtk.clipId(), oppAtk.clipTick());
                    boolean oppBladeActive = oppPhase == MotionPhase.ACTIVE && !oppAtk.awaitingGesture();
                    JointPoseSample oppPose = JointPoseEvaluator.evaluate(
                            skel, oppAtk.clipId(), oppPhase, oppAtk.clipTick(), tick,
                            lLoc.getX(), lLoc.getY(), lLoc.getZ(), lLoc.getYaw(), lLoc.getPitch(),
                            oppAtk.curveYaw(), oppAtk.curvePitch(),
                            oppAtk.pelvisOverride(), oppAtk.wristOverride()
                    );
                    Vec3f oppCurrBase = oppPose.bladeBase();
                    Vec3f oppCurrTip = oppPose.bladeTip();
                    Vec3f oppPrevBase = oppAtk.prevBase() != null ? oppAtk.prevBase() : oppCurrBase;
                    Vec3f oppPrevTip = oppAtk.prevTip() != null ? oppAtk.prevTip() : oppCurrTip;
                    list.add(ArticulatedTargetVolume.fromPoseSample(
                            le.getUniqueId(), oppPose, grade, hasDefensePool,
                            oppBladeActive, oppAtk.attackId(),
                            oppPrevBase, oppPrevTip, oppCurrBase, oppCurrTip,
                            oppAtk.snapshotPowerGear(), oppAtk.isBackInput()
                    ));
                } else {
                    list.add(ArticulatedTargetVolume.fromFallbackAabb(
                            le.getUniqueId(), skel, grade, hasDefensePool,
                            lLoc.getX(), lLoc.getY(), lLoc.getZ(), hw, h
                    ));
                }
            }
        }
        return list;
    }

    /**
     * Swept blade collision: interpolates segment (prevBase, prevTip)->(currBase, currTip)
     * across SWEEP_SUBSTEPS substeps and tests exact slab intersection against the target AABB.
     */
    public static SweepHitResult testSweptBladeVsAabb(
            Vec3f prevBase,
            Vec3f prevTip,
            Vec3f currBase,
            Vec3f currTip,
            TargetVolume target
    ) {
        if (!isFiniteVec(prevBase) || !isFiniteVec(prevTip)
                || !isFiniteVec(currBase) || !isFiniteVec(currTip)
                || target == null
                || !Double.isFinite(target.x()) || !Double.isFinite(target.y()) || !Double.isFinite(target.z())
                || !Float.isFinite(target.halfWidth()) || !Float.isFinite(target.height())) {
            return new SweepHitResult(false, new Vec3f(0f, 0f, 0f), 0.5);
        }
        double minX = target.x() - target.halfWidth();
        double maxX = target.x() + target.halfWidth();
        double minY = target.y();
        double maxY = target.y() + target.height();
        double minZ = target.z() - target.halfWidth();
        double maxZ = target.z() + target.halfWidth();

        for (int i = 0; i <= SWEEP_SUBSTEPS; i++) {
            float u = i / (float) SWEEP_SUBSTEPS;
            Vec3f b = lerpVec(prevBase, currBase, u);
            Vec3f t = lerpVec(prevTip, currTip, u);
            Vec3f hitPt = intersectSegmentAabb(b, t, minX, maxX, minY, maxY, minZ, maxZ);
            if (hitPt != null) {
                double relY = Math.max(0.0, Math.min(1.0, (hitPt.y() - minY) / Math.max(0.01, target.height())));
                return new SweepHitResult(true, hitPt, relY);
            }
        }
        Vec3f tipEdgeHit = intersectSegmentAabb(prevTip, currTip, minX, maxX, minY, maxY, minZ, maxZ);
        if (tipEdgeHit != null) {
            double relY = Math.max(0.0, Math.min(1.0, (tipEdgeHit.y() - minY) / Math.max(0.01, target.height())));
            return new SweepHitResult(true, tipEdgeHit, relY);
        }
        return new SweepHitResult(false, new Vec3f(0f, 0f, 0f), 0.5);
    }

    private static boolean isFiniteVec(Vec3f v) {
        return v != null && Float.isFinite(v.x()) && Float.isFinite(v.y()) && Float.isFinite(v.z());
    }

    private static Vec3f intersectSegmentAabb(
            Vec3f p0,
            Vec3f p1,
            double minX, double maxX,
            double minY, double maxY,
            double minZ, double maxZ
    ) {
        if (!isFiniteVec(p0) || !isFiniteVec(p1)
                || !Double.isFinite(minX) || !Double.isFinite(maxX)
                || !Double.isFinite(minY) || !Double.isFinite(maxY)
                || !Double.isFinite(minZ) || !Double.isFinite(maxZ)) {
            return null;
        }
        double dx = p1.x() - p0.x();
        double dy = p1.y() - p0.y();
        double dz = p1.z() - p0.z();

        double tMin = 0.0;
        double tMax = 1.0;

        double[][] axes = {
                {p0.x(), dx, minX, maxX},
                {p0.y(), dy, minY, maxY},
                {p0.z(), dz, minZ, maxZ}
        };
        for (double[] ax : axes) {
            double o = ax[0];
            double d = ax[1];
            double lo = ax[2];
            double hi = ax[3];
            if (Math.abs(d) < 1e-9) {
                if (o < lo || o > hi) {
                    return null;
                }
            } else {
                double invD = 1.0 / d;
                double t1 = (lo - o) * invD;
                double t2 = (hi - o) * invD;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) {
                    return null;
                }
            }
        }
        double hitT = Math.max(0.0, Math.min(1.0, tMin));
        return new Vec3f(
                (float) (p0.x() + dx * hitT),
                (float) (p0.y() + dy * hitT),
                (float) (p0.z() + dz * hitT)
        );
    }

    private static Vec3f lerpVec(Vec3f a, Vec3f b, float u) {
        return new Vec3f(
                a.x() + (b.x() - a.x()) * u,
                a.y() + (b.y() - a.y()) * u,
                a.z() + (b.z() - a.z()) * u
        );
    }

    private void appendJsonl(String jsonLine) {
        Path path = this.debugLogPath;
        if (!debugLoggingEnabled || path == null) {
            return;
        }
        try {
            Files.writeString(
                    path,
                    jsonLine + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException ignored) {
        }
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void sendToPlayer(UUID playerId, S2cDebugBladeState pkt) {
        if (Bukkit.getServer() == null) {
            return;
        }
        Player p = Bukkit.getPlayer(playerId);
        if (p != null && p.isOnline()) {
            messenger.sendPacket(p, pkt);
        }
    }
}
