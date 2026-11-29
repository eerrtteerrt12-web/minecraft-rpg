package com.isekai.combat.client.net;

import com.isekai.combat.shared.protocol.CombatPacketCodec.JudgmentLogWireEntry;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;

import java.util.Comparator;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Isolated client cache for V1 Diagnostic Screen (Stats / Resets / Logs).
 * Intentionally separated from ClientCombatState and live HUD/World renderers
 * so unauthorized or closed-menu V1 stats/logs NEVER leak onto live HUD, action bars, or chat.
 *
 * Judgment logs are stored canonically sorted newest-first (entryId descending),
 * deduplicated by entryId, evicting oldest entries from the tail.
 */
public final class V1DiagnosticState {

    public static final int MAX_CACHED_LOGS = 512;

    private S2cV1TrialState latestTrialState;
    private S2cV1ToolAck latestAck;
    private final NavigableMap<Long, JudgmentLogWireEntry> logsByIdDesc = new TreeMap<>(Comparator.reverseOrder());
    private long lastLogSeqSeen = 0L;
    private int totalServerLogCount = 0;

    public synchronized void reset() {
        this.latestTrialState = null;
        this.latestAck = null;
        this.logsByIdDesc.clear();
        this.lastLogSeqSeen = 0L;
        this.totalServerLogCount = 0;
    }

    public synchronized void applyToolAck(S2cV1ToolAck ack) {
        if (ack == null) {
            return;
        }
        this.latestAck = ack;
    }

    public synchronized void applyTrialState(S2cV1TrialState state) {
        if (state == null) {
            return;
        }
        this.latestTrialState = state;
        if (!state.v1ToolsEnabled() || !state.authorized()) {
            this.logsByIdDesc.clear();
            this.lastLogSeqSeen = 0L;
            this.totalServerLogCount = 0;
        }
    }

    public synchronized void applyJudgmentLogBatch(S2cV1JudgmentLogBatch batch) {
        if (batch == null) {
            return;
        }
        if (batch.cleared()) {
            this.logsByIdDesc.clear();
            this.lastLogSeqSeen = 0L;
        }
        this.totalServerLogCount = Math.max(0, batch.totalServerCount());
        if (batch.entries() == null) {
            return;
        }
        for (JudgmentLogWireEntry entry : batch.entries()) {
            if (entry == null) {
                continue;
            }
            if (entry.entryId() > this.lastLogSeqSeen) {
                this.lastLogSeqSeen = entry.entryId();
            }
            this.logsByIdDesc.putIfAbsent(entry.entryId(), entry);
        }
        while (this.logsByIdDesc.size() > MAX_CACHED_LOGS) {
            this.logsByIdDesc.pollLastEntry();
        }
    }

    public synchronized S2cV1TrialState getLatestTrialState() {
        return latestTrialState;
    }

    public synchronized S2cV1ToolAck getLatestAck() {
        return latestAck;
    }

    public synchronized List<JudgmentLogWireEntry> getJudgmentLogsSnapshot() {
        return List.copyOf(logsByIdDesc.values());
    }

    public synchronized long getLastLogSeqSeen() {
        return lastLogSeqSeen;
    }

    public synchronized long getOldestCachedLogSeq() {
        return logsByIdDesc.isEmpty() ? 0L : logsByIdDesc.lastKey();
    }

    public synchronized int getTotalServerLogCount() {
        return totalServerLogCount;
    }

    public synchronized boolean isAuthorizedAndEnabled() {
        return latestTrialState != null && latestTrialState.v1ToolsEnabled() && latestTrialState.authorized();
    }
}
