package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.Mouse;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 01번 3.1·5장: 전투 모드에서 휠 = 속도 기어(핫바 안 바뀜). 휘기 창·형태 선택 동안 마우스 이동은 카메라 대신 칼로.
 */
@Mixin(Mouse.class)
public abstract class MouseMixin {
    @Shadow private double cursorDeltaX;
    @Shadow private double cursorDeltaY;

    @Inject(method = "onMouseButton", at = @At("HEAD"))
    private void isekai$button(long window, int button, int action, int mods, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (action == GLFW.GLFW_PRESS && mc.currentScreen == null) InputController.onRawPress(1, button, 0);
    }

    @Inject(method = "onMouseScroll", at = @At("HEAD"), cancellable = true)
    private void isekai$scroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.currentScreen == null && InputController.inCombat() && vertical != 0) {
            InputController.onScroll(vertical);
            ci.cancel();
        }
    }

    @Inject(method = "updateMouse", at = @At("HEAD"))
    private void isekai$captureForBlade(double timeDelta, CallbackInfo ci) {
        if (!InputController.capturingMouse()) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        double f = mc.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
        double g = f * f * f * 8.0;
        double yaw = cursorDeltaX * g * 0.15;
        double pitch = cursorDeltaY * g * 0.15 * (mc.options.getInvertYMouse().getValue() ? -1 : 1);
        InputController.captureMouse(yaw, pitch);
        cursorDeltaX = 0;
        cursorDeltaY = 0;
    }
}
