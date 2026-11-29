package com.isekai.rpg.combat.pvp;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.MotionPhase;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cPvpInsightSnapshot;
import com.isekai.rpg.combat.engine.ActiveAttackState;
import com.isekai.rpg.combat.engine.ActiveAttackState.AttackKind;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToDoubleBiFunction;

/**
 * Pure-Java Observer-Specific 4-Stage PvP Insight Service (E3):
 * - Computes observer.Insight - target.Insight per observer
 * - Stage 1 (Motion only): hpRatio=-1, hpBand=0, agiGrade=-1, strGrade=-1, preparingSkillId=""
 * - Stage 2 (+HP): quantized hpRatio [0..1] & hpBand (1..4), agiGrade=-1, strGrade=-1, preparingSkillId=""
 * - Stage 3 (+AGI+STR): adds agiGrade (1..4) & strGrade (1..4), preparingSkillId=""
 * - Stage 4 (+Preparing Skill): adds base skill while awaitingGesture(), resolved form once committed, "" otherwise
 * - Emits immediate clear (CIRCLE_ENDED / null target / "") on cancel, leave, target switch, or circle end.
 * - Zero raw hidden stat leaks in 0x84, StatusUiService, or chat.
 */
public final class PvpInsightService {

    public interface TargetHpRatioLookup {
        double[] hpAndMax(UUID targetId);
    }

    private record LastEmitted(
            UUID targetUuid,
            long circleId,
            int circleState,
            int stage,
            String preparingSkillId,
            long tick
    ) {
    }

    private final CombatEngineService engine;
    private final ProfileService profileService;
    private final CombatCircleService circleService;
    private final Map<UUID, UUID> observerPreferredTarget = new ConcurrentHashMap<>();
    private final Map<UUID, LastEmitted> lastEmittedByObserver = new ConcurrentHashMap<>();
    private volatile TargetHpRatioLookup npcHpLookup = id -> null;

    public PvpInsightService(
            CombatEngineService engine,
            ProfileService profileService,
            CombatCircleService circleService
    ) {
        this.engine = Objects.requireNonNull(engine, "engine must not be null");
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.circleService = Objects.requireNonNull(circleService, "circleService must not be null");
    }

    public void setNpcHpLookup(TargetHpRatioLookup lookup) {
        this.npcHpLookup = lookup != null ? lookup : id -> null;
    }

    public void setPreferredTarget(UUID observerId, UUID targetId) {
        if (observerId != null) {
            if (targetId == null) {
                observerPreferredTarget.remove(observerId);
            } else {
                observerPreferredTarget.put(observerId, targetId);
            }
        }
    }

    public int resolveStage(double observerInsight, double targetInsight) {
        double diff = observerInsight - targetInsight;
        if (diff >= CombatBalanceConfig.PVP_INSIGHT_STAGE4_DIFF) {
            return 4;
        }
        if (diff >= CombatBalanceConfig.PVP_INSIGHT_STAGE3_DIFF) {
            return 3;
        }
        if (diff >= CombatBalanceConfig.PVP_INSIGHT_STAGE2_DIFF) {
            return 2;
        }
        return 1;
    }

    public static int statToGrade1to4(double statValue) {
        if (!Double.isFinite(statValue) || statValue < CombatBalanceConfig.GEAR_TIER1_STAT_REQ) {
            return 1;
        }
        if (statValue < CombatBalanceConfig.GEAR_TIER2_STAT_REQ) {
            return 2;
        }
        if (statValue < CombatBalanceConfig.GEAR_TIER3_STAT_REQ) {
            return 3;
        }
        return 4;
    }

    public static int hpRatioToBand(float hpRatio) {
        if (!Float.isFinite(hpRatio) || hpRatio <= 0.0f) {
            return 0;
        }
        if (hpRatio > 0.75f) {
            return 4;
        }
        if (hpRatio > 0.50f) {
            return 3;
        }
        if (hpRatio > 0.25f) {
            return 2;
        }
        return 1;
    }

