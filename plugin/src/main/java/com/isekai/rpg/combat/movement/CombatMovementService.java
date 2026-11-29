package com.isekai.rpg.combat.movement;

import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.gear.GearStaminaService;
import com.isekai.rpg.combat.movement.CombatMovementState.AttackPosture;
import com.isekai.rpg.combat.movement.CombatMovementState.Posture;
import com.isekai.rpg.combat.stat.CombatStatSnapshot;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java directional movement, variable tap/hold jump, directional dash (-1 speed gear),
 * bidirectional dash<->jump linking, consecutive dash push-off gate, and attack posture classifier (B3, B4).
 */
public final class CombatMovementService {

    public record ActionOutcome(boolean accepted, String reason, Posture posture) {
    }

    private final Map<UUID, CombatMovementState> states = new ConcurrentHashMap<>();

    public CombatMovementState getOrCreate(UUID entityId) {
        return states.computeIfAbsent(entityId, CombatMovementState::new);
    }

    public CombatMovementState get(UUID entityId) {
        return entityId == null ? null : states.get(entityId);
    }

    public ActionOutcome tryStartDash(
            UUID entityId,
            int dashDir,
            float yawDeg,
            int moveMask,
            CombatStatSnapshot stats,
            GearStaminaService gearService,
            boolean staggered
    ) {
        CombatMovementState st = getOrCreate(entityId);
        if (staggered) {
            return new ActionOutcome(false, "STAGGERED", st.posture());
        }
        if (dashDir <= CombatChannelConstants.DASH_NONE || dashDir > CombatChannelConstants.DASH_BACK_RIGHT) {
            return new ActionOutcome(false, "INVALID_DASH_DIR", st.posture());
        }
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        if (!gearService.canDash(entityId, s)) {
            return new ActionOutcome(false, "INSUFFICIENT_OR_ZERO_STAMINA", st.posture());
        }

        // Jump -> Dash link while airborne
        if (!st.grounded() || st.posture() == Posture.AIRBORNE_JUMP || st.posture() == Posture.DASH_TO_JUMP_LINK) {
            st.queueJumpToDash(dashDir, yawDeg);
            st.setPosture(Posture.JUMP_TO_DASH_QUEUED);
            st.setLinkTicksRemaining(4);
            return new ActionOutcome(true, "JUMP_TO_DASH_QUEUED", st.posture());
        }

        // Consecutive dash requires landing + push-off recovery
        if (st.posture() == Posture.DASH_BURST || st.dashPushOffCooldown() > 0) {
            return new ActionOutcome(false, "DASH_PUSH_OFF_COOLDOWN", st.posture());
        }

        int launchGear = gearService.consumeDashAndLowerSpeedGear(entityId, s);
        if (launchGear < 0) {
            return new ActionOutcome(false, "INSUFFICIENT_OR_ZERO_STAMINA", st.posture());
        }

        applyDashBurst(st, dashDir, yawDeg, launchGear, s);
        return new ActionOutcome(true, "DASH_STARTED", st.posture());
    }

