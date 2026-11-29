package com.isekai.combat.client;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sLockonQuery;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cLockonResult;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cTelegraphEvent;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class SharedPacketWiringTest {

    @Test
    void testSnapFlagsAndLayoutHashRegression() {
        assertEquals(0x47d2dea5414d3125L, JointMotionSchema.JOINT_LAYOUT_HASH);
        assertEquals(0x08, CombatChannelConstants.SNAP_FLAG_SHEATHING);
        assertEquals(0x10, CombatChannelConstants.SNAP_FLAG_CRITICAL_STAGGER);
        assertEquals(0x40, CombatChannelConstants.SNAP_FLAG_SKILL_WINDOW_OPEN);
    }

    @Test
    void testAdditiveV1DiagnosticPacketsRoundTripAndBounds() {
        UUID target = UUID.randomUUID();
        C2sV1ToolAction act = new C2sV1ToolAction(
                JointMotionSchema.SCHEMA_VERSION, 7L, "STAT_SET", target, "STR", 18.0, "", false
        );
        byte[] actBytes = CombatPacketCodec.encode(act);
        assertEquals(CombatChannelConstants.PKT_C2S_V1_TOOL_ACTION, actBytes[0] & 0xFF);
        assertEquals(act, CombatPacketCodec.decode(actBytes));

        C2sV1RequestState req = new C2sV1RequestState(JointMotionSchema.SCHEMA_VERSION, 5L, 16, target);
        byte[] reqBytes = CombatPacketCodec.encode(req);
        assertEquals(CombatChannelConstants.PKT_C2S_V1_REQUEST_STATE, reqBytes[0] & 0xFF);
        assertEquals(req, CombatPacketCodec.decode(reqBytes));

        S2cV1ToolAck ack = new S2cV1ToolAck(JointMotionSchema.SCHEMA_VERSION, 7L, 4L, true, "", "ok");
        byte[] ackBytes = CombatPacketCodec.encode(ack);
        assertEquals(CombatChannelConstants.PKT_S2C_V1_TOOL_ACK, ackBytes[0] & 0xFF);
        assertEquals(ack, CombatPacketCodec.decode(ackBytes));

        List<Double> s8 = List.of(10.0, 11.0, 12.0, 13.0, 14.0, 15.0, 16.0, 17.0);
        List<Double> g7 = List.of(10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0);
        S2cV1TrialState st = new S2cV1TrialState(
                JointMotionSchema.SCHEMA_VERSION, 4L, true, true,
                "GOLEM_PVE", "apprentice_swordsman", 1, 115L, 120L,
                "baseline", target, 1, true, s8, s8, 11.0, 14.2, 16.0, true, true, 16.0,
                s8, 11.0, 14.2, "HAMLET_GOLEM_FRONT_SMASH", 1, 0, true, true, false, false, "AUTO",
                120.0, 0.45, 100.0, 1.5, 0b011, g7, 0, CombatChannelConstants.CIRCLE_NONE, "ok"
        );
        byte[] stBytes = CombatPacketCodec.encode(st);
        assertEquals(CombatChannelConstants.PKT_S2C_V1_TRIAL_STATE, stBytes[0] & 0xFF);
        assertEquals(st, CombatPacketCodec.decode(stBytes));

        JudgmentLogWireEntry entry = new JudgmentLogWireEntry(
                10L, 4L, "baseline", 300L, "HIT", UUID.randomUUID(), target,
                "ACTIVE", "HEAD", true, "NONE", false, 50.0, 20.0, 100.0, 82.0,
                true, "NONE", 0L, 0, 11.0, 16.0, "vital_head"
        );
        S2cV1JudgmentLogBatch batch = new S2cV1JudgmentLogBatch(
                JointMotionSchema.SCHEMA_VERSION, 4L, false, 10, List.of(entry)
        );
        byte[] batchBytes = CombatPacketCodec.encode(batch);
        assertEquals(CombatChannelConstants.PKT_S2C_V1_JUDGMENT_LOG_BATCH, batchBytes[0] & 0xFF);
        assertEquals(batch, CombatPacketCodec.decode(batchBytes));

        List<JudgmentLogWireEntry> tooMany = new ArrayList<>();
        for (int i = 0; i < CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES + 1; i++) {
            tooMany.add(entry);
        }
        assertThrows(IllegalArgumentException.class, () -> CombatPacketCodec.encode(
                new S2cV1JudgmentLogBatch(JointMotionSchema.SCHEMA_VERSION, 4L, false, tooMany.size(), tooMany)));
    }

    @Test
    void testExtendedSharedPacketsRoundTripViaOfficialCodec() {
        UUID target = UUID.randomUUID();

        C2sLockonQuery q = new C2sLockonQuery(
                JointMotionSchema.SCHEMA_VERSION,
                42, 3L, target, 125.5f, -7.25f, 10.0f
        );
        byte[] qBytes = CombatPacketCodec.encode(q);
        assertEquals(CombatChannelConstants.PKT_C2S_LOCKON_QUERY, qBytes[0] & 0xFF);
        assertEquals(q, CombatPacketCodec.decode(qBytes));

        S2cTelegraphEvent tg = new S2cTelegraphEvent(
                JointMotionSchema.SCHEMA_VERSION,
                9001L, 3L, "PARRYABLE_OVERHEAD",
                CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR,
                10.5f, 81.0f, -4.25f, 45.0f, 5.5f, 1.8f, 90.0f,
                200L, 206L, 224L, 24,
                CombatChannelConstants.PARRY_INFO_TIER, 2, true, 0b101, false
        );
        byte[] tgBytes = CombatPacketCodec.encode(tg);
        assertEquals(CombatChannelConstants.PKT_S2C_TELEGRAPH_EVENT, tgBytes[0] & 0xFF);
        assertEquals(tg, CombatPacketCodec.decode(tgBytes));

        S2cPvpInsightSnapshot ins = new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                215L, 3L, target, 4,
                0.62f, 2, 3, 2, "RISING_CRESCENT",
                77L, CombatChannelConstants.CIRCLE_ACTIVE,
                11.0f, 81.0f, -3.0f, 6.5f
        );
        byte[] insBytes = CombatPacketCodec.encode(ins);
        assertEquals(CombatChannelConstants.PKT_S2C_PVP_INSIGHT_SNAPSHOT, insBytes[0] & 0xFF);
        assertEquals(ins, CombatPacketCodec.decode(insBytes));

        S2cCombatVfxEvent vfx = new S2cCombatVfxEvent(
                JointMotionSchema.SCHEMA_VERSION,
                216L, 3L, CombatChannelConstants.VFX_EQUAL_CLASH,
                12.0f, 82.2f, -3.5f, 0.5f, 0.7f, -0.5f, 1.35f, 2, target
        );
        byte[] vfxBytes = CombatPacketCodec.encode(vfx);
        assertEquals(CombatChannelConstants.PKT_S2C_COMBAT_VFX_EVENT, vfxBytes[0] & 0xFF);
        assertEquals(vfx, CombatPacketCodec.decode(vfxBytes));

        S2cLockonResult lock = new S2cLockonResult(
                JointMotionSchema.SCHEMA_VERSION,
                42, 3L, target, true, 14, 12.2f, 82.5f, -3.1f, CombatChannelConstants.REJECT_NONE
        );
        byte[] lockBytes = CombatPacketCodec.encode(lock);
        assertEquals(CombatChannelConstants.PKT_S2C_LOCKON_RESULT, lockBytes[0] & 0xFF);
        assertEquals(lock, CombatPacketCodec.decode(lockBytes));

        S2cCombatSnapshot snap = new S2cCombatSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                220L, 19, 3L,
                CombatChannelConstants.SNAP_FLAG_COMBAT_DRAWN | CombatChannelConstants.SNAP_FLAG_SKILL_WINDOW_OPEN,
                65.0f, 100.0f, 2, 3, 3, 2, 4,
                72.0f, 100.0f, 88.0f, 100.0f, 22.0f, 100.0f, 14.5f, 16.0f
        );
        byte[] snapBytes = CombatPacketCodec.encode(snap);
        assertEquals(CombatChannelConstants.PKT_S2C_COMBAT_SNAPSHOT, snapBytes[0] & 0xFF);
        assertEquals(snap, CombatPacketCodec.decode(snapBytes));
    }
}