    public S2cPvpInsightSnapshot buildSnapshotForObserver(
            UUID observerId,
            UUID targetId,
            long serverTick,
            long episodeGenId
    ) {
        if (observerId == null || targetId == null || observerId.equals(targetId)) {
            return clearPacket(serverTick, episodeGenId, 0L);
        }
        PvpCircleState circle = circleService.getActiveCircleFor(observerId);
        if (circle == null || !circle.hasParticipant(targetId)) {
            circle = circleService.getActiveCircleFor(targetId);
        }
        long circleId = circle != null ? circle.circleId() : 0L;
        int circleState = circle != null ? circle.state() : CombatChannelConstants.CIRCLE_NONE;
        float cx = circle != null ? (float) circle.centerX() : 0f;
        float cy = circle != null ? (float) circle.centerY() : 0f;
        float cz = circle != null ? (float) circle.centerZ() : 0f;
        float cr = circle != null ? (float) circle.radius() : 0f;

        if (circle == null || circleState == CombatChannelConstants.CIRCLE_ENDED || circleState == CombatChannelConstants.CIRCLE_NONE) {
            return new S2cPvpInsightSnapshot(
                    JointMotionSchema.SCHEMA_VERSION,
                    serverTick,
                    episodeGenId,
                    targetId,
                    0,
                    -1.0f,
                    0,
                    -1,
                    -1,
                    "",
                    circleId,
                    CombatChannelConstants.CIRCLE_ENDED,
                    cx, cy, cz, cr
            );
        }

        CombatStatSnapshot obsStats = snapshotSafe(observerId);
        CombatStatSnapshot tgtStats = snapshotSafe(targetId);
        int stage = resolveStage(obsStats.insight(), tgtStats.insight());

        float hpRatio = -1.0f;
        int hpBand = 0;
        if (stage >= 2) {
            float rawRatio = resolveTargetHpRatio(targetId);
            hpRatio = Math.max(0.0f, Math.min(1.0f, Math.round(rawRatio * 20.0f) / 20.0f));
            hpBand = hpRatioToBand(hpRatio);
        }

        int agiGrade = -1;
        int strGrade = -1;
        if (stage >= 3) {
            agiGrade = statToGrade1to4(tgtStats.effectiveCombatAgi());
            strGrade = statToGrade1to4(tgtStats.str());
        }

        String prepSkill = "";
        if (stage >= 4) {
            prepSkill = resolvePreparingSkillId(targetId);
        }

        return new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                serverTick,
                episodeGenId,
                targetId,
                stage,
                hpRatio,
                hpBand,
                agiGrade,
                strGrade,
                prepSkill,
                circleId,
                circleState,
                cx, cy, cz, cr
        );
    }

    /**
     * Evaluates what 0x87 packet (if any) should be transmitted to observerId on serverTick.
     * Emits immediately on target switch, skill change/cancel, circle state change, or circle end;
     * refreshes every 5 ticks while in an active/paused circle.
     */
    public S2cPvpInsightSnapshot pollPacketForObserver(UUID observerId, long serverTick, long episodeGenId) {
        if (observerId == null) {
            return null;
        }
        PvpCircleState circle = circleService.getActiveCircleFor(observerId);
        LastEmitted prev = lastEmittedByObserver.get(observerId);

        if (circle == null || circle.state() == CombatChannelConstants.CIRCLE_ENDED) {
            if (prev != null && prev.circleState() != CombatChannelConstants.CIRCLE_ENDED) {
                lastEmittedByObserver.remove(observerId);
                return clearPacket(serverTick, episodeGenId, prev.circleId());
            }
            return null;
        }

        UUID targetId = resolveObservedTargetInCircle(observerId, circle);
        if (targetId == null) {
            if (prev != null) {
                lastEmittedByObserver.remove(observerId);
                return clearPacket(serverTick, episodeGenId, circle.circleId());
            }
            return null;
        }

        S2cPvpInsightSnapshot pkt = buildSnapshotForObserver(observerId, targetId, serverTick, episodeGenId);
        boolean changed = prev == null
                || !Objects.equals(prev.targetUuid(), pkt.targetUuid())
                || prev.circleId() != pkt.circleId()
                || prev.circleState() != pkt.circleState()
                || prev.stage() != pkt.insightStage()
                || !Objects.equals(prev.preparingSkillId(), pkt.preparingSkillId())
                || (serverTick - prev.tick()) >= 5L;

        if (!changed) {
            return null;
        }
        lastEmittedByObserver.put(observerId, new LastEmitted(
                pkt.targetUuid(),
                pkt.circleId(),
                pkt.circleState(),
                pkt.insightStage(),
                pkt.preparingSkillId(),
                serverTick
        ));
        return pkt;
    }

    public static S2cPvpInsightSnapshot clearPacket(long serverTick, long episodeGenId, long circleId) {
        return new S2cPvpInsightSnapshot(
                JointMotionSchema.SCHEMA_VERSION,
                serverTick,
                episodeGenId,
                null,
                0,
                -1.0f,
                0,
                -1,
                -1,
                "",
                circleId,
                CombatChannelConstants.CIRCLE_ENDED,
                0f, 0f, 0f, 0f
        );
    }

    private UUID resolveObservedTargetInCircle(UUID observerId, PvpCircleState circle) {
        UUID preferred = observerPreferredTarget.get(observerId);
        if (preferred != null && !preferred.equals(observerId) && circle.hasParticipant(preferred)) {
            return preferred;
        }
        double[] obsPos = engine.getWorldPosition(observerId);
        UUID best = null;
        double bestDistSq = Double.POSITIVE_INFINITY;
        for (UUID m : circle.participantsView()) {
            if (m.equals(observerId)) {
                continue;
            }
            if (obsPos == null || obsPos.length < 3) {
                return m;
            }
            double[] mPos = engine.getWorldPosition(m);
            if (mPos == null || mPos.length < 3) {
                if (best == null) best = m;
                continue;
            }
            double dx = mPos[0] - obsPos[0];
            double dz = mPos[2] - obsPos[2];
            double d2 = dx * dx + dz * dz;
            if (d2 < bestDistSq) {
                bestDistSq = d2;
                best = m;
            }
        }
        return best;
    }

    private String resolvePreparingSkillId(UUID targetId) {
        if (engine.isCriticallyStaggered(targetId)) {
            return "";
        }
        ActiveAttackState atk = engine.getActiveAttack(targetId);
        if (atk == null || atk.kind() != AttackKind.SKILL || atk.skillDef() == null) {
            return "";
        }
        MotionPhase phase = JointPoseEvaluator.phaseForClip(atk.clipId(), atk.clipTick());
        if (phase == MotionPhase.RECOVERY || phase == MotionPhase.CANCELLED) {
            return "";
        }
        if (atk.awaitingGesture()) {
            return atk.skillDef().skillId();
        }
        if (atk.resolvedSkillForm() != null) {
            return atk.skillDef().skillId() + ":" + atk.resolvedSkillForm().name();
        }
        return atk.clipId();
    }

    private float resolveTargetHpRatio(UUID targetId) {
        if (profileService.hasPersistedProfile(targetId)) {
            PlayerRpgProfile p = profileService.createOrLoad(targetId);
            double max = Math.max(1.0, p.humanMaxHp());
            return (float) Math.max(0.0, Math.min(1.0, p.getCurrentHp() / max));
        }
        double[] npc = npcHpLookup.hpAndMax(targetId);
        if (npc != null && npc.length >= 2 && npc[1] > 0.0) {
            return (float) Math.max(0.0, Math.min(1.0, npc[0] / npc[1]));
        }
        return 1.0f;
    }

    private CombatStatSnapshot snapshotSafe(UUID entityId) {
        if (entityId == null) {
            return CombatStatSnapshot.baseline();
        }
        if (profileService.hasPersistedProfile(entityId) || engine.statService().hasNpcStatSheet(entityId)) {
            return engine.statService().snapshot(entityId);
        }
        return CombatStatSnapshot.baseline();
    }

    public void onPlayerDisconnect(UUID id) {
        if (id != null) {
            observerPreferredTarget.remove(id);
            lastEmittedByObserver.remove(id);
        }
    }

    public void onEpisodeReset() {
        observerPreferredTarget.clear();
        lastEmittedByObserver.clear();
    }
}
