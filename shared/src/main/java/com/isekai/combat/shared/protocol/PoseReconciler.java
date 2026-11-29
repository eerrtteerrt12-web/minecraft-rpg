package com.isekai.combat.shared.protocol;

import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.joint.MotionPhase;

/**
 * Pure-Java bounded pose reconciliation state machine shared between ClientSyncController and unit tests.
 * Smoothly advances clientClipTick on client ticks and converges any detected drift (> 0.25 ticks or phase
 * mismatch) within <= 3 authoritative pose updates.
 */
public final class PoseReconciler {

    public static final float DRIFT_THRESHOLD_TICKS = 0.25f;
    public static final float CONVERGED_EPSILON_TICKS = 0.05f;
    public static final int MAX_RECONCILE_UPDATES = 3;

    public record ReconcileStepResult(
            float newClientClipTick,
            MotionPhase newPhase,
            int reconcileUpdatesRemaining,
            int reconcileUpdatesUsed,
            boolean reconciledThisUpdate,
            boolean converged
    ) {
    }

    private PoseReconciler() {
    }

    public static float advanceClientClipTick(String clipId, float currentClipTick) {
        return advanceClientClipTick(clipId, currentClipTick, 1.0f);
    }

    public static float advanceClientClipTick(String clipId, float currentClipTick, float speedScale) {
        if (!Float.isFinite(currentClipTick)) {
            return 0.0f;
        }
        float step = (Float.isFinite(speedScale) && speedScale > 0.0f) ? speedScale : 1.0f;
        if (JointPoseEvaluator.CLIP_IDLE_STANCE.equals(clipId)) {
            return (currentClipTick + step) % 100.0f;
        }
        float maxTicks = JointPoseEvaluator.clipTotalTicks(clipId);
        return Math.min(maxTicks, currentClipTick + step);
    }

    public static ReconcileStepResult onAuthoritativeUpdate(
            String clipId,
            float currentClientClipTick,
            MotionPhase currentPhase,
            float serverClipTick,
            MotionPhase serverPhase,
            int currentRemaining,
            int currentUpdatesUsed
    ) {
        if (!Float.isFinite(serverClipTick)) {
            float safeClientTick = Float.isFinite(currentClientClipTick) ? currentClientClipTick : 0.0f;
            MotionPhase safePhase = currentPhase != null
                    ? currentPhase
                    : JointPoseEvaluator.phaseForClip(clipId, safeClientTick);
            return new ReconcileStepResult(safeClientTick, safePhase, 0, 0, false, false);
        }
        MotionPhase effectiveServerPhase = serverPhase != null
                ? serverPhase
                : JointPoseEvaluator.phaseForClip(clipId, serverClipTick);
        if (!Float.isFinite(currentClientClipTick)) {
            return new ReconcileStepResult(serverClipTick, effectiveServerPhase, 0, 1, true, true);
        }

        boolean isIdle = JointPoseEvaluator.CLIP_IDLE_STANCE.equals(clipId);
        float signedDiff = serverClipTick - currentClientClipTick;
        if (isIdle) {
            if (signedDiff > 50.0f) {
                signedDiff -= 100.0f;
            } else if (signedDiff < -50.0f) {
                signedDiff += 100.0f;
            }
        }
        float absDiff = Math.abs(signedDiff);
        boolean phaseMismatch = (currentPhase != effectiveServerPhase);

        if (absDiff <= DRIFT_THRESHOLD_TICKS && !phaseMismatch) {
            boolean wasReconciling = currentRemaining > 0;
            int used = wasReconciling ? currentUpdatesUsed : 0;
            return new ReconcileStepResult(serverClipTick, effectiveServerPhase, 0, used, wasReconciling, true);
        }

        int rem = currentRemaining <= 0 ? MAX_RECONCILE_UPDATES : currentRemaining;
        int used = currentRemaining <= 0 ? 1 : currentUpdatesUsed + 1;
        float nextTick;
        int nextRem;
        boolean converged = false;

        if (rem >= 3) {
            nextTick = currentClientClipTick + signedDiff * (1.0f / 3.0f);
            nextRem = 2;
        } else if (rem == 2) {
            nextTick = currentClientClipTick + signedDiff * 0.5f;
            nextRem = 1;
        } else {
            nextTick = serverClipTick;
            nextRem = 0;
            converged = true;
        }

        if (isIdle) {
            nextTick = ((nextTick % 100.0f) + 100.0f) % 100.0f;
        }

        MotionPhase nextPhase = (converged || effectiveServerPhase == MotionPhase.CANCELLED)
                ? effectiveServerPhase
                : JointPoseEvaluator.phaseForClip(clipId, nextTick);
        float remainingDiff = serverClipTick - nextTick;
        if (isIdle) {
            if (remainingDiff > 50.0f) {
                remainingDiff -= 100.0f;
            } else if (remainingDiff < -50.0f) {
                remainingDiff += 100.0f;
            }
        }
        if (!converged && Math.abs(remainingDiff) <= CONVERGED_EPSILON_TICKS && nextPhase == effectiveServerPhase) {
            nextTick = serverClipTick;
            nextRem = 0;
            converged = true;
            nextPhase = effectiveServerPhase;
        }

        return new ReconcileStepResult(nextTick, nextPhase, nextRem, used, true, converged);
    }
}
