package com.isekai.rpg.combat.sync;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sClockPing;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.CombatPacket;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cClockPong;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cHandshakeAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.LongConsumer;

/**
 * Pure-Java combat sync protocol handler (handshake, schema mismatch gate, clock pong,
 * input sequence dedup, tick-window validation) plus Paper PluginMessageListener adapter.
 */
public final class CombatMessengerService implements PluginMessageListener, Listener {

    public static final long MAX_BACK_TOLERANCE_TICKS = 4L;
    public static final long MAX_FORWARD_TOLERANCE_TICKS = 4L;

    public static final class SessionSyncState {
        private volatile boolean accepted;
        private volatile boolean mismatchRejected;
        private volatile String clientModVersion = "";
        private volatile String rejectReason = "";
        private volatile int lastProcessedSeq = -1;
        private volatile long lastClientTick = -1L;
        private volatile int lastRejectedReason = CombatChannelConstants.REJECT_NONE;
        private volatile int lastRejectedSeq = -1;
        private volatile long lastRejectedEpisodeGenId = -1L;
        private volatile long lastRejectedTick = -1L;
        private volatile long rejectedCount;
        private volatile long acceptedInputCount;

        public boolean isAccepted() {
            return accepted;
        }

        public boolean isMismatchRejected() {
            return mismatchRejected;
        }

        public String getClientModVersion() {
            return clientModVersion;
        }

        public String getRejectReason() {
            return rejectReason;
        }

        public int getLastProcessedSeq() {
            return lastProcessedSeq;
        }

        public long getLastClientTick() {
            return lastClientTick;
        }

        public int getLastRejectedReason() {
            return lastRejectedReason;
        }

        public int getLastRejectedSeq() {
            return lastRejectedSeq;
        }

        public long getLastRejectedEpisodeGenId() {
            return lastRejectedEpisodeGenId;
        }

        public long getLastRejectedTick() {
            return lastRejectedTick;
        }

        public long getRejectedCount() {
            return rejectedCount;
        }

        public long getAcceptedInputCount() {
            return acceptedInputCount;
        }
    }

    public static String rejectReasonName(int code) {
        return switch (code) {
            case CombatChannelConstants.REJECT_NONE -> "NONE";
            case CombatChannelConstants.REJECT_NOT_ACCEPTED -> "NOT_ACCEPTED";
            case CombatChannelConstants.REJECT_SCHEMA_MISMATCH -> "SCHEMA_MISMATCH";
            case CombatChannelConstants.REJECT_STALE_EPISODE -> "STALE_EPISODE";
            case CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ -> "DUPLICATE_OR_OLD_SEQ";
            case CombatChannelConstants.REJECT_LATE_TICK_WINDOW -> "LATE_TICK_WINDOW";
            case CombatChannelConstants.REJECT_EARLY_TICK_WINDOW -> "EARLY_TICK_WINDOW";
            case CombatChannelConstants.REJECT_NOT_COMBAT_MODE -> "NOT_COMBAT_MODE";
            case CombatChannelConstants.REJECT_STAGGERED -> "STAGGERED";
            case CombatChannelConstants.REJECT_NO_TARGET -> "NO_TARGET";
            case CombatChannelConstants.REJECT_OUT_OF_RANGE -> "OUT_OF_RANGE";
            case CombatChannelConstants.REJECT_NO_LOS -> "NO_LOS";
            default -> "REJECT_" + code;
        };
    }

    public record InputValidationResult(
            boolean accepted,
            int rejectReason,
            C2sInputFrame frame
    ) {
    }

    private final Map<UUID, SessionSyncState> sessions = new ConcurrentHashMap<>();
    private final AtomicLong currentServerTick = new AtomicLong(0L);
    private final AtomicLong currentEpisodeGenId = new AtomicLong(1L);

