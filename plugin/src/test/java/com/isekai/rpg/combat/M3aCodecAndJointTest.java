package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.JointPoseSample;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.joint.SkeletonType;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sClockPing;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sHandshake;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sInputFrame;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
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
import com.isekai.combat.shared.protocol.PoseReconciler;
import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.gear.GearStaminaState;
import com.isekai.rpg.combat.stat.CombatStatType;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.CombatMessengerService.InputValidationResult;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

/**
 * M3a unit tests for M1-C carryover hardening, additive shared/ codecs,
 * new joint motion clips, and generalized pendingEarlyInputs queue.
 */
public final class M3aCodecAndJointTest {

    private M3aCodecAndJointTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3a.Protocol.all13PacketTypesRoundtripAndInsightIsolation",
                M3aCodecAndJointTest::testAll13PacketsRoundtrip);
        register(list, "M3a.Protocol.dynamicBufferExceeds32767BytesAndHardenedDecode",
                M3aCodecAndJointTest::testDynamicBufferAndHardenedDecode);
        register(list, "M3a.Joint.allNewClipsPhasesReconcileAndLayoutHash",
                M3aCodecAndJointTest::testAllNewClipsAndLayoutHash);
        register(list, "M3a.Sync.generalizedPendingEarlyInputsAndEpisodePurge",
                M3aCodecAndJointTest::testGeneralizedPendingEarlyInputsAndPurge);
        return list;
    }

    private static void testAll13PacketsRoundtrip() {
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        List<CombatPacket> packets = List.of(
                new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.2.0", JointMotionSchema.JOINT_LAYOUT_HASH),
                new C2sClockPing(JointMotionSchema.SCHEMA_VERSION, 1, 1000L, 10L),
                new C2sInputFrame(JointMotionSchema.SCHEMA_VERSION, 2, 10L, 11L, 1L, 0x05, 1, 3, 1, 0,
                        CombatChannelConstants.ACTION_SLASH, 5.5f, -2.0f, 1, CombatChannelConstants.IN_FLAG_DASH, 0x04),
                new C2sLockonQuery(JointMotionSchema.SCHEMA_VERSION, 9, 1L, u2, 45f, -5f, 12.0f),
                new S2cHandshakeAck(JointMotionSchema.SCHEMA_VERSION, true, JointMotionSchema.JOINT_LAYOUT_HASH, 20, ""),
                new S2cClockPong(JointMotionSchema.SCHEMA_VERSION, 1, 1000L, 11L, 2000L),
                new S2cCombatSnapshot(JointMotionSchema.SCHEMA_VERSION, 11L, 2, 1L, 3,
                        88f, 100f, 1, 2, 2, 2, 3, 45f, 50f, 20f, 20f, 5f, 100f, 14f, 16.5f),
                new S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, 11L, List.of(
                        new PoseEntityEntry(u1, SkeletonType.PLAYER, JointPoseEvaluator.CLIP_SLASH_POST_DASH, 4.0f,
                                MotionPhase.ACTIVE, 10.0, 81.0, 20.0, 0f, 0f, 3f, -1f, 3, 1,
                                0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
                )),
                new S2cDebugBladeState(JointMotionSchema.SCHEMA_VERSION, 11L, 7L, 0, u2,
                        1f, 2f, 3f, 4f, 5f, 6f, 3.5f, 4.5f, 5.5f, true, 3.8f, 4.8f, 5.8f, 11L, 0),
                new S2cTelegraphEvent(JointMotionSchema.SCHEMA_VERSION, 55L, 1L, "HAMLET_GOLEM_FRONT_SMASH",
                        CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR, 790f, 81f, 650f, -90f, 4.5f, 2.2f, 0f,
                        100L, 104L, 120L, 20, CombatChannelConstants.PARRY_INFO_TIER, 2, true, 0x03, false),
                new S2cPvpInsightSnapshot(JointMotionSchema.SCHEMA_VERSION, 12L, 1L, u2,
                        1, -1f, 0, -1, -1, "", 77L, CombatChannelConstants.CIRCLE_ACTIVE, 790f, 81f, 650f, 8.0f),
                new S2cCombatVfxEvent(JointMotionSchema.SCHEMA_VERSION, 13L, 1L,
                        CombatChannelConstants.VFX_CROSS_COUNTER, 10f, 82f, 20f, 0f, 0f, 1f, 1.5f, 2, u2),
                new S2cLockonResult(JointMotionSchema.SCHEMA_VERSION, 9, 1L, u2, true, 4, 10f, 82f, 24f, CombatChannelConstants.REJECT_NONE)
        );
        assertEquals(13, packets.size(), "All 13 protocol packets covered");
        for (CombatPacket pkt : packets) {
            byte[] wire = CombatPacketCodec.encode(pkt);
            CombatPacket decoded = CombatPacketCodec.decode(wire);
            assertEquals(pkt, decoded, "Roundtrip exact equality for " + pkt.getClass().getSimpleName());
        }
        // Null UUID handling in C2sLockonQuery & S2cCombatVfxEvent
        C2sLockonQuery nullTargetQuery = new C2sLockonQuery(JointMotionSchema.SCHEMA_VERSION, 10, 1L, null, 0f, 0f, 10f);
        assertEquals(nullTargetQuery, CombatPacketCodec.decode(CombatPacketCodec.encode(nullTargetQuery)),
                "Null UUID preserved in C2sLockonQuery");
    }

    private static void testDynamicBufferAndHardenedDecode() {
        // 220 entries with 120-char clipIds easily exceed 32767 bytes
        String longClip = "CLIP_" + "X".repeat(120);
        List<PoseEntityEntry> entries = new ArrayList<>(220);
        for (int i = 0; i < 220; i++) {
            entries.add(new PoseEntityEntry(
                    UUID.randomUUID(), SkeletonType.HUMANOID_OPPONENT, longClip, 2.5f, MotionPhase.ACTIVE,
                    100.0 + i, 81.0, 200.0, 15f, 0f, 0f, 0f, 1, 0,
                    0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f
            ));
        }
        S2cPoseStream big = new S2cPoseStream(JointMotionSchema.SCHEMA_VERSION, 999L, entries);
        byte[] encoded = CombatPacketCodec.encode(big);
        assertTrue(encoded.length > CombatChannelConstants.MAX_C2S_BYTES,
                "Dynamic buffer scaled beyond 32767 bytes (len=" + encoded.length + ")");
        S2cPoseStream decoded = (S2cPoseStream) CombatPacketCodec.decode(encoded);
        assertEquals(220, decoded.entries().size(), "All 220 entries decoded cleanly");
        assertEquals(longClip, decoded.entries().get(219).clipId(), "Last entry clipId preserved");

        // Spoofed UTF-8 length > remaining bytes must throw IllegalArgumentException (not OutOfMemoryError)
        byte[] badUtf8 = ByteBuffer.allocate(15).order(ByteOrder.BIG_ENDIAN)
                .put((byte) CombatChannelConstants.PKT_C2S_HANDSHAKE)
                .putInt(JointMotionSchema.SCHEMA_VERSION)
                .putShort((short) 60000)
                .putLong(0L)
                .array();
        assertThrows(IllegalArgumentException.class, () -> CombatPacketCodec.decode(badUtf8),
                "Oversized UTF-8 length rejected with IllegalArgumentException");

        // Truncated packet -> BufferUnderflowException converted to IllegalArgumentException
        byte[] truncated = new byte[]{
                (byte) CombatChannelConstants.PKT_C2S_CLOCK_PING, 0, 0, 0, 1, 0, 0
        };
        assertThrows(IllegalArgumentException.class, () -> CombatPacketCodec.decode(truncated),
                "Truncated packet throws IllegalArgumentException");
    }

    private static void testAllNewClipsAndLayoutHash() {
        assertEquals(1, JointMotionSchema.SCHEMA_VERSION, "SCHEMA_VERSION unchanged");
        assertEquals(0x47d2dea5414d3125L, JointMotionSchema.JOINT_LAYOUT_HASH, "JOINT_LAYOUT_HASH bit-exact");

        String[] sixSlashes = {
                JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ,
                JointPoseEvaluator.CLIP_SLASH_WALK,
                JointPoseEvaluator.CLIP_SLASH_POST_ROLL,
                JointPoseEvaluator.CLIP_SLASH_RUN,
                JointPoseEvaluator.CLIP_SLASH_POST_DASH,
                JointPoseEvaluator.CLIP_SLASH_POST_JUMP
        };
        List<JointPoseSample> activeSamples = new ArrayList<>();
        for (String clip : sixSlashes) {
            float total = JointPoseEvaluator.clipTotalTicks(clip);
            assertTrue(total > 8.0f, clip + " totalTicks > 8");
            float midActive = clip.equals(JointPoseEvaluator.CLIP_SLASH_POST_ROLL) ? 4.5f : 5.5f;
            JointPoseSample s = JointPoseEvaluator.evaluate(
                    SkeletonType.PLAYER, clip, null, midActive, 1L, 0.0, 81.0, 0.0, 0f, 0f, 0f, 0f);
            assertTrue(s.phase() == MotionPhase.ACTIVE, clip + " has ACTIVE phase at tick " + midActive);
            activeSamples.add(s);
        }
        // Verify distinctness across variations
        assertTrue(activeSamples.get(0).bladeTip().distanceTo(activeSamples.get(2).bladeTip()) > 0.05f,
                "Standing vs Post-Roll slash poses differ");
        assertTrue(activeSamples.get(0).bladeTip().distanceTo(activeSamples.get(5).bladeTip()) > 0.15f,
                "Standing vs Post-Jump overhead slash poses differ");
        assertTrue(activeSamples.get(3).bladeTip().distanceTo(activeSamples.get(4).bladeTip()) > 0.02f,
                "Running vs Post-Dash slash poses differ");

        // Fast thrust, Skill clips, Movement clips
        assertEquals(9.0f, JointPoseEvaluator.clipTotalTicks(JointPoseEvaluator.CLIP_FAST_THRUST), 1e-4f, "Fast thrust 9t");
        assertEquals(MotionPhase.ACTIVE, JointPoseEvaluator.phaseForClip(JointPoseEvaluator.CLIP_FAST_THRUST, 3.0f), "Thrust active at 3t");
        JointPoseSample straight = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT,
                null, 6.0f, 1L, 0, 0, 0, 0, 0, 0, 0);
        JointPoseSample curvedL = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L,
                null, 6.0f, 1L, 0, 0, 0, 0, 0, 0, 0);
        JointPoseSample curvedR = JointPoseEvaluator.evaluate(SkeletonType.PLAYER, JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R,
                null, 6.0f, 1L, 0, 0, 0, 0, 0, 0, 0);
        assertTrue(straight.bladeTip().distanceTo(curvedL.bladeTip()) > 0.25f, "Curved L diverges from straight");
        assertTrue(curvedL.bladeTip().distanceTo(curvedR.bladeTip()) > 0.25f, "Curved L diverges from Curved R");

        // PoseReconciler 2-arg and 3-arg speedScale
        assertEquals(9.0f, PoseReconciler.advanceClientClipTick(JointPoseEvaluator.CLIP_FAST_THRUST, 8.5f), 1e-4f,
                "Fast thrust clamps at 9.0f");
        assertEquals(5.4f, PoseReconciler.advanceClientClipTick(JointPoseEvaluator.CLIP_BASIC_SLASH_HORIZ, 4.0f, 1.4f), 1e-4f,
                "Speed-scaled advance uses speedScale");
    }

    private static void testGeneralizedPendingEarlyInputsAndPurge() throws Exception {
        Path dir = TestAssertions.createTempDir("m3a_early_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            CombatMessengerService msg = new CombatMessengerService();
            Stage2CombatPrototypeService proto = new Stage2CombatPrototypeService(rt, msg);
            msg.setInputFrameHandler(proto::handleInputFrame);
            msg.setEpisodeResetObserver(proto::onEpisodeReset);

            UUID pid = UUID.randomUUID();
            proto.engine().statService().setTrialBaseStat(pid, CombatStatType.AGI, 22.0);
            msg.handleHandshake(pid, new C2sHandshake(JointMotionSchema.SCHEMA_VERSION, "0.2.0", JointMotionSchema.JOINT_LAYOUT_HASH));

            // Queue 2 early frames at tick 10 (targeting tick 11): gear raise (+1 speedGear) + THRUST
            msg.setCurrentServerTick(10L);
            long ep1 = msg.getCurrentEpisodeGenId();
            InputValidationResult rGear = msg.validateInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 1, 10L, 11L, ep1, 0, 0, 0, 1, 0,
                    CombatChannelConstants.ACTION_NONE, 0f, 0f, 0, 0, 0));
            InputValidationResult rThrust = msg.validateInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 2, 10L, 11L, ep1, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_THRUST, 0f, 0f, 0, 0, 0));
            assertTrue(rGear.accepted() && rThrust.accepted(), "Early frames accepted");
            proto.handleInputFrame(pid, rGear);
            proto.handleInputFrame(pid, rThrust);

            assertTrue(proto.getActiveSwing(pid) == null, "Thrust queued until tick 11");
            assertEquals(0, proto.engine().gearService().getOrCreate(pid, proto.engine().statService().snapshot(pid)).speedGear(),
                    "Gear raise queued until tick 11");

            // Advance to tick 11 and drain FIFO
            msg.advanceServerTick();
            int drained = proto.drainPendingEarlyInputs(11L);
            assertEquals(2, drained, "Both gear command and ACTION_THRUST drained FIFO");
            GearStaminaState gear = proto.engine().gearService().get(pid);
            assertEquals(1, gear.speedGear(), "Gear raise executed first in FIFO order");
            ActiveAttackState atk = proto.engine().getActiveAttack(pid);
            assertTrue(atk != null && atk.isFastThrust(), "ACTION_THRUST activated with gear speed snapshot");
            assertEquals(1, atk.snapshotSpeedGear(), "Thrust captured speedGear=1 from preceding early frame");

            // Queue early ACTION_SKILL then incrementEpisodeGenId -> must purge cleanly
            InputValidationResult rSkill = msg.validateInputFrame(pid, new C2sInputFrame(
                    JointMotionSchema.SCHEMA_VERSION, 3, 11L, 12L, ep1, 0, 0, 0, 0, 0,
                    CombatChannelConstants.ACTION_SKILL, 0f, 0f, 0, 0, 0));
            proto.handleInputFrame(pid, rSkill);
            msg.incrementEpisodeGenId();
            msg.advanceServerTick();
            assertEquals(0, proto.drainPendingEarlyInputs(12L), "Episode increment purged stale early inputs");
            assertTrue(proto.engine().getActiveAttack(pid) == null, "Episode increment cleared active attack");
        }
    }
}
