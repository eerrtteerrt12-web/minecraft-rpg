package com.isekai.combat.client.net;

import com.isekai.combat.client.render.CombatVfxAndAudioPlayer;
import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.ClockSyncFilter;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sClockPing;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.CombatPacket;
import com.isekai.combat.shared.protocol.CombatPacketCodec.PoseEntityEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cClockPong;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cDebugBladeState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cHandshakeAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPoseStream;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import com.isekai.combat.shared.protocol.PoseReconciler;
import com.isekai.combat.shared.protocol.PoseReconciler.ReconcileStepResult;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Client-side sync controller wired directly to shared/ CombatPacketCodec (0x01..0x04, 0x81..0x89).
 * Handles handshake, coprime 83ms clock ping/pong via ClockSyncFilter, full 0x03 C2S_INPUT_FRAME,
 * 0x04 C2S_LOCKON_QUERY, pose reconciliation (<= 3 updates), telegraphs/insight/VFX, and Stage 2 JSONL logging.
 */
public final class ClientSyncController {

    public static final String CLIENT_MOD_VERSION = "0.1.0";

    public static final class TrackedPoseState {
        public final UUID entityUuid;
        public PoseEntityEntry latestServerEntry;
        public String clipId;
        public MotionPhase phase;
        public float clientClipTick;
        public long lastServerTick;
        public long lastLocalUpdateTick;
        public int reconcileUpdatesRemaining;
        public int reconcileUpdatesUsed;
        public JointPoseSample lastEvaluatedPose;

        TrackedPoseState(UUID entityUuid, PoseEntityEntry entry, long serverTick) {
            this.entityUuid = entityUuid;
            this.latestServerEntry = entry;
            this.clipId = entry.clipId();
            this.phase = entry.phase();
            this.clientClipTick = entry.clipTick();
            this.lastServerTick = serverTick;
        }
    }

    private final Map<UUID, TrackedPoseState> trackedEntities = new ConcurrentHashMap<>();
    private final ClockSyncFilter clockSync = new ClockSyncFilter();
    private final ClientCombatState combatState = new ClientCombatState();
    private final V1DiagnosticState v1DiagnosticState = new V1DiagnosticState();
    private final CombatVfxAndAudioPlayer vfxAudioPlayer = new CombatVfxAndAudioPlayer(combatState);
    private final AtomicInteger pingSeq = new AtomicInteger(0);
    private final AtomicInteger lockonQuerySeq = new AtomicInteger(0);
    private final AtomicLong lastPingSentNs = new AtomicLong(0L);
    private final AtomicLong v1RequestSeq = new AtomicLong(0L);
    private volatile ScheduledExecutorService pingExecutor;
    private volatile Consumer<C2sInputFrame> testInputSink;
    private volatile Consumer<C2sV1ToolAction> testV1ActionSink;
    private volatile Consumer<C2sV1RequestState> testV1RequestSink;

    private volatile boolean connected;
    private volatile boolean handshakeAccepted;
    private volatile String rejectReason = "";
    private volatile long clientTick;
    private volatile long episodeGenId = 1L;
    private volatile int inputSeq;
    private volatile S2cCombatSnapshot latestSnapshot;
    private volatile S2cDebugBladeState latestDebugBlade;
    private volatile long latestContactClientTick = -1L;
    private volatile float latestContactX;
    private volatile float latestContactY;
    private volatile float latestContactZ;
    private volatile boolean debugOverlayEnabled = Boolean.getBoolean("isekai.stage2Debug");

    private volatile String localActiveClip;
    private volatile float localClipTick;
    private volatile long localStartServerTick = -1L;
    private volatile long lastLoggedLocalBladeEstTick = -1L;