    public ActionOutcome tryStartJump(
            UUID entityId,
            int moveMask,
            int jumpHoldTicks,
            float yawDeg,
            CombatStatSnapshot stats,
            GearStaminaService gearService,
            boolean staggered
    ) {
        CombatMovementState st = getOrCreate(entityId);
        if (staggered) {
            return new ActionOutcome(false, "STAGGERED", st.posture());
        }
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();
        boolean hold = jumpHoldTicks >= 2;
        int clampedHold = Math.max(0, Math.min(6, jumpHoldTicks));
        double strBonus = Math.max(0.0, s.str() - 10.0) * 0.004;
        double vy = hold
                ? (0.42 + 0.03 * clampedHold + strBonus)
                : (0.36 + strBonus);

        // Dash -> Jump link preserves 100% of dash horizontal velocity
        if (st.posture() == Posture.DASH_BURST || st.posture() == Posture.DASH_DECEL) {
            st.setPosture(Posture.DASH_TO_JUMP_LINK);
            st.setGrounded(false);
            st.setYOffset(Math.max(0.05, st.yOffset()));
            st.setVelocity(st.vx(), vy, st.vz());
            st.setDashBurstRemaining(0);
            st.setDashDecelRemaining(0);
            st.setLinkTicksRemaining(CombatBalanceConfig.DASH_TO_JUMP_LINK_TICKS);
            st.setLastJumpHoldTicks(clampedHold);
            st.setLastJumpWasHold(hold);
            st.setPendingPaperImpulse(st.vx(), st.vy(), st.vz(), Posture.DASH_TO_JUMP_LINK);
            return new ActionOutcome(true, "DASH_TO_JUMP_LINKED", st.posture());
        }

        if (!st.grounded()) {
            return new ActionOutcome(false, "NOT_GROUNDED", st.posture());
        }

        double[] dir = moveVectorFromMask(moveMask, yawDeg);
        double gearMoveMult = gearService != null ? gearService.moveSpeedMultiplier(entityId, s) : 1.0;
        double baseSpeed = 0.22 * gearMoveMult;
        double horizBoost = hold ? 0.95 : 1.15;
        st.setGrounded(false);
        st.setYOffset(0.05);
        st.setVelocity(dir[0] * baseSpeed * horizBoost, vy, dir[1] * baseSpeed * horizBoost);
        st.setPosture(Posture.AIRBORNE_JUMP);
        st.setLastJumpHoldTicks(clampedHold);
        st.setLastJumpWasHold(hold);
        return new ActionOutcome(true, hold ? "HOLD_JUMP" : "TAP_JUMP", st.posture());
    }

    public ActionOutcome tryStartRoll(UUID entityId, int moveMask, float yawDeg, boolean staggered) {
        CombatMovementState st = getOrCreate(entityId);
        if (staggered) {
            return new ActionOutcome(false, "STAGGERED", st.posture());
        }
        if (!st.grounded()) {
            return new ActionOutcome(false, "NOT_GROUNDED", st.posture());
        }
        double[] dir = moveVectorFromMask(moveMask, yawDeg);
        if (dir[0] == 0.0 && dir[1] == 0.0) {
            dir = forwardUnit(yawDeg);
        }
        st.setVelocity(dir[0] * 0.42, st.vy(), dir[1] * 0.42);
        st.setRollRemaining(CombatBalanceConfig.ROLL_DURATION_TICKS);
        st.setPosture(Posture.ROLLING);
        st.setPendingPaperImpulse(st.vx(), st.vy(), st.vz(), Posture.ROLLING);
        return new ActionOutcome(true, "ROLL_STARTED", st.posture());
    }