    private volatile Plugin plugin;
    private volatile BiConsumer<UUID, InputValidationResult> inputFrameHandler;
    private volatile BiConsumer<UUID, C2sHandshake> handshakeObserver;
    private volatile Consumer<UUID> disconnectObserver;
    private volatile BiFunction<UUID, C2sLockonQuery, S2cLockonResult> lockonQueryHandler;
    private volatile LongConsumer episodeResetObserver;
    private volatile BiConsumer<Player, C2sV1ToolAction> v1ToolActionHandler;
    private volatile BiConsumer<Player, C2sV1RequestState> v1RequestStateHandler;

    public void attachPlugin(Plugin plugin) {
        this.plugin = plugin;
    }

    public void setInputFrameHandler(BiConsumer<UUID, InputValidationResult> handler) {
        this.inputFrameHandler = handler;
    }

    public void setHandshakeObserver(BiConsumer<UUID, C2sHandshake> observer) {
        this.handshakeObserver = observer;
    }

    public void setDisconnectObserver(Consumer<UUID> observer) {
        this.disconnectObserver = observer;
    }

    public void setLockonQueryHandler(BiFunction<UUID, C2sLockonQuery, S2cLockonResult> handler) {
        this.lockonQueryHandler = handler;
    }

    public void setEpisodeResetObserver(LongConsumer observer) {
        this.episodeResetObserver = observer;
    }

    public void setV1ToolActionHandler(BiConsumer<Player, C2sV1ToolAction> handler) {
        this.v1ToolActionHandler = handler;
    }

    public void setV1RequestStateHandler(BiConsumer<Player, C2sV1RequestState> handler) {
        this.v1RequestStateHandler = handler;
    }

    public long getCurrentServerTick() {
        return currentServerTick.get();
    }

    public void setCurrentServerTick(long tick) {
        currentServerTick.set(Math.max(0L, tick));
    }

    public long advanceServerTick() {
        return currentServerTick.incrementAndGet();
    }

    public long getCurrentEpisodeGenId() {
        return currentEpisodeGenId.get();
    }

    public long incrementEpisodeGenId() {
        long next = currentEpisodeGenId.incrementAndGet();
        for (SessionSyncState state : sessions.values()) {
            state.lastProcessedSeq = -1;
            state.lastClientTick = -1L;
        }
        LongConsumer observer = this.episodeResetObserver;
        if (observer != null) {
            observer.accept(next);
        }
        return next;
    }

    public SessionSyncState getOrCreateSession(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        return sessions.computeIfAbsent(playerId, id -> new SessionSyncState());
    }

    public SessionSyncState getSession(UUID playerId) {
        return playerId == null ? null : sessions.get(playerId);
    }

    public void removeSession(UUID playerId) {
        if (playerId != null) {
            sessions.remove(playerId);
            Consumer<UUID> observer = this.disconnectObserver;
            if (observer != null) {
                observer.accept(playerId);
            }
        }
    }

    public boolean isCombatEligible(UUID playerId) {
        SessionSyncState state = sessions.get(playerId);
        return state != null && state.accepted && !state.mismatchRejected;
    }

    public S2cHandshakeAck handleHandshake(UUID playerId, C2sHandshake handshake) {
        SessionSyncState state = getOrCreateSession(playerId);
        state.clientModVersion = handshake.clientModVersion() != null ? handshake.clientModVersion() : "";

        boolean compatible = JointMotionSchema.isCompatible(
                handshake.schemaVersion(),
                handshake.jointLayoutHash()
        );
        if (compatible) {
            state.accepted = true;
            state.mismatchRejected = false;
            state.rejectReason = "";
            state.lastRejectedReason = CombatChannelConstants.REJECT_NONE;
        } else {
            state.accepted = false;
            state.mismatchRejected = true;
            state.rejectReason = String.format(
                    "SCHEMA_MISMATCH expected(v=%d,hash=%s) got(v=%d,hash=%s)",
                    JointMotionSchema.SCHEMA_VERSION,
                    Long.toHexString(JointMotionSchema.JOINT_LAYOUT_HASH),
                    handshake.schemaVersion(),
                    Long.toHexString(handshake.jointLayoutHash())
            );
            state.lastRejectedReason = CombatChannelConstants.REJECT_SCHEMA_MISMATCH;
            state.rejectedCount++;
        }

        BiConsumer<UUID, C2sHandshake> observer = this.handshakeObserver;
        if (observer != null) {
            observer.accept(playerId, handshake);
        }

        return new S2cHandshakeAck(
                JointMotionSchema.SCHEMA_VERSION,
                compatible,
                JointMotionSchema.JOINT_LAYOUT_HASH,
                CombatChannelConstants.SERVER_TICK_RATE,
                state.rejectReason
        );
    }