    public void onJoin() {
        stopPingScheduler();
        trackedEntities.clear();
        clockSync.reset();
        combatState.reset();
        v1DiagnosticState.reset();
        connected = true;
        handshakeAccepted = false;
        rejectReason = "";
        clientTick = 0L;
        episodeGenId = 1L;
        inputSeq = 0;
        pingSeq.set(0);
        lockonQuerySeq.set(0);
        lastPingSentNs.set(0L);
        v1RequestSeq.set(0L);
        latestSnapshot = null;
        latestDebugBlade = null;
        latestContactClientTick = -1L;
        localActiveClip = null;
        localClipTick = 0.0f;
        localStartServerTick = -1L;
        lastLoggedLocalBladeEstTick = -1L;

        sendPacket(new C2sHandshake(
                JointMotionSchema.SCHEMA_VERSION,
                CLIENT_MOD_VERSION,
                JointMotionSchema.JOINT_LAYOUT_HASH
        ));
        sendClockPing();

        ScheduledExecutorService exec = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "isekai-clock-ping");
            t.setDaemon(true);
            return t;
        });
        this.pingExecutor = exec;
        exec.scheduleAtFixedRate(
                this::sendScheduledClockPing,
                ClockSyncFilter.PING_CADENCE_NS,
                ClockSyncFilter.PING_CADENCE_NS,
                TimeUnit.NANOSECONDS
        );
    }

    public void onDisconnect() {
        connected = false;
        handshakeAccepted = false;
        stopPingScheduler();
        clockSync.reset();
        trackedEntities.clear();
        combatState.reset();
        v1DiagnosticState.reset();
        localActiveClip = null;
        latestDebugBlade = null;
        latestContactClientTick = -1L;
        localStartServerTick = -1L;
        lastLoggedLocalBladeEstTick = -1L;
        inputSeq = 0;
    }

    public void onClientTick(Minecraft mc) {
        beginClientTick(mc);
        endClientTick(mc);
    }

    public void beginClientTick(Minecraft mc) {
        if (!connected || mc.player == null) {
            return;
        }
        clientTick++;
        long nowNs = System.nanoTime();
        if (nowNs - lastPingSentNs.get() >= ClockSyncFilter.PING_CADENCE_NS) {
            sendClockPing();
        }
    }

    public void endClientTick(Minecraft mc) {
        if (mc.player == null) {
            return;
        }
        long estSrvTick = connected ? estimatedServerTick() : clientTick;
        combatState.tick(estSrvTick);

        if (!connected) {
            return;
        }

        for (TrackedPoseState state : trackedEntities.values()) {
            PoseEntityEntry entry = state.latestServerEntry;
            if (entry == null) {
                continue;
            }
            if (state.phase != MotionPhase.CANCELLED) {
                state.clientClipTick = PoseReconciler.advanceClientClipTick(state.clipId, state.clientClipTick);
                state.phase = JointPoseEvaluator.phaseForClip(state.clipId, state.clientClipTick);
                state.lastLocalUpdateTick = clientTick;
                JointPoseSample sample = evaluatePoseForEntry(entry, state.phase, state.clientClipTick, estSrvTick);
                state.lastEvaluatedPose = sample;
                if (state.phase == MotionPhase.ACTIVE && sample != null) {
                    combatState.recordBladeSample(state.entityUuid, sample.bladeBase(), sample.bladeTip(), clientTick);
                } else if (state.phase == MotionPhase.CANCELLED || JointPoseEvaluator.CLIP_IDLE_STANCE.equals(state.clipId)) {
                    combatState.clearBladeTrail(state.entityUuid);
                }
            }
        }

        if (localActiveClip != null && estSrvTick >= localStartServerTick) {
            long elapsed = estSrvTick - localStartServerTick;
            if (elapsed > (long) JointPoseEvaluator.SLASH_TOTAL_TICKS) {
                localActiveClip = null;
                localClipTick = 0.0f;
            } else if (estSrvTick > lastLoggedLocalBladeEstTick) {
                localClipTick = (float) elapsed;
                lastLoggedLocalBladeEstTick = estSrvTick;
                JointPoseSample localSample = JointPoseEvaluator.evaluate(
                        SkeletonType.PLAYER,
                        localActiveClip,
                        JointPoseEvaluator.phaseForClip(localActiveClip, localClipTick),
                        localClipTick,
                        estSrvTick,
                        mc.player.getX(),
                        mc.player.getY(),
                        mc.player.getZ(),
                        mc.player.getYRot(),
                        mc.player.getXRot(),
                        0f,
                        0f
                );
                if (localSample.phase() == MotionPhase.ACTIVE) {
                    combatState.recordBladeSample(mc.player.getUUID(), localSample.bladeBase(), localSample.bladeTip(), clientTick);
                }
                Vec3f base = localSample.bladeBase();
                Vec3f tip = localSample.bladeTip();
                appendJsonl(mc, String.format(
                        Locale.ROOT,
                        "{\"event\":\"client_blade_tick\",\"clientTick\":%d,\"estServerTick\":%d,\"clip\":\"%s\",\"clipTick\":%.2f,\"base\":[%.4f,%.4f,%.4f],\"tip\":[%.4f,%.4f,%.4f]}",
                        clientTick, estSrvTick, localActiveClip, localClipTick,
                        base.x(), base.y(), base.z(), tip.x(), tip.y(), tip.z()
                ));
                if (elapsed >= (long) JointPoseEvaluator.SLASH_TOTAL_TICKS) {
                    localActiveClip = null;
                    localClipTick = 0.0f;
                }
            }
        }
    }

    public void injectPoseDriftForTest(Minecraft mc, float driftTicks) {
        if (!connected) {
            return;
        }
        int affected = 0;
        for (TrackedPoseState state : trackedEntities.values()) {
            if (state.latestServerEntry != null && !JointPoseEvaluator.CLIP_IDLE_STANCE.equals(state.clipId)) {
                state.clientClipTick = Math.max(0.0f, state.clientClipTick + driftTicks);
                state.phase = JointPoseEvaluator.phaseForClip(state.clipId, state.clientClipTick);
                state.lastEvaluatedPose = evaluatePoseForEntry(
                        state.latestServerEntry, state.phase, state.clientClipTick, estimatedServerTick()
                );
                affected++;
            }
        }
        appendJsonl(mc, String.format(
                Locale.ROOT,
                "{\"event\":\"pose_drift_injected\",\"clientTick\":%d,\"driftTicks\":%.2f,\"affected\":%d}",
                clientTick, driftTicks, affected
        ));
    }

    public void sendInputAction(int action, float curveYaw, float curvePitch) {
        sendInputFrame(0, 0, 0, 0, 0, action, curveYaw, curvePitch, 0, 0, 0);
    }

    public void sendInputFrame(
            int moveMask,
            int dashDir,
            int jumpHoldTicks,
            int speedGearCmd,
            int powerGearCmd,
            int attackAction,
            float curveYaw,
            float curvePitch,
            int skillGestureDir,
            int flags,
            int reboundMeta
    ) {
        Consumer<C2sInputFrame> sink = testInputSink;
        if (sink == null && (!connected || !handshakeAccepted)) {
            return;
        }
        int seq = (inputSeq == Integer.MAX_VALUE) ? (inputSeq = 1) : ++inputSeq;
        long estArrivalTick = predictedArrivalServerTick();
        if (connected && handshakeAccepted && attackAction == CombatChannelConstants.ACTION_SLASH && localActiveClip == null) {
            localActiveClip = JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ;
            localClipTick = 0.0f;
            localStartServerTick = estArrivalTick + 1L;
            lastLoggedLocalBladeEstTick = -1L;
            appendJsonl(Minecraft.getInstance(), String.format(
                    Locale.ROOT,
                    "{\"event\":\"input_sent\",\"seq\":%d,\"clientTick\":%d,\"estServerTick\":%d,\"localStartServerTick\":%d,\"action\":%d,\"minRttMs\":%.2f,\"medianRttMs\":%.2f}",
                    seq, clientTick, estArrivalTick, localStartServerTick, attackAction,
                    clockSync.minRttMs(), clockSync.medianRttMs()
            ));
        }
        if (attackAction != CombatChannelConstants.ACTION_NONE || speedGearCmd != 0 || powerGearCmd != 0) {
            combatState.markCombatActivity(40);
        }
        C2sInputFrame frame = new C2sInputFrame(
                JointMotionSchema.SCHEMA_VERSION,
                seq,
                clientTick,
                estArrivalTick,
                episodeGenId,
                moveMask & 0xFF,
                dashDir & 0xFF,
                jumpHoldTicks & 0xFF,
                speedGearCmd,
                powerGearCmd,
                attackAction & 0xFF,
                curveYaw,
                curvePitch,
                skillGestureDir & 0xFF,
                flags & 0xFF,
                reboundMeta & 0xFFFF
        );
        if (sink != null) {
            sink.accept(frame);
        }
        if (connected && handshakeAccepted) {
            sendPacket(frame);
        }
    }

    public long sendV1ToolAction(
            String actionId,
            String key,
            UUID targetId,
            double numericValue,
            String stringValue,
            boolean boolValue
    ) {
        long reqId = v1RequestSeq.incrementAndGet();
        C2sV1ToolAction pkt = new C2sV1ToolAction(
                JointMotionSchema.SCHEMA_VERSION,
                reqId,
                actionId != null ? actionId : "",
                targetId,
                key != null ? key : "",
                numericValue,
                stringValue != null ? stringValue : "",
                boolValue
        );
        Consumer<C2sV1ToolAction> sink = testV1ActionSink;
        if (sink != null) {
            sink.accept(pkt);
        }
        if (connected && handshakeAccepted) {
            sendPacket(pkt);
        }
        return reqId;
    }

    public void requestV1State(boolean includeJudgmentLog, int maxLogEntries) {
        int limit = includeJudgmentLog
                ? Math.max(1, Math.min(CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES, maxLogEntries))
                : 0;
        long since = v1DiagnosticState.getLastLogSeqSeen();
        C2sV1RequestState pkt = new C2sV1RequestState(
                JointMotionSchema.SCHEMA_VERSION,
                since,
                limit,
                null
        );
        Consumer<C2sV1RequestState> sink = testV1RequestSink;
        if (sink != null) {
            sink.accept(pkt);
        }
        if (connected && handshakeAccepted) {
            sendPacket(pkt);
        }
    }

    public boolean requestOlderV1Logs(int maxLogEntries) {
        long oldest = v1DiagnosticState.getOldestCachedLogSeq();
        if (oldest <= 1L) {
            return false;
        }
        int limit = Math.max(1, Math.min(CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES, maxLogEntries));
        C2sV1RequestState pkt = new C2sV1RequestState(
                JointMotionSchema.SCHEMA_VERSION,
                -oldest,
                limit,
                null
        );
        Consumer<C2sV1RequestState> sink = testV1RequestSink;
        if (sink != null) {
            sink.accept(pkt);
        }
        if (connected && handshakeAccepted) {
            sendPacket(pkt);
        }
        return true;
    }

    public void setTestInputSink(Consumer<C2sInputFrame> sink) {
        this.testInputSink = sink;
    }

    public void setTestV1ActionSink(Consumer<C2sV1ToolAction> sink) {
        this.testV1ActionSink = sink;
    }

    public void setTestV1RequestSink(Consumer<C2sV1RequestState> sink) {
        this.testV1RequestSink = sink;
    }

    public void sendLockonQuery(UUID targetUuid, float lookYaw, float lookPitch, float maxRange) {
        if (!connected || !handshakeAccepted) {
            return;
        }
        int qSeq = lockonQuerySeq.incrementAndGet();
        sendPacket(new C2sLockonQuery(
                JointMotionSchema.SCHEMA_VERSION,
                qSeq,
                episodeGenId,
                targetUuid,
                lookYaw,
                lookPitch,
                maxRange
        ));
    }

    public void onServerPacket(Minecraft mc, CombatPayload payload) {
        onServerPacket(mc, payload, System.nanoTime());
    }

    public void onServerPacket(Minecraft mc, CombatPayload payload, long rxMonoNanos) {
        if (payload == null || payload.data() == null) {
            return;
        }
        CombatPacket packet;
        try {
            packet = CombatPacketCodec.decode(payload.data());
        } catch (RuntimeException ex) {
            return;
        }
        switch (packet) {
            case S2cHandshakeAck ack -> {
                this.handshakeAccepted = ack.accepted();
                this.rejectReason = ack.rejectReason();
                appendJsonl(mc, String.format(
                        Locale.ROOT,
                        "{\"event\":\"handshake_ack\",\"clientTick\":%d,\"accepted\":%s,\"serverLayoutHash\":\"%s\",\"rejectReason\":\"%s\"}",
                        clientTick, ack.accepted(), Long.toHexString(ack.serverLayoutHash()),
                        ack.rejectReason().replace("\"", "\\\"")
                ));
            }
            case S2cClockPong pong -> {
                clockSync.onPong(pong.clientMonoNanos(), rxMonoNanos, pong.serverTick());
                double rttMs = Math.max(0.0, (rxMonoNanos - pong.clientMonoNanos()) / 1_000_000.0);
                appendJsonl(mc, String.format(
                        Locale.ROOT,
                        "{\"event\":\"clock_pong\",\"clientTick\":%d,\"pingSeq\":%d,\"serverTick\":%d,\"rttMs\":%.2f,\"minRttMs\":%.2f,\"medianRttMs\":%.2f,\"upperRawOffset\":%.3f,\"offsetTicks\":%.3f,\"regimeResets\":%d}",
                        clientTick, pong.pingSeq(), pong.serverTick(), rttMs,
                        clockSync.minRttMs(), clockSync.medianRttMs(),
                        clockSync.upperRawOffset(), clockSync.clockOffsetTicks(), clockSync.regimeResetCount()
                ));
            }
            case S2cCombatSnapshot snap -> {
                if (combatState.getShowcaseMode() != ClientCombatState.ShowcaseMode.OFF) {
                    break;
                }
                if (snap.episodeGenId() < this.episodeGenId) {
                    break;
                }
                this.latestSnapshot = snap;
                if (snap.episodeGenId() > this.episodeGenId) {
                    resetEpisodeSyncState(snap.episodeGenId());
                }
                combatState.applySnapshot(snap);
            }
            case S2cPoseStream stream -> {
                if (combatState.getShowcaseMode() != ClientCombatState.ShowcaseMode.OFF
                        || mc == null
                        || mc.player == null) {
                    break;
                }
                UUID localPlayerId = mc.player.getUUID();
                Set<UUID> seenUuids = new HashSet<>(stream.entries().size() * 2 + 1);
                for (PoseEntityEntry entry : stream.entries()) {
                    if (localPlayerId != null && localPlayerId.equals(entry.entityUuid())
                            && localActiveClip != null && localActiveClip.equals(entry.clipId())) {
                        long srvStartEvalTick = stream.serverTick() - Math.round(entry.clipTick());
                        if (srvStartEvalTick != localStartServerTick) {
                            appendJsonl(mc, String.format(
                                    Locale.ROOT,
                                    "{\"event\":\"local_start_reconciled\",\"serverTick\":%d,\"clientTick\":%d,\"oldStart\":%d,\"newStart\":%d}",
                                    stream.serverTick(), clientTick, localStartServerTick, srvStartEvalTick
                            ));
                            localStartServerTick = srvStartEvalTick;
                        }
                    }
                    seenUuids.add(entry.entityUuid());
                    TrackedPoseState existing = trackedEntities.get(entry.entityUuid());
                    TrackedPoseState state;
                    if (existing == null) {
                        state = new TrackedPoseState(entry.entityUuid(), entry, stream.serverTick());
                        trackedEntities.put(entry.entityUuid(), state);
                        appendJsonl(mc, String.format(
                                Locale.ROOT,
                                "{\"event\":\"pose_entity_seen\",\"serverTick\":%d,\"clientTick\":%d,\"entity\":\"%s\",\"skeletonType\":\"%s\"}",
                                stream.serverTick(), clientTick, entry.entityUuid(), entry.skeletonType().name()
                        ));
                    } else {
                        state = existing;
                        state.latestServerEntry = entry;
                        state.lastServerTick = stream.serverTick();
                        state.lastLocalUpdateTick = clientTick;
                        if (!Objects.equals(state.clipId, entry.clipId())) {
                            state.clipId = entry.clipId();
                            state.phase = entry.phase();
                            state.clientClipTick = entry.clipTick();
                            state.reconcileUpdatesRemaining = 0;
                            state.reconcileUpdatesUsed = 0;
                        } else {
                            ReconcileStepResult step = PoseReconciler.onAuthoritativeUpdate(
                                    entry.clipId(),
                                    state.clientClipTick,
                                    state.phase,
                                    entry.clipTick(),
                                    entry.phase(),
                                    state.reconcileUpdatesRemaining,
                                    state.reconcileUpdatesUsed
                            );
                            state.clientClipTick = step.newClientClipTick();
                            state.phase = step.newPhase();
                            state.reconcileUpdatesRemaining = step.reconcileUpdatesRemaining();
                            state.reconcileUpdatesUsed = step.reconcileUpdatesUsed();
                            if (step.reconciledThisUpdate() && !JointPoseEvaluator.CLIP_IDLE_STANCE.equals(entry.clipId())) {
                                appendJsonl(mc, String.format(
                                        Locale.ROOT,
                                        "{\"event\":\"pose_reconcile_step\",\"serverTick\":%d,\"clientTick\":%d,\"entity\":\"%s\",\"clientClipTick\":%.3f,\"serverClipTick\":%.2f,\"reconcileRem\":%d,\"reconcileUsed\":%d,\"converged\":%s}",
                                        stream.serverTick(), clientTick, entry.entityUuid(),
                                        state.clientClipTick, entry.clipTick(),
                                        state.reconcileUpdatesRemaining, state.reconcileUpdatesUsed,
                                        step.converged()
                                ));
                            }
                        }
                    }

                    JointPoseSample evaluated = evaluatePoseForEntry(
                            entry,
                            state.phase,
                            state.clientClipTick,
                            stream.serverTick()
                    );
                    state.lastEvaluatedPose = evaluated;
                    if (state.phase == MotionPhase.ACTIVE && evaluated != null) {
                        combatState.recordBladeSample(entry.entityUuid(), evaluated.bladeBase(), evaluated.bladeTip(), clientTick);
                    }
                    if (!JointPoseEvaluator.CLIP_IDLE_STANCE.equals(entry.clipId()) && evaluated != null) {
                        Vec3f base = evaluated.bladeBase();
                        Vec3f tip = evaluated.bladeTip();
                        appendJsonl(mc, String.format(
                                Locale.ROOT,
                                "{\"event\":\"pose_stream_eval\",\"serverTick\":%d,\"clientTick\":%d,\"entity\":\"%s\",\"clip\":\"%s\",\"clipTick\":%.2f,\"serverClipTick\":%.2f,\"phase\":\"%s\",\"base\":[%.4f,%.4f,%.4f],\"tip\":[%.4f,%.4f,%.4f],\"reconcileRem\":%d,\"reconcileUsed\":%d}",
                                stream.serverTick(), clientTick, entry.entityUuid(), entry.clipId(),
                                state.clientClipTick, entry.clipTick(),
                                state.phase.name(), base.x(), base.y(), base.z(), tip.x(), tip.y(), tip.z(),
                                state.reconcileUpdatesRemaining, state.reconcileUpdatesUsed
                        ));
                    }
                }
                trackedEntities.keySet().retainAll(seenUuids);
            }
            case S2cDebugBladeState dbg -> {
                this.latestDebugBlade = dbg;
                if (dbg.contactOccurred()) {
                    this.latestContactClientTick = clientTick;
                    this.latestContactX = dbg.contactX();
                    this.latestContactY = dbg.contactY();
                    this.latestContactZ = dbg.contactZ();
                }
                appendJsonl(mc, String.format(
                        Locale.ROOT,
                        "{\"event\":\"server_debug_blade\",\"serverTick\":%d,\"clientTick\":%d,\"attackId\":%d,\"base\":[%.4f,%.4f,%.4f],\"tip\":[%.4f,%.4f,%.4f],\"contact\":%s,\"contactPt\":[%.4f,%.4f,%.4f],\"confirmedAtTick\":%d,\"rejectedReason\":%d}",
                        dbg.serverTick(), clientTick, dbg.attackId(),
                        dbg.baseX(), dbg.baseY(), dbg.baseZ(),
                        dbg.tipX(), dbg.tipY(), dbg.tipZ(),
                        dbg.contactOccurred(),
                        dbg.contactX(), dbg.contactY(), dbg.contactZ(),
                        dbg.confirmedAtTick(), dbg.rejectedReason()
                ));
            }
            case S2cTelegraphEvent tel -> combatState.applyTelegraphEvent(tel);
            case S2cPvpInsightSnapshot ins -> combatState.applyPvpInsightSnapshot(ins);
            case S2cCombatVfxEvent vfx -> vfxAudioPlayer.onVfxEvent(mc, vfx);
            case S2cLockonResult lock -> combatState.applyLockonResult(lock);
            case S2cV1ToolAck ack -> v1DiagnosticState.applyToolAck(ack);
            case S2cV1TrialState trialState -> {
                if (trialState.episodeGenId() > this.episodeGenId) {
                    resetEpisodeSyncState(trialState.episodeGenId());
                }
                v1DiagnosticState.applyTrialState(trialState);
            }
            case S2cV1JudgmentLogBatch logBatch -> v1DiagnosticState.applyJudgmentLogBatch(logBatch);
            default -> {
            }
        }
    }

    private void resetEpisodeSyncState(long newEpisodeGenId) {
        this.episodeGenId = newEpisodeGenId;
        this.trackedEntities.clear();
        this.localActiveClip = null;
        this.localClipTick = 0.0f;
        this.localStartServerTick = -1L;
        this.lastLoggedLocalBladeEstTick = -1L;
        this.latestDebugBlade = null;
        this.latestContactClientTick = -1L;
        this.inputSeq = 0;
    }

    public ClientCombatState combatState() {
        return combatState;
    }

    public V1DiagnosticState v1DiagnosticState() {
        return v1DiagnosticState;
    }

    public CombatVfxAndAudioPlayer vfxAudioPlayer() {
        return vfxAudioPlayer;
    }

    public boolean isConnected() {
        return connected;
    }

    public long getClientTick() {
        return clientTick;
    }

    public long getEpisodeGenId() {
        return episodeGenId;
    }

    public long estimatedServerTick() {
        return clockSync.estimatedServerTick(System.nanoTime());
    }

    public long predictedArrivalServerTick() {
        return clockSync.predictedArrivalServerTick(System.nanoTime());
    }

    public Collection<TrackedPoseState> trackedEntities() {
        return trackedEntities.values();
    }

    public boolean isHandshakeAccepted() {
        return handshakeAccepted;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public double getMedianRttMs() {
        return clockSync.medianRttMs();
    }

    public double getMinRttMs() {
        return clockSync.minRttMs();
    }

    public S2cCombatSnapshot getLatestSnapshot() {
        return latestSnapshot;
    }

    public S2cDebugBladeState getLatestDebugBlade() {
        return latestDebugBlade;
    }

    public boolean hasRecentContactOverlay() {
        return latestContactClientTick >= 0L && (clientTick - latestContactClientTick) <= 12L;
    }

    public Vec3f getLatestContactOverlayPoint() {
        return new Vec3f(latestContactX, latestContactY, latestContactZ);
    }

    private static JointPoseSample evaluatePoseForEntry(
            PoseEntityEntry entry,
            MotionPhase phase,
            float clipTick,
            long serverTick
    ) {
        return JointPoseEvaluator.evaluate(
                entry.skeletonType(),
                entry.clipId(),
                phase,
                clipTick,
                serverTick,
                entry.wx(),
                entry.wy(),
                entry.wz(),
                entry.yaw(),
                entry.pitch(),
                entry.curveYaw(),
                entry.curvePitch(),
                new float[]{entry.pelvisQx(), entry.pelvisQy(), entry.pelvisQz(), entry.pelvisQw()},
                new float[]{entry.wristQx(), entry.wristQy(), entry.wristQz(), entry.wristQw()}
        );
    }

    public boolean isDebugOverlayEnabled() {
        return debugOverlayEnabled;
    }

    public void setDebugOverlayEnabled(boolean enabled) {
        this.debugOverlayEnabled = enabled;
    }

    public void toggleDebugOverlay() {
        this.debugOverlayEnabled = !this.debugOverlayEnabled;
    }

    private void stopPingScheduler() {
        ScheduledExecutorService exec = this.pingExecutor;
        this.pingExecutor = null;
        if (exec != null) {
            exec.shutdownNow();
        }
    }

    private void sendScheduledClockPing() {
        try {
            if (!connected || !handshakeAccepted) {
                return;
            }
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) {
                return;
            }
            ClientPacketListener conn = mc.getConnection();
            if (conn == null || !ClientPlayNetworking.canSend(CombatPayload.TYPE)) {
                return;
            }
            long nowNs = System.nanoTime();
            lastPingSentNs.set(nowNs);
            int seq = pingSeq.incrementAndGet();
            C2sClockPing ping = new C2sClockPing(
                    JointMotionSchema.SCHEMA_VERSION,
                    seq,
                    nowNs,
                    clientTick
            );
            Packet<?> packet = ClientPlayNetworking.createC2SPacket(new CombatPayload(CombatPacketCodec.encode(ping)));
            conn.send(packet);
        } catch (Throwable ignored) {
        }
    }

    private void sendClockPing() {
        if (!ClientPlayNetworking.canSend(CombatPayload.TYPE)) {
            return;
        }
        long nowNs = System.nanoTime();
        lastPingSentNs.set(nowNs);
        int seq = pingSeq.incrementAndGet();
        sendPacket(new C2sClockPing(
                JointMotionSchema.SCHEMA_VERSION,
                seq,
                nowNs,
                clientTick
        ));
    }

    private void sendPacket(CombatPacket packet) {
        if (!ClientPlayNetworking.canSend(CombatPayload.TYPE)) {
            return;
        }
        ClientPlayNetworking.send(new CombatPayload(CombatPacketCodec.encode(packet)));
    }

    private static void appendJsonl(Minecraft mc, String line) {
        if (mc == null || mc.gameDirectory == null) {
            return;
        }
        try {
            Path logDir = mc.gameDirectory.toPath().resolve("logs");
            Files.createDirectories(logDir);
            Path logFile = logDir.resolve("client-stage2.jsonl");
            Files.writeString(
                    logFile,
                    line + System.lineSeparator(),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND
            );
        } catch (IOException ignored) {
        }
    }
}