    public void tickMovement(
            UUID entityId,
            int moveMask,
            float yawDeg,
            GearStaminaService gearService,
            CombatStatSnapshot stats,
            boolean staggered
    ) {
        CombatMovementState st = getOrCreate(entityId);
        CombatStatSnapshot s = stats != null ? stats : CombatStatSnapshot.baseline();

        if (staggered) {
            st.setVelocity(st.vx() * 0.3, st.vy(), st.vz() * 0.3);
            st.setDashBurstRemaining(0);
            st.setRollRemaining(0);
            st.clearQueuedJumpToDash();
            st.clearPendingPaperImpulse();
            if (st.grounded()) {
                st.setPosture(Posture.GROUNDED);
            }
            return;
        }

        if (st.dashPushOffCooldown() > 0 && st.grounded()) {
            st.setDashPushOffCooldown(st.dashPushOffCooldown() - 1);
        }
        if (st.postRollGraceRemaining() > 0) {
            st.setPostRollGraceRemaining(st.postRollGraceRemaining() - 1);
        }
        if (st.postJumpGraceRemaining() > 0) {
            st.setPostJumpGraceRemaining(st.postJumpGraceRemaining() - 1);
        }

        // Advance airborne vertical kinematics
        if (!st.grounded()) {
            double nextY = st.yOffset() + st.vy();
            double nextVy = st.vy() - 0.08;
            if (nextY <= 0.0) {
                st.setYOffset(0.0);
                st.setVelocity(st.vx() * 0.75, 0.0, st.vz() * 0.75);
                st.setGrounded(true);
                st.setPostJumpGraceRemaining(CombatBalanceConfig.POST_JUMP_GRACE_TICKS);
                if (st.posture() == Posture.JUMP_TO_DASH_QUEUED && st.queuedJumpToDashDir() > 0) {
                    int qDir = st.queuedJumpToDashDir();
                    float qYaw = st.queuedJumpToDashYaw();
                    st.clearQueuedJumpToDash();
                    int launchGear = gearService != null ? gearService.consumeDashAndLowerSpeedGear(entityId, s) : -1;
                    if (launchGear >= 0) {
                        applyDashBurst(st, qDir, qYaw, launchGear, s);
                        return;
                    }
                }
                st.setPosture(Posture.POST_JUMP_GRACE);
                return;
            } else {
                st.setYOffset(nextY);
                st.setVelocity(st.vx(), nextVy, st.vz());
            }
        }

        switch (st.posture()) {
            case DASH_BURST -> {
                int rem = st.dashBurstRemaining() - 1;
                if (rem <= 0) {
                    st.setDashBurstRemaining(0);
                    st.setDashDecelRemaining(CombatBalanceConfig.DASH_DECEL_TICKS);
                    st.setDashPushOffCooldown(CombatBalanceConfig.DASH_PUSH_OFF_COOLDOWN_TICKS);
                    st.setPosture(Posture.DASH_DECEL);
                } else {
                    st.setDashBurstRemaining(rem);
                }
            }
            case DASH_DECEL -> {
                double loweredMoveMult = gearService != null ? gearService.moveSpeedMultiplier(entityId, s) : 1.0;
                double targetCruise = 0.22 * loweredMoveMult;
                double curHoriz = st.horizontalSpeed();
                if (curHoriz > targetCruise && curHoriz > 1e-6) {
                    double decelSpeed = Math.max(targetCruise, curHoriz * 0.65);
                    double scale = decelSpeed / curHoriz;
                    st.setVelocity(st.vx() * scale, st.vy(), st.vz() * scale);
                }
                int rem = st.dashDecelRemaining() - 1;
                if (rem <= 0) {
                    st.setDashDecelRemaining(0);
                    st.setPosture(classifyGroundPosture(moveMask));
                } else {
                    st.setDashDecelRemaining(rem);
                }
            }
            case DASH_TO_JUMP_LINK -> {
                int rem = st.linkTicksRemaining() - 1;
                if (rem <= 0) {
                    st.setLinkTicksRemaining(0);
                    st.setPosture(Posture.AIRBORNE_JUMP);
                } else {
                    st.setLinkTicksRemaining(rem);
                }
            }
            case ROLLING -> {
                int rem = st.rollRemaining() - 1;
                if (rem <= 0) {
                    st.setRollRemaining(0);
                    st.setPostRollGraceRemaining(CombatBalanceConfig.POST_ROLL_GRACE_TICKS);
                    st.setPosture(Posture.POST_ROLL_GRACE);
                } else {
                    st.setRollRemaining(rem);
                }
            }
            case POST_ROLL_GRACE -> {
                if (st.postRollGraceRemaining() <= 0) {
                    st.setPosture(classifyGroundPosture(moveMask));
                }
            }
            case POST_JUMP_GRACE -> {
                if (st.postJumpGraceRemaining() <= 0) {
                    st.setPosture(classifyGroundPosture(moveMask));
                }
            }
            case AIRBORNE_JUMP, JUMP_TO_DASH_QUEUED -> {
                // Handled by airborne landing logic above
            }
            default -> {
                double[] dir = moveVectorFromMask(moveMask, yawDeg);
                double moveMult = gearService != null ? gearService.moveSpeedMultiplier(entityId, s) : 1.0;
                double sprintMult = (moveMask & CombatChannelConstants.MOVE_MASK_SPRINT) != 0 ? 1.30 : 1.0;
                double base = 0.22 * moveMult * sprintMult;
                st.setVelocity(dir[0] * base, 0.0, dir[1] * base);
                st.setPosture(classifyGroundPosture(moveMask));
            }
        }
    }