    public S2cClockPong handleClockPing(UUID playerId, C2sClockPing ping) {
        getOrCreateSession(playerId);
        return new S2cClockPong(
                JointMotionSchema.SCHEMA_VERSION,
                ping.pingSeq(),
                ping.clientMonoNanos(),
                currentServerTick.get(),
                System.nanoTime()
        );
    }

    public InputValidationResult validateInputFrame(UUID playerId, C2sInputFrame frame) {
        SessionSyncState state = getOrCreateSession(playerId);
        if (state.mismatchRejected) {
            return reject(state, frame, CombatChannelConstants.REJECT_SCHEMA_MISMATCH);
        }
        if (!state.accepted) {
            return reject(state, frame, CombatChannelConstants.REJECT_NOT_ACCEPTED);
        }
        if (frame.schemaVersion() != JointMotionSchema.SCHEMA_VERSION) {
            return reject(state, frame, CombatChannelConstants.REJECT_SCHEMA_MISMATCH);
        }
        if (frame.episodeGenId() != currentEpisodeGenId.get()) {
            return reject(state, frame, CombatChannelConstants.REJECT_STALE_EPISODE);
        }
        if (frame.seq() < 0) {
            return reject(state, frame, CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ);
        }
        boolean cleanWrap = (state.lastProcessedSeq == Integer.MAX_VALUE && frame.seq() >= 0 && frame.seq() <= 1024);
        if (!cleanWrap && frame.seq() <= state.lastProcessedSeq) {
            return reject(state, frame, CombatChannelConstants.REJECT_DUPLICATE_OR_OLD_SEQ);
        }

        long serverTick = currentServerTick.get();
        long estServerTick = frame.estServerTick();
        if (estServerTick < serverTick - MAX_BACK_TOLERANCE_TICKS) {
            return reject(state, frame, CombatChannelConstants.REJECT_LATE_TICK_WINDOW);
        }
        if (estServerTick > serverTick + MAX_FORWARD_TOLERANCE_TICKS) {
            return reject(state, frame, CombatChannelConstants.REJECT_EARLY_TICK_WINDOW);
        }

        state.lastProcessedSeq = frame.seq();
        state.lastClientTick = frame.clientTick();
        state.lastRejectedReason = CombatChannelConstants.REJECT_NONE;
        state.lastRejectedSeq = -1;
        state.lastRejectedEpisodeGenId = -1L;
        state.lastRejectedTick = -1L;
        state.acceptedInputCount++;
        return new InputValidationResult(true, CombatChannelConstants.REJECT_NONE, frame);
    }

    private InputValidationResult reject(SessionSyncState state, C2sInputFrame frame, int reason) {
        state.lastRejectedReason = reason;
        state.lastRejectedSeq = frame != null ? frame.seq() : -1;
        state.lastRejectedEpisodeGenId = frame != null ? frame.episodeGenId() : -1L;
        state.lastRejectedTick = currentServerTick.get();
        state.rejectedCount++;
        return new InputValidationResult(false, reason, frame);
    }

