package com.isekai.combat.client.input;

import com.isekai.combat.client.config.CombatClientConfig.BindKind;
import com.isekai.combat.client.config.CombatClientConfig.InputBinding;
import com.isekai.combat.client.input.CombatKeybinds.Action;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.ui.V1DiagnosticScreen;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

/**
 * Full M4 + Stage 2 input controller wired directly to shared/ CombatChannelConstants:
 * - Rebindable Keyboard / Wheel / MB4 / MB5 gear & combat actions w/ hotbar scroll suppression
 * - Movement mask, jump hold ticks, directional dash, roll, draw/sheathe, fast thrust, skill
 * - Mouse-delta blade curve capture & 0.5..1.0s skill gesture direction capture
 * - Stage 2 F6/F7/F8/F9/F10 triggers preserved
 */
public final class CombatInputController {

    private final ClientSyncController syncController;
    private final CombatKeybinds keybinds;
    private Runnable menuOpener;

    private boolean prevAttackDown;
    private boolean prevUseDown;
    private boolean prevF6Down;
    private boolean prevF7Down;
    private boolean prevF8Down;
    private boolean prevF9Down;
    private boolean prevF10Down;

    private int jumpHoldTicks = 0;
    private int curveWindowTicks = 0;
    private int skillGestureTicks = 0;
    private boolean suppressSkillWindowThisTick = false;
    private float accumCurveYaw = 0.0f;
    private float accumCurvePitch = 0.0f;
    private float pendingCurveYaw = 0.0f;
    private float pendingCurvePitch = 0.0f;
    private float accumGestureX = 0.0f;
    private float accumGestureY = 0.0f;

    public CombatInputController(ClientSyncController syncController, CombatKeybinds keybinds) {
        this.syncController = syncController;
        this.keybinds = keybinds;
    }

    public void setMenuOpener(Runnable menuOpener) {
        this.menuOpener = menuOpener;
    }

    public CombatKeybinds keybinds() {
        return keybinds;
    }

    public boolean isCurveOrGestureActive() {
        return curveWindowTicks > 0 || skillGestureTicks > 0;
    }

    public boolean handleMouseScroll(Minecraft mc, double yOffset) {
        if (mc == null || mc.screen != null || mc.player == null || mc.player.isSpectator()) {
            return false;
        }
        Action matched = keybinds.matchWheel(yOffset);
        if (matched == null) {
            return false;
        }
        dispatchAction(mc, matched, true);
        return true;
    }

    public boolean handleMouseButton(Minecraft mc, int button, int action) {
        if (mc == null || mc.screen != null || mc.player == null || action != GLFW.GLFW_PRESS) {
            return false;
        }
        Action matched = keybinds.matchMouseButton(button);
        if (matched == null) {
            return false;
        }
        dispatchAction(mc, matched, false);
        return true;
    }

    public double onPlayerMouseDelta(double dx, double dy) {
        float sens = keybinds.config().curveSensitivity * 0.15f;
        if (curveWindowTicks > 0) {
            float nextYaw = clamp(accumCurveYaw + (float) (dx * sens), -45.0f, 45.0f);
            float nextPitch = clamp(accumCurvePitch + (float) (dy * sens), -35.0f, 35.0f);
            pendingCurveYaw += (nextYaw - accumCurveYaw);
            pendingCurvePitch += (nextPitch - accumCurvePitch);
            accumCurveYaw = nextYaw;
            accumCurvePitch = nextPitch;
            return 0.35;
        }
        if (skillGestureTicks > 0) {
            accumGestureX += (float) dx;
            accumGestureY += (float) dy;
            float nextYaw = clamp(accumCurveYaw + (float) (dx * sens * 0.75f), -45.0f, 45.0f);
            float nextPitch = clamp(accumCurvePitch + (float) (dy * sens * 0.75f), -35.0f, 35.0f);
            pendingCurveYaw += (nextYaw - accumCurveYaw);
            pendingCurvePitch += (nextPitch - accumCurvePitch);
            accumCurveYaw = nextYaw;
            accumCurvePitch = nextPitch;
            return 0.45;
        }
        return 1.0;
    }