    public AttackPosture classifyAttackPosture(UUID entityId, int moveMask) {
        CombatMovementState st = getOrCreate(entityId);
        if (st.posture() == Posture.DASH_BURST || st.posture() == Posture.DASH_DECEL) {
            return AttackPosture.POST_DASH;
        }
        if (!st.grounded()
                || st.posture() == Posture.AIRBORNE_JUMP
                || st.posture() == Posture.DASH_TO_JUMP_LINK
                || st.posture() == Posture.POST_JUMP_GRACE
                || st.postJumpGraceRemaining() > 0) {
            return AttackPosture.POST_JUMP;
        }
        if (st.posture() == Posture.POST_ROLL_GRACE || st.postRollGraceRemaining() > 0) {
            return AttackPosture.POST_ROLL;
        }
        if ((moveMask & CombatChannelConstants.MOVE_MASK_SPRINT) != 0) {
            return AttackPosture.SPRINTING;
        }
        if ((moveMask & (CombatChannelConstants.MOVE_MASK_FORWARD
                | CombatChannelConstants.MOVE_MASK_BACK
                | CombatChannelConstants.MOVE_MASK_LEFT
                | CombatChannelConstants.MOVE_MASK_RIGHT)) != 0) {
            return AttackPosture.WALKING;
        }
        return AttackPosture.STANDING;
    }

    public CombatMovementState.PaperImpulse consumePendingPaperImpulse(UUID entityId) {
        CombatMovementState st = entityId == null ? null : states.get(entityId);
        return st == null ? null : st.consumePendingPaperImpulse();
    }

    public boolean isTransitionLocked(UUID entityId) {
        CombatMovementState st = states.get(entityId);
        if (st == null) {
            return false;
        }
        return st.posture() == Posture.DASH_BURST || st.posture() == Posture.ROLLING;
    }

    public void resetForEpisode(UUID entityId) {
        CombatMovementState st = states.get(entityId);
        if (st != null) {
            st.reset();
        }
    }

    public void resetAllForEpisode() {
        for (CombatMovementState st : states.values()) {
            st.reset();
        }
    }

    public void remove(UUID entityId) {
        if (entityId != null) {
            states.remove(entityId);
        }
    }

    /**
     * Immediately cancels active movement bursts (dash, roll, queued jump->dash, pending impulse)
     * upon entering Critical Stagger (C4).
     */
    public void cancelActiveBurstsOnStagger(UUID entityId) {
        CombatMovementState st = entityId == null ? null : states.get(entityId);
        if (st == null) {
            return;
        }
        st.setVelocity(0.0, Math.min(0.0, st.vy()), 0.0);
        st.setDashBurstRemaining(0);
        st.setDashDecelRemaining(0);
        st.setRollRemaining(0);
        st.setLinkTicksRemaining(0);
        st.clearQueuedJumpToDash();
        st.clearPendingPaperImpulse();
        if (st.grounded()) {
            st.setPosture(Posture.GROUNDED);
        }
    }

    /**
     * Applies a physical pushback impulse (e.g. weaker side pushed back on Power Overwhelm clash) (C2).
     */
    public void applyPushbackImpulse(UUID entityId, double dirX, double dirZ, double magnitude) {
        if (entityId == null || !Double.isFinite(magnitude) || magnitude <= 0.0) {
            return;
        }
        double len = Math.hypot(dirX, dirZ);
        double nx = len > 1e-6 ? (dirX / len) : 0.0;
        double nz = len > 1e-6 ? (dirZ / len) : -1.0;
        double speed = Math.min(0.85, magnitude * 0.25);
        CombatMovementState st = getOrCreate(entityId);
        st.setVelocity(nx * speed, Math.max(st.vy(), 0.12), nz * speed);
        st.setPendingPaperImpulse(st.vx(), st.vy(), st.vz(), st.posture());
    }

