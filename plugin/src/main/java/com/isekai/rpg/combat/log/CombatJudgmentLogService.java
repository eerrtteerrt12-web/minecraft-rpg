package com.isekai.rpg.combat.log;

import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.defense.HitLocation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java bounded structured tick & combat judgment log (PROJECT.md § Interface Contracts § 3).
 * Records episodeGenId, presetId, serverTick, actor/target stats, engagementAgi, input/phase,
 * hit location/vital, parry/deflect/cross-counter, defense/HP pre/post, stagger cancel,
 * dodge attempt/failure reason, and circleId/state.
 *
 * Strictly gated behind `isekai.rpg.dev` on query; NEVER leaks to live HUD, StatusUiService, or normal chat.
 */
public final class CombatJudgmentLogService {

    public static final int DEFAULT_MAX_ENTRIES = 2048;

    public record JudgmentEntry(
            long entryId,
            long episodeGenId,
            String presetId,
            long serverTick,
            String eventKind,
            UUID actorId,
            UUID targetId,
            double actorStr,
            double actorAgi,
            double actorEngagementAgi,
            double actorVit,
            double actorDex,
            double actorDef,
            double actorReaction,
            double actorControl,
            double actorInsight,
            double targetStr,
            double targetAgi,
            double targetEngagementAgi,
            double targetInsight,
            String inputPhase,
            HitLocation hitLocation,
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
            String detail
    ) {
    }

    private final int maxEntries;
    private final Deque<JudgmentEntry> ring = new ArrayDeque<>();
    private final AtomicLong seq = new AtomicLong(0L);
    private volatile String activePresetId = "DEFAULT";

    public CombatJudgmentLogService() {
        this(DEFAULT_MAX_ENTRIES);
    }

    public CombatJudgmentLogService(int maxEntries) {
        this.maxEntries = Math.max(64, maxEntries);
    }

    public void setActivePresetId(String presetId) {
        this.activePresetId = (presetId == null || presetId.isBlank()) ? "DEFAULT" : presetId.trim();
    }

    public String activePresetId() {
        return activePresetId;
    }

    public JudgmentEntry record(
            long episodeGenId,
            long serverTick,
            String eventKind,
            UUID actorId,
            UUID targetId,
            CombatStatSnapshot actorStats,
            CombatStatSnapshot targetStats,
            String inputPhase,
            HitLocation hitLocation,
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
            String detail
    ) {
        CombatStatSnapshot a = actorStats != null ? actorStats : CombatStatSnapshot.baseline();
        CombatStatSnapshot t = targetStats != null ? targetStats : CombatStatSnapshot.baseline();
        JudgmentEntry entry = new JudgmentEntry(
                seq.incrementAndGet(),
                episodeGenId,
                activePresetId,
                serverTick,
                eventKind != null ? eventKind : "EVENT",
                actorId,
                targetId,
                a.str(),
                a.agi(),
                a.effectiveCombatAgi(),
                a.vit(),
                a.dex(),
                a.def(),
                a.reaction(),
                a.effectiveControl(),
                a.insight(),
                t.str(),
                t.agi(),
                t.effectiveCombatAgi(),
                t.insight(),
                inputPhase != null ? inputPhase : "",
                hitLocation,
                vitalHit,
                clashType != null ? clashType : "",
                crossCounterUsed,
                defensePre,
                defensePost,
                hpPre,
                hpPost,
                staggerCancelled,
                dodgeResult != null ? dodgeResult : "",
                circleId,
                circleState,
                detail != null ? detail : ""
        );
        synchronized (ring) {
            if (ring.size() >= maxEntries) {
                ring.removeFirst();
            }
            ring.addLast(entry);
        }
        return entry;
    }

    public List<JudgmentEntry> queryAuthorized(boolean hasDevPermission, Long episodeFilter, int limit) {
        if (!hasDevPermission) {
            throw new SecurityException("isekai.rpg.dev permission required to access CombatJudgmentLogService");
        }
        int safeLimit = limit <= 0 ? 50 : Math.min(maxEntries, limit);
        List<JudgmentEntry> snapshot;
        synchronized (ring) {
            snapshot = new ArrayList<>(ring);
        }
        List<JudgmentEntry> out = new ArrayList<>(Math.min(safeLimit, snapshot.size()));
        for (int i = snapshot.size() - 1; i >= 0 && out.size() < safeLimit; i--) {
            JudgmentEntry e = snapshot.get(i);
            if (episodeFilter != null && e.episodeGenId() != episodeFilter) {
                continue;
            }
            out.add(e);
        }
        return out;
    }

    public int sizeAuthorized(boolean hasDevPermission) {
        if (!hasDevPermission) {
            throw new SecurityException("isekai.rpg.dev permission required");
        }
        synchronized (ring) {
            return ring.size();
        }
    }

    public void clearAuthorized(boolean hasDevPermission) {
        if (!hasDevPermission) {
            throw new SecurityException("isekai.rpg.dev permission required");
        }
        synchronized (ring) {
            ring.clear();
        }
    }

    public void clear() {
        synchronized (ring) {
            ring.clear();
        }
    }

    public static String circleStateName(int circleState) {
        return switch (circleState) {
            case CombatChannelConstants.CIRCLE_ACTIVE -> "ACTIVE";
            case CombatChannelConstants.CIRCLE_PAUSED -> "PAUSED";
            case CombatChannelConstants.CIRCLE_ENDED -> "ENDED";
            default -> "NONE";
        };
    }
}