    public void onClientTick(Minecraft mc) {
        if (mc == null || mc.player == null || mc.getWindow() == null) {
            return;
        }
        long handle = mc.getWindow().getWindow();
        boolean inWorldNoGui = (mc.screen == null);

        if (keybinds.pollKeyPressedEdge(Action.V1_MENU, handle)) {
            if (mc.screen instanceof V1DiagnosticScreen) {
                mc.setScreen(null);
            } else if (mc.screen == null && menuOpener != null) {
                menuOpener.run();
            }
            resetEdgeAndWindowState();
            return;
        }

        if (!inWorldNoGui) {
            resetEdgeAndWindowState();
            return;
        }

        int moveMask = computeMoveMask(mc);
        if (mc.options.keyJump.isDown()) {
            jumpHoldTicks = Math.min(255, jumpHoldTicks + 1);
        } else {
            jumpHoldTicks = 0;
        }

        for (Action a : Action.values()) {
            if (a == Action.V1_MENU) continue;
            if (keybinds.pollKeyPressedEdge(a, handle)) {
                dispatchAction(mc, a, false);
            }
        }

        boolean attackDown = mc.options.keyAttack.isDown();
        if (attackDown && !prevAttackDown) {
            triggerSlash(mc, moveMask);
        }
        prevAttackDown = attackDown;

        boolean useDown = mc.options.keyUse.isDown();
        if (useDown && !prevUseDown && syncController.combatState().isWeaponDrawn()) {
            int backFlag = (moveMask & CombatChannelConstants.MOVE_MASK_BACK) != 0
                    ? CombatChannelConstants.IN_FLAG_BACK_INPUT : 0;
            sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_DEFLECT_BACK, backFlag, false);
        }
        prevUseDown = useDown;

        boolean f6 = InputConstants.isKeyDown(handle, GLFW.GLFW_KEY_F6);
        if (f6 && !prevF6Down) {
            syncController.sendInputAction(CombatChannelConstants.ACTION_TEST_PELVIS_ROT, 0f, 0f);
        }
        prevF6Down = f6;

        boolean f7 = InputConstants.isKeyDown(handle, GLFW.GLFW_KEY_F7);
        if (f7 && !prevF7Down) {
            syncController.sendInputAction(CombatChannelConstants.ACTION_TEST_WRIST_ROT, 0f, 0f);
        }
        prevF7Down = f7;

        boolean f8 = InputConstants.isKeyDown(handle, GLFW.GLFW_KEY_F8);
        if (f8 && !prevF8Down) {
            syncController.toggleDebugOverlay();
        }
        prevF8Down = f8;

        boolean f9 = InputConstants.isKeyDown(handle, GLFW.GLFW_KEY_F9);
        if (f9 && !prevF9Down) {
            triggerSlash(mc, moveMask);
        }
        prevF9Down = f9;

        boolean f10 = InputConstants.isKeyDown(handle, GLFW.GLFW_KEY_F10);
        if (f10 && !prevF10Down) {
            syncController.injectPoseDriftForTest(mc, 2.0f);
        }
        prevF10Down = f10;