    public void sendPacket(Player player, CombatPacket packet) {
        Plugin active = this.plugin;
        if (active == null || !active.isEnabled() || player == null || !player.isOnline()) {
            return;
        }
        byte[] encoded = CombatPacketCodec.encode(packet);
        player.sendPluginMessage(active, CombatChannelConstants.CHANNEL_ID, encoded);
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CombatChannelConstants.CHANNEL_ID.equals(channel) || player == null || message == null) {
            return;
        }
        if (message.length > CombatChannelConstants.MAX_C2S_BYTES) {
            return;
        }
        CombatPacket packet;
        try {
            packet = CombatPacketCodec.decode(message);
        } catch (RuntimeException ex) {
            SessionSyncState st = getOrCreateSession(player.getUniqueId());
            st.accepted = false;
            st.mismatchRejected = true;
            st.rejectReason = "MALFORMED_PACKET: " + ex.getMessage();
            st.lastRejectedReason = CombatChannelConstants.REJECT_SCHEMA_MISMATCH;
            st.rejectedCount++;
            sendPacket(player, new S2cHandshakeAck(
                    JointMotionSchema.SCHEMA_VERSION,
                    false,
                    JointMotionSchema.JOINT_LAYOUT_HASH,
                    CombatChannelConstants.SERVER_TICK_RATE,
                    st.rejectReason
            ));
            return;
        }

        UUID playerId = player.getUniqueId();
        switch (packet) {
            case C2sHandshake hs -> {
                S2cHandshakeAck ack = handleHandshake(playerId, hs);
                sendPacket(player, ack);
            }
            case C2sClockPing ping -> {
                S2cClockPong pong = handleClockPing(playerId, ping);
                sendPacket(player, pong);
            }
            case C2sInputFrame frame -> {
                InputValidationResult res = validateInputFrame(playerId, frame);
                BiConsumer<UUID, InputValidationResult> handler = this.inputFrameHandler;
                if (handler != null) {
                    handler.accept(playerId, res);
                }
            }
            case C2sLockonQuery query -> {
                BiFunction<UUID, C2sLockonQuery, S2cLockonResult> handler = this.lockonQueryHandler;
                if (handler != null) {
                    S2cLockonResult result = handler.apply(playerId, query);
                    if (result != null) {
                        sendPacket(player, result);
                    }
                } else {
                    sendPacket(player, new S2cLockonResult(
                            JointMotionSchema.SCHEMA_VERSION,
                            query.querySeq(),
                            currentEpisodeGenId.get(),
                            null,
                            false,
                            0,
                            0f,
                            0f,
                            0f,
                            isCombatEligible(playerId)
                                    ? CombatChannelConstants.REJECT_NO_TARGET
                                    : CombatChannelConstants.REJECT_NOT_ACCEPTED
                    ));
                }
            }
            case C2sV1ToolAction v1Act -> {
                BiConsumer<Player, C2sV1ToolAction> handler = this.v1ToolActionHandler;
                if (handler != null) {
                    handler.accept(player, v1Act);
                } else {
                    sendPacket(player, new S2cV1ToolAck(
                            JointMotionSchema.SCHEMA_VERSION,
                            v1Act.requestId(),
                            currentEpisodeGenId.get(),
                            false,
                            "V1_TOOLS_DISABLED_ON_V2",
                            "V1 combat tools are not active on this server."
                    ));
                }
            }
            case C2sV1RequestState v1Req -> {
                BiConsumer<Player, C2sV1RequestState> handler = this.v1RequestStateHandler;
                if (handler != null) {
                    handler.accept(player, v1Req);
                } else {
                    sendPacket(player, new S2cV1ToolAck(
                            JointMotionSchema.SCHEMA_VERSION,
                            0L,
                            currentEpisodeGenId.get(),
                            false,
                            "V1_TOOLS_DISABLED_ON_V2",
                            "V1 combat tools are not active on this server."
                    ));
                }
            }
            default -> {
                // Ignore S2C packets if spoofed C2S
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        removeSession(event.getPlayer().getUniqueId());
    }
}
