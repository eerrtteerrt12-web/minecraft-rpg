package com.isekai.combat.shared.protocol;

import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Pure-Java big-endian ByteBuffer codec for isekai:combat_v1.
 * Used identically by Paper Messenger, Fabric CustomPacketPayload, and unit/E2E harnesses.
 */
public final class CombatPacketCodec {

    public sealed interface CombatPacket permits
            C2sHandshake,
            C2sClockPing,
            C2sInputFrame,
            C2sLockonQuery,
            C2sV1ToolAction,
            C2sV1RequestState,
            S2cHandshakeAck,
            S2cClockPong,
            S2cCombatSnapshot,
            S2cPoseStream,
            S2cDebugBladeState,
            S2cTelegraphEvent,
            S2cPvpInsightSnapshot,
            S2cCombatVfxEvent,
            S2cLockonResult,
            S2cV1ToolAck,
            S2cV1TrialState,
            S2cV1JudgmentLogBatch {
        int packetType();
        int schemaVersion();
    }

    public record C2sHandshake(
            int schemaVersion,
            String clientModVersion,
            long jointLayoutHash
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_HANDSHAKE;
        }
    }

    public record C2sClockPing(
            int schemaVersion,
            int pingSeq,
            long clientMonoNanos,
            long clientTick
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_CLOCK_PING;
        }
    }

    public record C2sInputFrame(
            int schemaVersion,
            int seq,
            long clientTick,
            long estServerTick,
            long episodeGenId,
            int moveMask,
            int dashDir,
            int jumpHoldTicks,
            int speedGearCmd,
            int powerGearCmd,
            int attackAction,
            float mouseDeltaYaw,
            float mouseDeltaPitch,
            int skillGestureDir,
            int flags,
            int reboundMeta
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_INPUT_FRAME;
        }
    }

    public record S2cHandshakeAck(
            int schemaVersion,
            boolean accepted,
            long serverLayoutHash,
            int serverTickRate,
            String rejectReason
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_HANDSHAKE_ACK;
        }
    }

    public record S2cClockPong(
            int schemaVersion,
            int pingSeq,
            long clientMonoNanos,
            long serverTick,
            long serverMonoNanos
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_CLOCK_PONG;
        }
    }

    public record S2cCombatSnapshot(
            int schemaVersion,
            long serverTick,
            int lastSeq,
            long episodeGenId,
            int flags,
            float stamina,
            float maxStamina,
            int speedGear,
            int powerGear,
            int bufSpeedGear,
            int bufPowerGear,
            int bufRemTicks,
            float defense,
            float maxDefense,
            float hp,
            float maxHp,
            float stagger,
            float staggerThresh,
            float engagementAgi,
            float ctrlEffective
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_COMBAT_SNAPSHOT;
        }
    }

    public record PoseEntityEntry(
            UUID entityUuid,
            SkeletonType skeletonType,
            String clipId,
            float clipTick,
            MotionPhase phase,
            double wx,
            double wy,
            double wz,
            float yaw,
            float pitch,
            float curveYaw,
            float curvePitch,
            int flags,
            int vitalMask,
            float wristQx,
            float wristQy,
            float wristQz,
            float wristQw,
            float pelvisQx,
            float pelvisQy,
            float pelvisQz,
            float pelvisQw
    ) {
    }

    public record S2cPoseStream(
            int schemaVersion,
            long serverTick,
            List<PoseEntityEntry> entries
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_POSE_STREAM;
        }
    }

    public record S2cDebugBladeState(
            int schemaVersion,
            long serverTick,
            long attackId,
            int hitSeq,
            UUID targetUuid,
            float baseX,
            float baseY,
            float baseZ,
            float tipX,
            float tipY,
            float tipZ,
            float prevTipX,
            float prevTipY,
            float prevTipZ,
            boolean contactOccurred,
            float contactX,
            float contactY,
            float contactZ,
            long confirmedAtTick,
            int rejectedReason
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_DEBUG_BLADE_STATE;
        }
    }

    public record C2sLockonQuery(
            int schemaVersion,
            int querySeq,
            long episodeGenId,
            UUID targetUuid,
            float lookYaw,
            float lookPitch,
            float maxRange
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_LOCKON_QUERY;
        }
    }

    public record S2cTelegraphEvent(
            int schemaVersion,
            long telegraphId,
            long episodeGenId,
            String patternId,
            int shapeType,
            float originX,
            float originY,
            float originZ,
            float facingYaw,
            float reach,
            float width,
            float arcDeg,
            long prepStartTick,
            long observerVisibleStartTick,
            long activeTick,
            int totalPrepTicks,
            int parryInfoLevel,
            int parryTierRequired,
            boolean parryable,
            int vitalMask,
            boolean cancelled
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_TELEGRAPH_EVENT;
        }
    }

    public record S2cPvpInsightSnapshot(
            int schemaVersion,
            long serverTick,
            long episodeGenId,
            UUID targetUuid,
            int insightStage,
            float hpRatio,
            int hpBand,
            int agiGrade,
            int strGrade,
            String preparingSkillId,
            long circleId,
            int circleState,
            float circleCenterX,
            float circleCenterY,
            float circleCenterZ,
            float circleRadius
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_PVP_INSIGHT_SNAPSHOT;
        }
    }

    public record S2cCombatVfxEvent(
            int schemaVersion,
            long serverTick,
            long episodeGenId,
            int eventType,
            float posX,
            float posY,
            float posZ,
            float dirX,
            float dirY,
            float dirZ,
            float intensity,
            int hitstopTicks,
            UUID targetUuid
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_COMBAT_VFX_EVENT;
        }
    }

    public record S2cLockonResult(
            int schemaVersion,
            int querySeq,
            long episodeGenId,
            UUID targetUuid,
            boolean accepted,
            int cameraReturnTicks,
            float targetX,
            float targetY,
            float targetZ,
            int rejectReason
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_LOCKON_RESULT;
        }
    }

    public record C2sV1ToolAction(
            int schemaVersion,
            long requestId,
            String actionId,
            UUID targetId,
            String key,
            double numericValue,
            String stringValue,
            boolean boolValue
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_V1_TOOL_ACTION;
        }
    }

    public record C2sV1RequestState(
            int schemaVersion,
            long sinceLogSeq,
            int maxLogEntries,
            UUID targetId
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_C2S_V1_REQUEST_STATE;
        }
    }

    public record S2cV1ToolAck(
            int schemaVersion,
            long requestId,
            long episodeGenId,
            boolean ok,
            String errorCode,
            String detail
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_V1_TOOL_ACK;
        }
    }

    public record S2cV1TrialState(
            int schemaVersion,
            long episodeGenId,
            boolean v1ToolsEnabled,
            boolean authorized,
            String activeMode,
            String jobClassId,
            int level,
            long xp,
            long xpForNext,
            String activePresetId,
            UUID targetHumanoidId,
            int activeHumanoidCount,
            boolean golemAlive,
            List<Double> selfRawStats,
            List<Double> selfEffStats,
            double selfEngagementAgi,
            double selfDerivedControl,
            double selfEffControl,
            boolean selfControlOverridden,
            boolean chogosokUnlocked,
            double chogosokThreshold,
            List<Double> humanoidStats,
            double humanoidEngagementAgi,
            double humanoidControl,
            String golemLockedPatternId,
            int golemHeavyParryOverride,
            int golemPowerGearOverride,
            boolean golemWeaponed,
            boolean golemBaseDodgeAi,
            boolean golemAutoAttack,
            boolean golemExtendedBounds,
            String golemEvadeBias,
            double golemMaxDefense,
            double golemShellHardness,
            double golemStaggerThreshold,
            double golemStaggerResistance,
            int golemExposedVitalMask,
            List<Double> golemStats,
            int circleId,
            int circleState,
            String statusDetail
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_V1_TRIAL_STATE;
        }
    }

    public record JudgmentLogWireEntry(
            long entryId,
            long episodeGenId,
            String presetId,
            long serverTick,
            String eventKind,
            UUID actorId,
            UUID targetId,
            String inputPhase,
            String hitLocation,
            boolean vitalHit,
            String clashType,
            boolean crossCounterUsed,
            double defensePre,
            double defensePost,
            double hpPre,
            double hpPost,
            boolean staggerCancelled,
            String dodgeResult,
            long circleId,
            int circleState,
            double actorEffAgi,
            double actorEffCtrl,
            String detail
    ) {
    }

    public record S2cV1JudgmentLogBatch(
            int schemaVersion,
            long episodeGenId,
            boolean cleared,
            int totalServerCount,
            List<JudgmentLogWireEntry> entries
    ) implements CombatPacket {
        @Override
        public int packetType() {
            return CombatChannelConstants.PKT_S2C_V1_JUDGMENT_LOG_BATCH;
        }
    }

    private CombatPacketCodec() {
    }

    public static byte[] encode(CombatPacket packet) {
        if (packet == null) {
            throw new IllegalArgumentException("packet must not be null");
        }
        DynamicWriter buf = new DynamicWriter(1024);
        buf.putByte((byte) (packet.packetType() & 0xFF));
        buf.putInt(packet.schemaVersion());

        switch (packet) {
            case C2sHandshake p -> {
                buf.putUtf8(p.clientModVersion());
                buf.putLong(p.jointLayoutHash());
            }
            case C2sClockPing p -> {
                buf.putInt(p.pingSeq());
                buf.putLong(p.clientMonoNanos());
                buf.putLong(p.clientTick());
            }
            case C2sInputFrame p -> {
                buf.putInt(p.seq());
                buf.putLong(p.clientTick());
                buf.putLong(p.estServerTick());
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.moveMask() & 0xFF));
                buf.putByte((byte) (p.dashDir() & 0xFF));
                buf.putByte((byte) (p.jumpHoldTicks() & 0xFF));
                buf.putByte((byte) p.speedGearCmd());
                buf.putByte((byte) p.powerGearCmd());
                buf.putByte((byte) (p.attackAction() & 0xFF));
                buf.putFloat(p.mouseDeltaYaw());
                buf.putFloat(p.mouseDeltaPitch());
                buf.putByte((byte) (p.skillGestureDir() & 0xFF));
                buf.putByte((byte) (p.flags() & 0xFF));
                buf.putShort((short) (p.reboundMeta() & 0xFFFF));
            }
            case C2sLockonQuery p -> {
                buf.putInt(p.querySeq());
                buf.putLong(p.episodeGenId());
                putUuid(buf, p.targetUuid());
                buf.putFloat(p.lookYaw());
                buf.putFloat(p.lookPitch());
                buf.putFloat(p.maxRange());
            }
            case S2cHandshakeAck p -> {
                buf.putByte((byte) (p.accepted() ? 1 : 0));
                buf.putLong(p.serverLayoutHash());
                buf.putByte((byte) (p.serverTickRate() & 0xFF));
                buf.putUtf8(p.rejectReason());
            }
            case S2cClockPong p -> {
                buf.putInt(p.pingSeq());
                buf.putLong(p.clientMonoNanos());
                buf.putLong(p.serverTick());
                buf.putLong(p.serverMonoNanos());
            }
            case S2cCombatSnapshot p -> {
                buf.putLong(p.serverTick());
                buf.putInt(p.lastSeq());
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.flags() & 0xFF));
                buf.putFloat(p.stamina());
                buf.putFloat(p.maxStamina());
                buf.putByte((byte) (p.speedGear() & 0xFF));
                buf.putByte((byte) (p.powerGear() & 0xFF));
                buf.putByte((byte) p.bufSpeedGear());
                buf.putByte((byte) p.bufPowerGear());
                buf.putByte((byte) (p.bufRemTicks() & 0xFF));
                buf.putFloat(p.defense());
                buf.putFloat(p.maxDefense());
                buf.putFloat(p.hp());
                buf.putFloat(p.maxHp());
                buf.putFloat(p.stagger());
                buf.putFloat(p.staggerThresh());
                buf.putFloat(p.engagementAgi());
                buf.putFloat(p.ctrlEffective());
            }
            case S2cPoseStream p -> {
                buf.putLong(p.serverTick());
                List<PoseEntityEntry> entries = p.entries();
                if (entries == null) {
                    throw new IllegalArgumentException("S2cPoseStream entries must not be null");
                }
                if (entries.size() > 255) {
                    throw new IllegalArgumentException("S2cPoseStream entries size exceeds 255: " + entries.size());
                }
                buf.putByte((byte) (entries.size() & 0xFF));
                for (PoseEntityEntry e : entries) {
                    putUuid(buf, e.entityUuid());
                    buf.putByte((byte) (e.skeletonType().wireId() & 0xFF));
                    buf.putUtf8(e.clipId());
                    buf.putFloat(e.clipTick());
                    buf.putByte((byte) (e.phase().wireId() & 0xFF));
                    buf.putDouble(e.wx());
                    buf.putDouble(e.wy());
                    buf.putDouble(e.wz());
                    buf.putFloat(e.yaw());
                    buf.putFloat(e.pitch());
                    buf.putFloat(e.curveYaw());
                    buf.putFloat(e.curvePitch());
                    buf.putByte((byte) (e.flags() & 0xFF));
                    buf.putByte((byte) (e.vitalMask() & 0xFF));
                    buf.putFloat(e.wristQx());
                    buf.putFloat(e.wristQy());
                    buf.putFloat(e.wristQz());
                    buf.putFloat(e.wristQw());
                    buf.putFloat(e.pelvisQx());
                    buf.putFloat(e.pelvisQy());
                    buf.putFloat(e.pelvisQz());
                    buf.putFloat(e.pelvisQw());
                }
            }
            case S2cDebugBladeState p -> {
                buf.putLong(p.serverTick());
                buf.putLong(p.attackId());
                buf.putShort((short) p.hitSeq());
                putUuid(buf, p.targetUuid());
                buf.putFloat(p.baseX());
                buf.putFloat(p.baseY());
                buf.putFloat(p.baseZ());
                buf.putFloat(p.tipX());
                buf.putFloat(p.tipY());
                buf.putFloat(p.tipZ());
                buf.putFloat(p.prevTipX());
                buf.putFloat(p.prevTipY());
                buf.putFloat(p.prevTipZ());
                buf.putByte((byte) (p.contactOccurred() ? 1 : 0));
                buf.putFloat(p.contactX());
                buf.putFloat(p.contactY());
                buf.putFloat(p.contactZ());
                buf.putLong(p.confirmedAtTick());
                buf.putByte((byte) (p.rejectedReason() & 0xFF));
            }
            case S2cTelegraphEvent p -> {
                buf.putLong(p.telegraphId());
                buf.putLong(p.episodeGenId());
                buf.putUtf8(p.patternId());
                buf.putByte((byte) (p.shapeType() & 0xFF));
                buf.putFloat(p.originX());
                buf.putFloat(p.originY());
                buf.putFloat(p.originZ());
                buf.putFloat(p.facingYaw());
                buf.putFloat(p.reach());
                buf.putFloat(p.width());
                buf.putFloat(p.arcDeg());
                buf.putLong(p.prepStartTick());
                buf.putLong(p.observerVisibleStartTick());
                buf.putLong(p.activeTick());
                buf.putShort((short) p.totalPrepTicks());
                buf.putByte((byte) (p.parryInfoLevel() & 0xFF));
                buf.putByte((byte) p.parryTierRequired());
                buf.putByte((byte) (p.parryable() ? 1 : 0));
                buf.putByte((byte) (p.vitalMask() & 0xFF));
                buf.putByte((byte) (p.cancelled() ? 1 : 0));
            }
            case S2cPvpInsightSnapshot p -> {
                buf.putLong(p.serverTick());
                buf.putLong(p.episodeGenId());
                putUuid(buf, p.targetUuid());
                buf.putByte((byte) (p.insightStage() & 0xFF));
                buf.putFloat(p.hpRatio());
                buf.putByte((byte) (p.hpBand() & 0xFF));
                buf.putShort((short) p.agiGrade());
                buf.putShort((short) p.strGrade());
                buf.putUtf8(p.preparingSkillId());
                buf.putLong(p.circleId());
                buf.putByte((byte) (p.circleState() & 0xFF));
                buf.putFloat(p.circleCenterX());
                buf.putFloat(p.circleCenterY());
                buf.putFloat(p.circleCenterZ());
                buf.putFloat(p.circleRadius());
            }
            case S2cCombatVfxEvent p -> {
                buf.putLong(p.serverTick());
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.eventType() & 0xFF));
                buf.putFloat(p.posX());
                buf.putFloat(p.posY());
                buf.putFloat(p.posZ());
                buf.putFloat(p.dirX());
                buf.putFloat(p.dirY());
                buf.putFloat(p.dirZ());
                buf.putFloat(p.intensity());
                buf.putShort((short) p.hitstopTicks());
                putUuid(buf, p.targetUuid());
            }
            case S2cLockonResult p -> {
                buf.putInt(p.querySeq());
                buf.putLong(p.episodeGenId());
                putUuid(buf, p.targetUuid());
                buf.putByte((byte) (p.accepted() ? 1 : 0));
                buf.putShort((short) p.cameraReturnTicks());
                buf.putFloat(p.targetX());
                buf.putFloat(p.targetY());
                buf.putFloat(p.targetZ());
                buf.putByte((byte) (p.rejectReason() & 0xFF));
            }
            case C2sV1ToolAction p -> {
                buf.putLong(p.requestId());
                buf.putUtf8(p.actionId());
                putUuid(buf, p.targetId());
                buf.putUtf8(p.key());
                buf.putDouble(p.numericValue());
                buf.putUtf8(p.stringValue());
                buf.putByte((byte) (p.boolValue() ? 1 : 0));
            }
            case C2sV1RequestState p -> {
                buf.putLong(p.sinceLogSeq());
                buf.putInt(p.maxLogEntries());
                putUuid(buf, p.targetId());
            }
            case S2cV1ToolAck p -> {
                buf.putLong(p.requestId());
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.ok() ? 1 : 0));
                buf.putUtf8(p.errorCode());
                buf.putUtf8(p.detail());
            }
            case S2cV1TrialState p -> {
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.v1ToolsEnabled() ? 1 : 0));
                buf.putByte((byte) (p.authorized() ? 1 : 0));
                buf.putUtf8(p.activeMode());
                buf.putUtf8(p.jobClassId());
                buf.putInt(p.level());
                buf.putLong(p.xp());
                buf.putLong(p.xpForNext());
                buf.putUtf8(p.activePresetId());
                putUuid(buf, p.targetHumanoidId());
                buf.putInt(p.activeHumanoidCount());
                buf.putByte((byte) (p.golemAlive() ? 1 : 0));
                putFixedDoubleList(buf, p.selfRawStats(), 8);
                putFixedDoubleList(buf, p.selfEffStats(), 8);
                buf.putDouble(p.selfEngagementAgi());
                buf.putDouble(p.selfDerivedControl());
                buf.putDouble(p.selfEffControl());
                buf.putByte((byte) (p.selfControlOverridden() ? 1 : 0));
                buf.putByte((byte) (p.chogosokUnlocked() ? 1 : 0));
                buf.putDouble(p.chogosokThreshold());
                putFixedDoubleList(buf, p.humanoidStats(), 8);
                buf.putDouble(p.humanoidEngagementAgi());
                buf.putDouble(p.humanoidControl());
                buf.putUtf8(p.golemLockedPatternId());
                buf.putInt(p.golemHeavyParryOverride());
                buf.putInt(p.golemPowerGearOverride());
                buf.putByte((byte) (p.golemWeaponed() ? 1 : 0));
                buf.putByte((byte) (p.golemBaseDodgeAi() ? 1 : 0));
                buf.putByte((byte) (p.golemAutoAttack() ? 1 : 0));
                buf.putByte((byte) (p.golemExtendedBounds() ? 1 : 0));
                buf.putUtf8(p.golemEvadeBias());
                buf.putDouble(p.golemMaxDefense());
                buf.putDouble(p.golemShellHardness());
                buf.putDouble(p.golemStaggerThreshold());
                buf.putDouble(p.golemStaggerResistance());
                buf.putInt(p.golemExposedVitalMask());
                putFixedDoubleList(buf, p.golemStats(), 7);
                buf.putInt(p.circleId());
                buf.putInt(p.circleState());
                buf.putUtf8(p.statusDetail());
            }
            case S2cV1JudgmentLogBatch p -> {
                List<JudgmentLogWireEntry> entries = p.entries();
                if (entries == null) {
                    throw new IllegalArgumentException("S2cV1JudgmentLogBatch entries must not be null");
                }
                if (entries.size() > CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES) {
                    throw new IllegalArgumentException("S2cV1JudgmentLogBatch entries exceed "
                            + CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES + ": " + entries.size());
                }
                buf.putLong(p.episodeGenId());
                buf.putByte((byte) (p.cleared() ? 1 : 0));
                buf.putInt(p.totalServerCount());
                buf.putByte((byte) (entries.size() & 0xFF));
                for (JudgmentLogWireEntry e : entries) {
                    buf.putLong(e.entryId());
                    buf.putLong(e.episodeGenId());
                    buf.putUtf8(e.presetId());
                    buf.putLong(e.serverTick());
                    buf.putUtf8(e.eventKind());
                    putUuid(buf, e.actorId());
                    putUuid(buf, e.targetId());
                    buf.putUtf8(e.inputPhase());
                    buf.putUtf8(e.hitLocation());
                    buf.putByte((byte) (e.vitalHit() ? 1 : 0));
                    buf.putUtf8(e.clashType());
                    buf.putByte((byte) (e.crossCounterUsed() ? 1 : 0));
                    buf.putDouble(e.defensePre());
                    buf.putDouble(e.defensePost());
                    buf.putDouble(e.hpPre());
                    buf.putDouble(e.hpPost());
                    buf.putByte((byte) (e.staggerCancelled() ? 1 : 0));
                    buf.putUtf8(e.dodgeResult());
                    buf.putLong(e.circleId());
                    buf.putInt(e.circleState());
                    buf.putDouble(e.actorEffAgi());
                    buf.putDouble(e.actorEffCtrl());
                    buf.putUtf8(e.detail());
                }
            }
        }

        return buf.toByteArray();
    }

    public static CombatPacket decode(byte[] raw) {
        if (raw == null || raw.length < 5) {
            throw new IllegalArgumentException("Packet too short: " + (raw == null ? 0 : raw.length));
        }
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int type = buf.get() & 0xFF;
        int schemaVersion = buf.getInt();

        CombatPacket decoded;
        try {
            decoded = switch (type) {
                case CombatChannelConstants.PKT_C2S_HANDSHAKE -> new C2sHandshake(
                        schemaVersion,
                        getUtf8(buf),
                        buf.getLong()
                );
                case CombatChannelConstants.PKT_C2S_CLOCK_PING -> new C2sClockPing(
                        schemaVersion,
                        buf.getInt(),
                        buf.getLong(),
                        buf.getLong()
                );
                case CombatChannelConstants.PKT_C2S_INPUT_FRAME -> new C2sInputFrame(
                        schemaVersion,
                        buf.getInt(),
                        buf.getLong(),
                        buf.getLong(),
                        buf.getLong(),
                        buf.get() & 0xFF,
                        buf.get() & 0xFF,
                        buf.get() & 0xFF,
                        buf.get(),
                        buf.get(),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.get() & 0xFF,
                        buf.get() & 0xFF,
                        buf.getShort() & 0xFFFF
                );
                case CombatChannelConstants.PKT_C2S_LOCKON_QUERY -> new C2sLockonQuery(
                        schemaVersion,
                        buf.getInt(),
                        buf.getLong(),
                        getUuidNullable(buf),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat()
                );
                case CombatChannelConstants.PKT_S2C_HANDSHAKE_ACK -> new S2cHandshakeAck(
                        schemaVersion,
                        buf.get() != 0,
                        buf.getLong(),
                        buf.get() & 0xFF,
                        getUtf8(buf)
                );
                case CombatChannelConstants.PKT_S2C_CLOCK_PONG -> new S2cClockPong(
                        schemaVersion,
                        buf.getInt(),
                        buf.getLong(),
                        buf.getLong(),
                        buf.getLong()
                );
                case CombatChannelConstants.PKT_S2C_COMBAT_SNAPSHOT -> new S2cCombatSnapshot(
                        schemaVersion,
                        buf.getLong(),
                        buf.getInt(),
                        buf.getLong(),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.get() & 0xFF,
                        buf.get() & 0xFF,
                        buf.get(),
                        buf.get(),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat()
                );
                case CombatChannelConstants.PKT_S2C_POSE_STREAM -> {
                    long serverTick = buf.getLong();
                    int count = buf.get() & 0xFF;
                    List<PoseEntityEntry> list = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        UUID uuid = new UUID(buf.getLong(), buf.getLong());
                        SkeletonType skel = SkeletonType.fromWireId(buf.get() & 0xFF);
                        String clipId = getUtf8(buf);
                        float clipTick = buf.getFloat();
                        MotionPhase phase = MotionPhase.fromWireId(buf.get() & 0xFF);
                        double wx = buf.getDouble();
                        double wy = buf.getDouble();
                        double wz = buf.getDouble();
                        float yaw = buf.getFloat();
                        float pitch = buf.getFloat();
                        float curveYaw = buf.getFloat();
                        float curvePitch = buf.getFloat();
                        int flags = buf.get() & 0xFF;
                        int vitalMask = buf.get() & 0xFF;
                        float wqx = buf.getFloat();
                        float wqy = buf.getFloat();
                        float wqz = buf.getFloat();
                        float wqw = buf.getFloat();
                        float pqx = buf.getFloat();
                        float pqy = buf.getFloat();
                        float pqz = buf.getFloat();
                        float pqw = buf.getFloat();
                        list.add(new PoseEntityEntry(
                                uuid, skel, clipId, clipTick, phase,
                                wx, wy, wz, yaw, pitch, curveYaw, curvePitch,
                                flags, vitalMask,
                                wqx, wqy, wqz, wqw,
                                pqx, pqy, pqz, pqw
                        ));
                    }
                    yield new S2cPoseStream(schemaVersion, serverTick, List.copyOf(list));
                }
                case CombatChannelConstants.PKT_S2C_DEBUG_BLADE_STATE -> {
                    long serverTick = buf.getLong();
                    long attackId = buf.getLong();
                    int hitSeq = buf.getShort();
                    UUID targetUuid = getUuidNullable(buf);
                    yield new S2cDebugBladeState(
                            schemaVersion,
                            serverTick,
                            attackId,
                            hitSeq,
                            targetUuid,
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.get() != 0,
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getFloat(),
                            buf.getLong(),
                            buf.get() & 0xFF
                    );
                }
                case CombatChannelConstants.PKT_S2C_TELEGRAPH_EVENT -> new S2cTelegraphEvent(
                        schemaVersion,
                        buf.getLong(),
                        buf.getLong(),
                        getUtf8(buf),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getLong(),
                        buf.getLong(),
                        buf.getLong(),
                        buf.getShort() & 0xFFFF,
                        buf.get() & 0xFF,
                        buf.get(),
                        buf.get() != 0,
                        buf.get() & 0xFF,
                        buf.get() != 0
                );
                case CombatChannelConstants.PKT_S2C_PVP_INSIGHT_SNAPSHOT -> new S2cPvpInsightSnapshot(
                        schemaVersion,
                        buf.getLong(),
                        buf.getLong(),
                        getUuidNullable(buf),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.get() & 0xFF,
                        buf.getShort(),
                        buf.getShort(),
                        getUtf8(buf),
                        buf.getLong(),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat()
                );
                case CombatChannelConstants.PKT_S2C_COMBAT_VFX_EVENT -> new S2cCombatVfxEvent(
                        schemaVersion,
                        buf.getLong(),
                        buf.getLong(),
                        buf.get() & 0xFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getShort(),
                        getUuidNullable(buf)
                );
                case CombatChannelConstants.PKT_S2C_LOCKON_RESULT -> new S2cLockonResult(
                        schemaVersion,
                        buf.getInt(),
                        buf.getLong(),
                        getUuidNullable(buf),
                        buf.get() != 0,
                        buf.getShort() & 0xFFFF,
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.getFloat(),
                        buf.get() & 0xFF
                );
                case CombatChannelConstants.PKT_C2S_V1_TOOL_ACTION -> new C2sV1ToolAction(
                        schemaVersion,
                        buf.getLong(),
                        getUtf8(buf),
                        getUuidNullable(buf),
                        getUtf8(buf),
                        buf.getDouble(),
                        getUtf8(buf),
                        buf.get() != 0
                );
                case CombatChannelConstants.PKT_C2S_V1_REQUEST_STATE -> new C2sV1RequestState(
                        schemaVersion,
                        buf.getLong(),
                        buf.getInt(),
                        getUuidNullable(buf)
                );
                case CombatChannelConstants.PKT_S2C_V1_TOOL_ACK -> new S2cV1ToolAck(
                        schemaVersion,
                        buf.getLong(),
                        buf.getLong(),
                        buf.get() != 0,
                        getUtf8(buf),
                        getUtf8(buf)
                );
                case CombatChannelConstants.PKT_S2C_V1_TRIAL_STATE -> new S2cV1TrialState(
                        schemaVersion,
                        buf.getLong(),
                        buf.get() != 0,
                        buf.get() != 0,
                        getUtf8(buf),
                        getUtf8(buf),
                        buf.getInt(),
                        buf.getLong(),
                        buf.getLong(),
                        getUtf8(buf),
                        getUuidNullable(buf),
                        buf.getInt(),
                        buf.get() != 0,
                        getFixedDoubleList(buf, 8),
                        getFixedDoubleList(buf, 8),
                        buf.getDouble(),
                        buf.getDouble(),
                        buf.getDouble(),
                        buf.get() != 0,
                        buf.get() != 0,
                        buf.getDouble(),
                        getFixedDoubleList(buf, 8),
                        buf.getDouble(),
                        buf.getDouble(),
                        getUtf8(buf),
                        buf.getInt(),
                        buf.getInt(),
                        buf.get() != 0,
                        buf.get() != 0,
                        buf.get() != 0,
                        buf.get() != 0,
                        getUtf8(buf),
                        buf.getDouble(),
                        buf.getDouble(),
                        buf.getDouble(),
                        buf.getDouble(),
                        buf.getInt(),
                        getFixedDoubleList(buf, 7),
                        buf.getInt(),
                        buf.getInt(),
                        getUtf8(buf)
                );
                case CombatChannelConstants.PKT_S2C_V1_JUDGMENT_LOG_BATCH -> {
                    long epGen = buf.getLong();
                    boolean cleared = buf.get() != 0;
                    int totalServerCount = buf.getInt();
                    int count = buf.get() & 0xFF;
                    if (count > CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES) {
                        throw new IllegalArgumentException("JudgmentLogBatch count exceeds "
                                + CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES + ": " + count);
                    }
                    List<JudgmentLogWireEntry> list = new ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        list.add(new JudgmentLogWireEntry(
                                buf.getLong(),
                                buf.getLong(),
                                getUtf8(buf),
                                buf.getLong(),
                                getUtf8(buf),
                                getUuidNullable(buf),
                                getUuidNullable(buf),
                                getUtf8(buf),
                                getUtf8(buf),
                                buf.get() != 0,
                                getUtf8(buf),
                                buf.get() != 0,
                                buf.getDouble(),
                                buf.getDouble(),
                                buf.getDouble(),
                                buf.getDouble(),
                                buf.get() != 0,
                                getUtf8(buf),
                                buf.getLong(),
                                buf.getInt(),
                                buf.getDouble(),
                                buf.getDouble(),
                                getUtf8(buf)
                        ));
                    }
                    yield new S2cV1JudgmentLogBatch(schemaVersion, epGen, cleared, totalServerCount, List.copyOf(list));
                }
                default -> throw new IllegalArgumentException("Unknown packetType: 0x" + Integer.toHexString(type));
            };
        } catch (BufferUnderflowException ex) {
            throw new IllegalArgumentException("Truncated packet 0x" + Integer.toHexString(type), ex);
        }
        if (buf.hasRemaining()) {
            throw new IllegalArgumentException(
                    "Trailing unread bytes in packet 0x" + Integer.toHexString(type) + ": " + buf.remaining()
            );
        }
        return decoded;
    }

    private static void putUuid(DynamicWriter buf, UUID uuid) {
        UUID t = uuid != null ? uuid : new UUID(0L, 0L);
        buf.putLong(t.getMostSignificantBits());
        buf.putLong(t.getLeastSignificantBits());
    }

    private static UUID getUuidNullable(ByteBuffer buf) {
        long msb = buf.getLong();
        long lsb = buf.getLong();
        return (msb == 0L && lsb == 0L) ? null : new UUID(msb, lsb);
    }

    private static String getUtf8(ByteBuffer buf) {
        int len = buf.getShort() & 0xFFFF;
        if (len > buf.remaining()) {
            throw new IllegalArgumentException("UTF8 length exceeds remaining bytes: " + len + " > " + buf.remaining());
        }
        byte[] bytes = new byte[len];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static void putFixedDoubleList(DynamicWriter buf, List<Double> values, int expectedLen) {
        for (int i = 0; i < expectedLen; i++) {
            double v = (values != null && i < values.size() && values.get(i) != null) ? values.get(i) : 0.0;
            buf.putDouble(v);
        }
    }

    private static List<Double> getFixedDoubleList(ByteBuffer buf, int expectedLen) {
        List<Double> out = new ArrayList<>(expectedLen);
        for (int i = 0; i < expectedLen; i++) {
            out.add(buf.getDouble());
        }
        return List.copyOf(out);
    }

    private static final class DynamicWriter {
        private ByteBuffer buf;

        private DynamicWriter(int initialCapacity) {
            this.buf = ByteBuffer.allocate(initialCapacity).order(ByteOrder.BIG_ENDIAN);
        }

        private void ensure(int needed) {
            if (buf.remaining() >= needed) {
                return;
            }
            int required = buf.position() + needed;
            if (required > CombatChannelConstants.MAX_S2C_BYTES || required < 0) {
                throw new IllegalArgumentException("Packet size exceeds MAX_S2C_BYTES: " + required);
            }
            int newCap = buf.capacity();
            while (newCap < required) {
                newCap = Math.min(CombatChannelConstants.MAX_S2C_BYTES, newCap * 2);
            }
            ByteBuffer grown = ByteBuffer.allocate(newCap).order(ByteOrder.BIG_ENDIAN);
            buf.flip();
            grown.put(buf);
            this.buf = grown;
        }

        void putByte(byte v) {
            ensure(1);
            buf.put(v);
        }

        void putShort(short v) {
            ensure(2);
            buf.putShort(v);
        }

        void putInt(int v) {
            ensure(4);
            buf.putInt(v);
        }

        void putLong(long v) {
            ensure(8);
            buf.putLong(v);
        }

        void putFloat(float v) {
            ensure(4);
            buf.putFloat(v);
        }

        void putDouble(double v) {
            ensure(8);
            buf.putDouble(v);
        }

        void putUtf8(String str) {
            byte[] bytes = str == null ? new byte[0] : str.getBytes(StandardCharsets.UTF_8);
            if (bytes.length > 65535) {
                throw new IllegalArgumentException("UTF8 string too long: " + bytes.length);
            }
            ensure(2 + bytes.length);
            buf.putShort((short) bytes.length);
            buf.put(bytes);
        }

        byte[] toByteArray() {
            byte[] out = new byte[buf.position()];
            buf.flip();
            buf.get(out);
            return out;
        }
    }
}