        if (curveWindowTicks > 0) {
            curveWindowTicks--;
            sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0, false);
            if (curveWindowTicks == 0) {
                accumCurveYaw = 0f;
                accumCurvePitch = 0f;
                pendingCurveYaw = 0f;
                pendingCurvePitch = 0f;
            }
        } else if (skillGestureTicks > 0) {
            if (suppressSkillWindowThisTick) {
                suppressSkillWindowThisTick = false;
            } else {
                boolean isFinalTick = (skillGestureTicks == 1);
                sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE,
                        CombatChannelConstants.IN_FLAG_LOCKON_SKILL, isFinalTick);
                skillGestureTicks--;
                if (skillGestureTicks == 0) {
                    accumCurveYaw = 0f;
                    accumCurvePitch = 0f;
                    pendingCurveYaw = 0f;
                    pendingCurvePitch = 0f;
                    accumGestureX = 0f;
                    accumGestureY = 0f;
                }
            }
        }
    }

    private void dispatchAction(Minecraft mc, Action action, boolean fromWheel) {
        ClientCombatState st = syncController.combatState();
        int moveMask = computeMoveMask(mc);
        int reboundMeta = computeReboundMeta(action, fromWheel);

        switch (action) {
            case SPEED_UP -> {
                stepLocalGearBufferPreview(st, +1, 0);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, +1, 0,
                        CombatChannelConstants.ACTION_NONE, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(0, moveMask), reboundMeta);
            }
            case SPEED_DOWN -> {
                stepLocalGearBufferPreview(st, -1, 0);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, -1, 0,
                        CombatChannelConstants.ACTION_NONE, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(0, moveMask), reboundMeta);
            }
            case POWER_UP -> {
                stepLocalGearBufferPreview(st, 0, +1);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, +1,
                        CombatChannelConstants.ACTION_NONE, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(0, moveMask), reboundMeta);
            }
            case POWER_DOWN -> {
                stepLocalGearBufferPreview(st, 0, -1);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, -1,
                        CombatChannelConstants.ACTION_NONE, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(0, moveMask), reboundMeta);
            }
            case DRAW_SHEATHE -> {
                boolean next = !st.isWeaponDrawn();
                st.setWeaponDrawn(next);
                syncController.vfxAudioPlayer().playDrawSheatheFoley(mc, next);
                int flag = CombatChannelConstants.IN_FLAG_DRAW_TOGGLE
                        | (next ? CombatChannelConstants.IN_FLAG_DRAW : CombatChannelConstants.IN_FLAG_SHEATHE);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, 0,
                        CombatChannelConstants.ACTION_TOGGLE_COMBAT, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(flag, moveMask), reboundMeta);
            }
            case FAST_THRUST -> {
                syncController.vfxAudioPlayer().playSwingFoley(mc, true);
                int drawFlag = !st.isWeaponDrawn() ? CombatChannelConstants.IN_FLAG_DRAW : 0;
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, 0,
                        CombatChannelConstants.ACTION_THRUST, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(drawFlag, moveMask), reboundMeta);
            }
            case SKILL -> {
                curveWindowTicks = 0;
                skillGestureTicks = 15; // 0.75s gesture window (0.5..1.0s)
                suppressSkillWindowThisTick = true;
                accumGestureX = 0f;
                accumGestureY = 0f;
                accumCurveYaw = 0f;
                accumCurvePitch = 0f;
                pendingCurveYaw = 0f;
                pendingCurvePitch = 0f;
                Entity nearest = findNearestFrontTarget(mc, 10.0);
                syncController.sendLockonQuery(
                        nearest != null ? nearest.getUUID() : null,
                        mc.player.getYRot(),
                        mc.player.getXRot(),
                        10.0f
                );
                int skillFlags = CombatChannelConstants.IN_FLAG_LOCKON_SKILL
                        | (!st.isWeaponDrawn() ? CombatChannelConstants.IN_FLAG_DRAW : 0);
                syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, 0,
                        CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(skillFlags, moveMask),
                        reboundMeta);
            }
            case DASH -> {
                int dashDir = computeDashDir(moveMask);
                syncController.sendInputFrame(moveMask, dashDir, jumpHoldTicks, 0, 0,
                        CombatChannelConstants.ACTION_NONE, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(CombatChannelConstants.IN_FLAG_DASH, moveMask), reboundMeta);
            }
            case ROLL -> {
                int dashDir = computeDashDir(moveMask);
                syncController.sendInputFrame(moveMask, dashDir, jumpHoldTicks, 0, 0,
                        CombatChannelConstants.ACTION_ROLL, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                        buildFlags(CombatChannelConstants.IN_FLAG_ROLL, moveMask), reboundMeta);
            }
            case V1_MENU -> {
                if (menuOpener != null) {
                    menuOpener.run();
                }
                resetEdgeAndWindowState();
            }
        }
    }

    public static void stepLocalGearBufferPreview(ClientCombatState st, int speedDelta, int powerDelta) {
        if (st == null || st.isCriticallyStaggered()) {
            return;
        }
        int nextSpeed = -1;
        int nextPower = -1;
        if (speedDelta != 0) {
            int baseSpeed = (st.getBufRemTicks() > 0 && st.getBufSpeedGear() >= 0)
                    ? st.getBufSpeedGear()
                    : st.getSpeedGear();
            nextSpeed = Math.max(0, Math.min(3, baseSpeed + speedDelta));
        }
        if (powerDelta != 0) {
            int basePower = (st.getBufRemTicks() > 0 && st.getBufPowerGear() >= 0)
                    ? st.getBufPowerGear()
                    : st.getPowerGear();
            nextPower = Math.max(0, Math.min(3, basePower + powerDelta));
        }
        if (nextSpeed >= 0 || nextPower >= 0) {
            st.triggerLocalGearBufferPreview(nextSpeed, nextPower, 4);
        }
    }

    private void resetEdgeAndWindowState() {
        prevAttackDown = false;
        prevUseDown = false;
        prevF6Down = false;
        prevF7Down = false;
        prevF8Down = false;
        prevF9Down = false;
        prevF10Down = false;
        jumpHoldTicks = 0;
        curveWindowTicks = 0;
        skillGestureTicks = 0;
        suppressSkillWindowThisTick = false;
        accumCurveYaw = 0.0f;
        accumCurvePitch = 0.0f;
        accumGestureX = 0.0f;
        accumGestureY = 0.0f;
    }

    private int computeReboundMeta(Action action, boolean fromWheel) {
        InputBinding b = keybinds.getBinding(action);
        int meta = 0;
        if (fromWheel || b.kind == BindKind.WHEEL_UP || b.kind == BindKind.WHEEL_DOWN) {
            if (action == Action.SPEED_UP || action == Action.SPEED_DOWN) {
                meta |= CombatChannelConstants.REBOUND_SPEED_WHEEL;
            } else {
                meta |= CombatChannelConstants.REBOUND_POWER_WHEEL;
            }
        } else if (b.kind == BindKind.MOUSE_BUTTON) {
            meta |= CombatChannelConstants.REBOUND_SIDE_BUTTON;
        } else if (b.kind == BindKind.KEY) {
            meta |= CombatChannelConstants.REBOUND_CUSTOM_KEY;
        }
        return meta;
    }

    private void triggerSlash(Minecraft mc, int moveMask) {
        curveWindowTicks = 5;
        accumCurveYaw = 0f;
        accumCurvePitch = 0f;
        pendingCurveYaw = 0f;
        pendingCurvePitch = 0f;
        syncController.vfxAudioPlayer().playSwingFoley(mc, false);
        sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_SLASH, 0, false);
    }

    private void sendCombatFrame(
            int moveMask,
            int dashDir,
            int speedCmd,
            int powerCmd,
            int attackAction,
            int extraFlags,
            boolean finalGestureTick
    ) {
        int gestureDir = quantizeGestureDir(accumGestureX, skillGestureTicks, finalGestureTick);
        float deltaYaw = pendingCurveYaw;
        float deltaPitch = pendingCurvePitch;
        pendingCurveYaw = 0f;
        pendingCurvePitch = 0f;
        syncController.sendInputFrame(
                moveMask,
                dashDir,
                jumpHoldTicks,
                speedCmd,
                powerCmd,
                attackAction,
                deltaYaw,
                deltaPitch,
                gestureDir,
                buildFlags(extraFlags, moveMask),
                0
        );
    }

    public static int buildFlags(int extra, int moveMask) {
        int flags = extra;
        if ((moveMask & CombatChannelConstants.MOVE_MASK_BACK) != 0) {
            flags |= CombatChannelConstants.IN_FLAG_BACK_INPUT;
        }
        if ((moveMask & CombatChannelConstants.MOVE_MASK_JUMP) != 0) {
            flags |= CombatChannelConstants.IN_FLAG_JUMP;
        }
        return flags;
    }

    private static int computeMoveMask(Minecraft mc) {
        int m = 0;
        if (mc.options.keyUp.isDown()) m |= CombatChannelConstants.MOVE_MASK_FORWARD;
        if (mc.options.keyDown.isDown()) m |= CombatChannelConstants.MOVE_MASK_BACK;
        if (mc.options.keyLeft.isDown()) m |= CombatChannelConstants.MOVE_MASK_LEFT;
        if (mc.options.keyRight.isDown()) m |= CombatChannelConstants.MOVE_MASK_RIGHT;
        if (mc.options.keySprint.isDown()) m |= CombatChannelConstants.MOVE_MASK_SPRINT;
        if (mc.options.keyJump.isDown()) m |= CombatChannelConstants.MOVE_MASK_JUMP;
        if (mc.options.keyShift.isDown()) m |= CombatChannelConstants.MOVE_MASK_SNEAK;
        return m;
    }

    private static int computeDashDir(int moveMask) {
        boolean f = (moveMask & CombatChannelConstants.MOVE_MASK_FORWARD) != 0;
        boolean b = (moveMask & CombatChannelConstants.MOVE_MASK_BACK) != 0;
        boolean l = (moveMask & CombatChannelConstants.MOVE_MASK_LEFT) != 0;
        boolean r = (moveMask & CombatChannelConstants.MOVE_MASK_RIGHT) != 0;
        if (f && l) return CombatChannelConstants.DASH_FWD_LEFT;
        if (f && r) return CombatChannelConstants.DASH_FWD_RIGHT;
        if (b && l) return CombatChannelConstants.DASH_BACK_LEFT;
        if (b && r) return CombatChannelConstants.DASH_BACK_RIGHT;
        if (b) return CombatChannelConstants.DASH_BACK;
        if (l) return CombatChannelConstants.DASH_LEFT;
        if (r) return CombatChannelConstants.DASH_RIGHT;
        return CombatChannelConstants.DASH_FORWARD;
    }

    public static int quantizeGestureDir(float gx, int remainingTicks, boolean isFinalTick) {
        if (remainingTicks <= 0) {
            return CombatChannelConstants.GESTURE_NONE;
        }
        if (gx < -12.0f) return CombatChannelConstants.GESTURE_LEFT;
        if (gx > 12.0f) return CombatChannelConstants.GESTURE_RIGHT;
        return isFinalTick ? CombatChannelConstants.GESTURE_DEFAULT : CombatChannelConstants.GESTURE_NONE;
    }

    // Pure-Java test hooks allowing deterministic unit testing without a live Minecraft window
    public void beginCurveWindowForTest(int ticks) {
        this.curveWindowTicks = Math.max(0, ticks);
        this.accumCurveYaw = 0f;
        this.accumCurvePitch = 0f;
        this.pendingCurveYaw = 0f;
        this.pendingCurvePitch = 0f;
    }

    public void beginSkillWindowForTest(int ticks) {
        this.skillGestureTicks = Math.max(0, ticks);
        this.suppressSkillWindowThisTick = false;
        this.accumGestureX = 0f;
        this.accumGestureY = 0f;
        this.accumCurveYaw = 0f;
        this.accumCurvePitch = 0f;
        this.pendingCurveYaw = 0f;
        this.pendingCurvePitch = 0f;
    }

    public void dispatchSkillTriggerForTest(int moveMask, boolean weaponDrawn) {
        this.curveWindowTicks = 0;
        this.skillGestureTicks = 15;
        this.suppressSkillWindowThisTick = true;
        this.accumGestureX = 0f;
        this.accumGestureY = 0f;
        this.accumCurveYaw = 0f;
        this.accumCurvePitch = 0f;
        this.pendingCurveYaw = 0f;
        this.pendingCurvePitch = 0f;
        int skillFlags = CombatChannelConstants.IN_FLAG_LOCKON_SKILL
                | (!weaponDrawn ? CombatChannelConstants.IN_FLAG_DRAW : 0);
        syncController.sendInputFrame(moveMask, CombatChannelConstants.DASH_NONE, jumpHoldTicks, 0, 0,
                CombatChannelConstants.ACTION_SKILL, 0f, 0f, CombatChannelConstants.GESTURE_NONE,
                buildFlags(skillFlags, moveMask), 0);
    }

    public void tickClientWindowStepForTest(int moveMask) {
        if (curveWindowTicks > 0) {
            curveWindowTicks--;
            sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0, false);
            if (curveWindowTicks == 0) {
                accumCurveYaw = 0f;
                accumCurvePitch = 0f;
                pendingCurveYaw = 0f;
                pendingCurvePitch = 0f;
            }
        } else if (skillGestureTicks > 0) {
            if (suppressSkillWindowThisTick) {
                suppressSkillWindowThisTick = false;
            } else {
                boolean isFinalTick = (skillGestureTicks == 1);
                sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE,
                        CombatChannelConstants.IN_FLAG_LOCKON_SKILL, isFinalTick);
                skillGestureTicks--;
                if (skillGestureTicks == 0) {
                    accumCurveYaw = 0f;
                    accumCurvePitch = 0f;
                    pendingCurveYaw = 0f;
                    pendingCurvePitch = 0f;
                    accumGestureX = 0f;
                    accumGestureY = 0f;
                }
            }
        }
    }

    public void tickCombatInputForTest(int moveMask) {
        if (curveWindowTicks > 0) {
            curveWindowTicks--;
            sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE, 0, false);
            if (curveWindowTicks == 0) {
                accumCurveYaw = 0f;
                accumCurvePitch = 0f;
                pendingCurveYaw = 0f;
                pendingCurvePitch = 0f;
            }
        } else if (skillGestureTicks > 0) {
            if (suppressSkillWindowThisTick) {
                suppressSkillWindowThisTick = false;
            } else {
                boolean isFinalTick = (skillGestureTicks == 1);
                sendCombatFrame(moveMask, 0, 0, 0, CombatChannelConstants.ACTION_NONE,
                        CombatChannelConstants.IN_FLAG_LOCKON_SKILL, isFinalTick);
                skillGestureTicks--;
                if (skillGestureTicks == 0) {
                    accumCurveYaw = 0f;
                    accumCurvePitch = 0f;
                    pendingCurveYaw = 0f;
                    pendingCurvePitch = 0f;
                    accumGestureX = 0f;
                    accumGestureY = 0f;
                }
            }
        }
    }

    private static Entity findNearestFrontTarget(Minecraft mc, double maxRange) {
        if (mc.player == null || mc.level == null) {
            return null;
        }
        Vec3 eye = mc.player.getEyePosition(1.0f);
        Vec3 look = mc.player.getLookAngle();
        Entity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || !(e instanceof LivingEntity le) || !le.isAlive()) {
                continue;
            }
            Vec3 to = e.position().add(0.0, e.getBbHeight() * 0.5, 0.0).subtract(eye);
            double dist = to.length();
            if (dist < 0.5 || dist > maxRange) {
                continue;
            }
            double dot = to.normalize().dot(look);
            if (dot < 0.45) {
                continue;
            }
            double score = dist * (1.5 - dot);
            if (score < bestScore) {
                bestScore = score;
                best = e;
            }
        }
        return best;
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
