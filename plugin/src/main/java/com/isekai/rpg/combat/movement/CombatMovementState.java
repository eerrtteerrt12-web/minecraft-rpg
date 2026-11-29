package com.isekai.rpg.combat.movement;

import java.util.UUID;

/**
 * Pure-Java movement, jump, dash, and dash<->jump link state per combatant (B3, B4).
 */
public final class CombatMovementState {

    public enum Posture {
        GROUNDED,
        WALKING,
        SPRINTING,
        ROLLING,
        POST_ROLL_GRACE,
        DASH_BURST,
        DASH_TO_JUMP_LINK,
        DASH_DECEL,
        AIRBORNE_JUMP,
        JUMP_TO_DASH_QUEUED,
        POST_JUMP_GRACE
    }

    public enum AttackPosture {
        STANDING,
        WALKING,
        POST_ROLL,
        SPRINTING,
        POST_DASH,
        POST_JUMP
    }

    public record PaperImpulse(double vx, double vy, double vz, Posture posture) {
    }

    private final UUID entityId;
    private Posture posture = Posture.GROUNDED;
    private boolean grounded = true;
    private double yOffset = 0.0;
    private double vx;
    private double vy;
    private double vz;
    private int dashDir;
    private int dashBurstRemaining;
    private int dashDecelRemaining;
    private int dashPushOffCooldown;
    private int launchSpeedGear;
    private int linkTicksRemaining;
    private int rollRemaining;
    private int postRollGraceRemaining;
    private int postJumpGraceRemaining;
    private int lastJumpHoldTicks;
    private boolean lastJumpWasHold;
    private int queuedJumpToDashDir;
    private float queuedJumpToDashYaw;
    private PaperImpulse pendingPaperImpulse;

    public CombatMovementState(UUID entityId) {
        this.entityId = entityId;
    }

    public UUID entityId() { return entityId; }
    public Posture posture() { return posture; }
    public void setPosture(Posture posture) { this.posture = posture; }
    public boolean grounded() { return grounded; }
    public void setGrounded(boolean grounded) { this.grounded = grounded; }
    public double yOffset() { return yOffset; }
    public void setYOffset(double yOffset) { this.yOffset = Math.max(0.0, yOffset); }
    public double vx() { return vx; }
    public double vy() { return vy; }
    public double vz() { return vz; }
    public void setVelocity(double vx, double vy, double vz) { this.vx = vx; this.vy = vy; this.vz = vz; }
    public double horizontalSpeed() { return Math.hypot(vx, vz); }
    public int dashDir() { return dashDir; }
    public void setDashDir(int dashDir) { this.dashDir = dashDir; }
    public int dashBurstRemaining() { return dashBurstRemaining; }
    public void setDashBurstRemaining(int ticks) { this.dashBurstRemaining = Math.max(0, ticks); }
    public int dashDecelRemaining() { return dashDecelRemaining; }
    public void setDashDecelRemaining(int ticks) { this.dashDecelRemaining = Math.max(0, ticks); }
    public int dashPushOffCooldown() { return dashPushOffCooldown; }
    public void setDashPushOffCooldown(int ticks) { this.dashPushOffCooldown = Math.max(0, ticks); }
    public int launchSpeedGear() { return launchSpeedGear; }
    public void setLaunchSpeedGear(int gear) { this.launchSpeedGear = gear; }
    public int linkTicksRemaining() { return linkTicksRemaining; }
    public void setLinkTicksRemaining(int ticks) { this.linkTicksRemaining = Math.max(0, ticks); }
    public int rollRemaining() { return rollRemaining; }
    public void setRollRemaining(int ticks) { this.rollRemaining = Math.max(0, ticks); }
    public int postRollGraceRemaining() { return postRollGraceRemaining; }
    public void setPostRollGraceRemaining(int ticks) { this.postRollGraceRemaining = Math.max(0, ticks); }
    public int postJumpGraceRemaining() { return postJumpGraceRemaining; }
    public void setPostJumpGraceRemaining(int ticks) { this.postJumpGraceRemaining = Math.max(0, ticks); }
    public int lastJumpHoldTicks() { return lastJumpHoldTicks; }
    public void setLastJumpHoldTicks(int ticks) { this.lastJumpHoldTicks = Math.max(0, ticks); }
    public boolean lastJumpWasHold() { return lastJumpWasHold; }
    public void setLastJumpWasHold(boolean hold) { this.lastJumpWasHold = hold; }
    public int queuedJumpToDashDir() { return queuedJumpToDashDir; }
    public float queuedJumpToDashYaw() { return queuedJumpToDashYaw; }
    public void queueJumpToDash(int dir, float yaw) { this.queuedJumpToDashDir = dir; this.queuedJumpToDashYaw = yaw; }
    public void clearQueuedJumpToDash() { this.queuedJumpToDashDir = 0; }
    public PaperImpulse peekPendingPaperImpulse() { return pendingPaperImpulse; }
    public void setPendingPaperImpulse(double vx, double vy, double vz, Posture posture) {
        this.pendingPaperImpulse = new PaperImpulse(vx, vy, vz, posture);
    }
    public PaperImpulse consumePendingPaperImpulse() {
        PaperImpulse out = this.pendingPaperImpulse;
        this.pendingPaperImpulse = null;
        return out;
    }
    public void clearPendingPaperImpulse() { this.pendingPaperImpulse = null; }

    public void reset() {
        this.posture = Posture.GROUNDED;
        this.grounded = true;
        this.yOffset = 0.0;
        this.vx = 0.0;
        this.vy = 0.0;
        this.vz = 0.0;
        this.dashDir = 0;
        this.dashBurstRemaining = 0;
        this.dashDecelRemaining = 0;
        this.dashPushOffCooldown = 0;
        this.launchSpeedGear = 0;
        this.linkTicksRemaining = 0;
        this.rollRemaining = 0;
        this.postRollGraceRemaining = 0;
        this.postJumpGraceRemaining = 0;
        this.lastJumpHoldTicks = 0;
        this.lastJumpWasHold = false;
        this.queuedJumpToDashDir = 0;
        this.pendingPaperImpulse = null;
    }
}