    private static void applyDashBurst(
            CombatMovementState st,
            int dashDir,
            float yawDeg,
            int launchSpeedGear,
            CombatStatSnapshot stats
    ) {
        double dirMult = switch (dashDir) {
            case CombatChannelConstants.DASH_FORWARD -> 1.00;
            case CombatChannelConstants.DASH_FWD_LEFT, CombatChannelConstants.DASH_FWD_RIGHT -> 0.90;
            case CombatChannelConstants.DASH_LEFT, CombatChannelConstants.DASH_RIGHT -> 0.78;
            case CombatChannelConstants.DASH_BACK, CombatChannelConstants.DASH_BACK_LEFT, CombatChannelConstants.DASH_BACK_RIGHT -> 0.72;
            default -> 0.80;
        };
        double agiBonus = Math.max(0.0, stats.effectiveCombatAgi() - 10.0) * 0.008;
        double speed = (0.65 + launchSpeedGear * 0.18 + agiBonus) * dirMult;
        double[] dir = dashUnit(dashDir, yawDeg);
        st.setDashDir(dashDir);
        st.setLaunchSpeedGear(launchGearClamp(launchSpeedGear));
        st.setVelocity(dir[0] * speed, 0.0, dir[1] * speed);
        st.setDashBurstRemaining(CombatBalanceConfig.DASH_BURST_TICKS);
        st.setDashDecelRemaining(0);
        st.setPosture(Posture.DASH_BURST);
        st.setPendingPaperImpulse(st.vx(), st.vy(), st.vz(), Posture.DASH_BURST);
    }

    private static int launchGearClamp(int g) {
        return Math.max(0, Math.min(CombatBalanceConfig.MAX_GEAR_TIER, g));
    }

    private static Posture classifyGroundPosture(int moveMask) {
        if ((moveMask & CombatChannelConstants.MOVE_MASK_SPRINT) != 0) {
            return Posture.SPRINTING;
        }
        if ((moveMask & 0x0F) != 0) {
            return Posture.WALKING;
        }
        return Posture.GROUNDED;
    }

    private static double[] forwardUnit(float yawDeg) {
        double rad = Math.toRadians(yawDeg);
        return new double[]{-Math.sin(rad), Math.cos(rad)};
    }

    private static double[] moveVectorFromMask(int moveMask, float yawDeg) {
        double fwd = ((moveMask & CombatChannelConstants.MOVE_MASK_FORWARD) != 0 ? 1.0 : 0.0)
                - ((moveMask & CombatChannelConstants.MOVE_MASK_BACK) != 0 ? 1.0 : 0.0);
        double strafe = ((moveMask & CombatChannelConstants.MOVE_MASK_LEFT) != 0 ? 1.0 : 0.0)
                - ((moveMask & CombatChannelConstants.MOVE_MASK_RIGHT) != 0 ? 1.0 : 0.0);
        return localToWorldUnit(fwd, strafe, yawDeg);
    }

    private static double[] dashUnit(int dashDir, float yawDeg) {
        double fwd = switch (dashDir) {
            case CombatChannelConstants.DASH_FORWARD, CombatChannelConstants.DASH_FWD_LEFT, CombatChannelConstants.DASH_FWD_RIGHT -> 1.0;
            case CombatChannelConstants.DASH_BACK, CombatChannelConstants.DASH_BACK_LEFT, CombatChannelConstants.DASH_BACK_RIGHT -> -1.0;
            default -> 0.0;
        };
        double left = switch (dashDir) {
            case CombatChannelConstants.DASH_LEFT, CombatChannelConstants.DASH_FWD_LEFT, CombatChannelConstants.DASH_BACK_LEFT -> 1.0;
            case CombatChannelConstants.DASH_RIGHT, CombatChannelConstants.DASH_FWD_RIGHT, CombatChannelConstants.DASH_BACK_RIGHT -> -1.0;
            default -> 0.0;
        };
        return localToWorldUnit(fwd, left, yawDeg);
    }

    private static double[] localToWorldUnit(double fwd, double left, float yawDeg) {
        if (fwd == 0.0 && left == 0.0) {
            return new double[]{0.0, 0.0};
        }
        double rad = Math.toRadians(yawDeg);
        double fx = -Math.sin(rad);
        double fz = Math.cos(rad);
        // Right-handed MC: +Z forward (yaw=0), +X left
        double lx = Math.cos(rad);
        double lz = Math.sin(rad);
        double wx = fx * fwd + lx * left;
        double wz = fz * fwd + lz * left;
        double len = Math.hypot(wx, wz);
        return len > 1e-6 ? new double[]{wx / len, wz / len} : new double[]{0.0, 0.0};
    }
}
