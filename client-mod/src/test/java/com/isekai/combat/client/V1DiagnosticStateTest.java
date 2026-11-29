package com.isekai.combat.client;

import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.net.V1DiagnosticState;
import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class V1DiagnosticStateTest {

    private static JudgmentLogWireEntry entry(long id) {
        return new JudgmentLogWireEntry(
                id, 1L, "baseline", 100L + id, "EVT_" + id,
                UUID.randomUUID(), UUID.randomUUID(), "ACTIVE", "TORSO",
                false, "NONE", false, 50.0, 50.0, 100.0, 100.0,
                false, "NONE", 0L, 0, 10.0, 10.0, "detail_" + id
        );
    }

    private static S2cV1JudgmentLogBatch batchDescending(long fromHigh, long toLow, boolean cleared, int totalServer) {
        List<JudgmentLogWireEntry> list = new ArrayList<>();
        for (long id = fromHigh; id >= toLow; id--) {
            list.add(entry(id));
        }
        return new S2cV1JudgmentLogBatch(JointMotionSchema.SCHEMA_VERSION, 1L, cleared, totalServer, list);
    }

    @Test
    void testCanonicalNewestFirstOrderAcrossIncrementalAndBackwardBatches() {
        V1DiagnosticState state = new V1DiagnosticState();

        // Initial newest-first batch: 50..35
        state.applyJudgmentLogBatch(batchDescending(50, 35, false, 50));
        assertEquals(50L, state.getLastLogSeqSeen());
        assertEquals(35L, state.getOldestCachedLogSeq());
        List<JudgmentLogWireEntry> snap1 = state.getJudgmentLogsSnapshot();
        assertEquals(16, snap1.size());
        assertEquals(50L, snap1.get(0).entryId());
        assertEquals(35L, snap1.get(15).entryId());

        // Incremental forward batch: 52, 51 (plus duplicate 50)
        state.applyJudgmentLogBatch(batchDescending(52, 50, false, 52));
        assertEquals(52L, state.getLastLogSeqSeen());
        assertEquals(35L, state.getOldestCachedLogSeq());
        List<JudgmentLogWireEntry> snap2 = state.getJudgmentLogsSnapshot();
        assertEquals(18, snap2.size());
        assertEquals(52L, snap2.get(0).entryId());
        assertEquals(51L, snap2.get(1).entryId());
        assertEquals(50L, snap2.get(2).entryId());
        assertEquals(35L, snap2.get(17).entryId());

        // Backward pagination batch: 34..10
        state.applyJudgmentLogBatch(batchDescending(34, 10, false, 52));
        assertEquals(52L, state.getLastLogSeqSeen(), "lastLogSeqSeen must stay monotonic on older pages");
        assertEquals(10L, state.getOldestCachedLogSeq());
        List<JudgmentLogWireEntry> snap3 = state.getJudgmentLogsSnapshot();
        assertEquals(43, snap3.size());
        for (int i = 0; i < snap3.size(); i++) {
            assertEquals(52L - i, snap3.get(i).entryId(), "strict descending entryId at index " + i);
        }
    }

    @Test
    void testMaxCachedLogsEvictsOldestTailEntries() {
        V1DiagnosticState state = new V1DiagnosticState();
        int total = V1DiagnosticState.MAX_CACHED_LOGS + 40;
        List<JudgmentLogWireEntry> many = new ArrayList<>();
        for (long id = total; id >= 1; id--) {
            many.add(entry(id));
        }
        state.applyJudgmentLogBatch(new S2cV1JudgmentLogBatch(
                JointMotionSchema.SCHEMA_VERSION, 1L, false, total, many));

        List<JudgmentLogWireEntry> snap = state.getJudgmentLogsSnapshot();
        assertEquals(V1DiagnosticState.MAX_CACHED_LOGS, snap.size());
        assertEquals((long) total, snap.get(0).entryId(), "newest entry preserved at index 0");
        assertEquals(41L, snap.get(snap.size() - 1).entryId(), "oldest tail entries evicted first");
        assertEquals(41L, state.getOldestCachedLogSeq());
    }

    @Test
    void testClearedAndUnauthorizedTrialStateClearLogs() {
        V1DiagnosticState state = new V1DiagnosticState();
        state.applyJudgmentLogBatch(batchDescending(10, 1, false, 10));
        assertEquals(10, state.getJudgmentLogsSnapshot().size());

        state.applyJudgmentLogBatch(new S2cV1JudgmentLogBatch(
                JointMotionSchema.SCHEMA_VERSION, 1L, true, 0, List.of()));
        assertTrue(state.getJudgmentLogsSnapshot().isEmpty());
        assertEquals(0L, state.getLastLogSeqSeen());
        assertEquals(0L, state.getOldestCachedLogSeq());

        state.applyJudgmentLogBatch(batchDescending(20, 15, false, 20));
        assertEquals(6, state.getJudgmentLogsSnapshot().size());

        List<Double> z8 = List.of(10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0);
        List<Double> z7 = List.of(10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0);
        state.applyTrialState(new S2cV1TrialState(
                JointMotionSchema.SCHEMA_VERSION, 1L, true, false,
                "NONE", "NONE", 1, 0L, 100L, "baseline", null, 0, false,
                z8, z8, 10.0, 10.0, 10.0, false, false, 16.0,
                z8, 10.0, 10.0, "", -1, -1, false, false, false, false, "AUTO",
                120.0, 0.45, 100.0, 1.5, 0, z7, 0, CombatChannelConstants.CIRCLE_NONE, "MISSING_DEV_PERMISSION"
        ));
        assertFalse(state.isAuthorizedAndEnabled());
        assertTrue(state.getJudgmentLogsSnapshot().isEmpty(), "unauthorized trial state must wipe cached logs");
        assertEquals(0L, state.getLastLogSeqSeen());
    }

    @Test
    void testClientSyncControllerRequestOlderV1LogsNegativeSinceSeq() {
        ClientSyncController sync = new ClientSyncController();
        List<C2sV1RequestState> sent = new ArrayList<>();
        sync.setTestV1RequestSink(sent::add);

        assertFalse(sync.requestOlderV1Logs(32), "empty cache does not request older logs");
        assertTrue(sent.isEmpty());

        sync.v1DiagnosticState().applyJudgmentLogBatch(batchDescending(64, 33, false, 64));
        assertTrue(sync.requestOlderV1Logs(32), "requestOlderV1Logs sends when oldest > 1");
        assertEquals(1, sent.size());
        assertEquals(-33L, sent.get(0).sinceLogSeq(), "negative sinceLogSeq encodes -oldestCachedLogSeq");
        assertEquals(32, sent.get(0).maxLogEntries());
    }
}
