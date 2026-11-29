package com.isekai.combat.client.mixin;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.input.CombatInputController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Native GLFW MouseHandler hooks for:
 * 1) Wheel up/down gear shifts with hotbar scroll suppression
 * 2) MB4/MB5 side button gear/combat binds
 * 3) Real-time mouse-delta blade curve & skill gesture capture
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Shadow
    private double accumulatedDX;

    @Shadow
    private double accumulatedDY;

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void isekai$onMouseScroll(long window, double xOffset, double yOffset, CallbackInfo ci) {
        if (this.minecraft == null || this.minecraft.getWindow() == null || window != this.minecraft.getWindow().getWindow()) {
            return;
        }
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null) {
            return;
        }
        CombatInputController input = mod.getInputController();
        if (input != null && input.handleMouseScroll(this.minecraft, yOffset)) {
            ci.cancel();
        }
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void isekai$onMousePress(long window, int button, int action, int mods, CallbackInfo ci) {
        if (this.minecraft == null || this.minecraft.getWindow() == null || window != this.minecraft.getWindow().getWindow()) {
            return;
        }
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null) {
            return;
        }
        CombatInputController input = mod.getInputController();
        if (input != null && input.handleMouseButton(this.minecraft, button, action)) {
            ci.cancel();
        }
    }

    @Inject(method = "turnPlayer", at = @At("HEAD"))
    private void isekai$captureMouseCurveDelta(double deltaTime, CallbackInfo ci) {
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null || this.minecraft == null || this.minecraft.screen != null) {
            return;
        }
        CombatInputController input = mod.getInputController();
        if (input != null && input.isCurveOrGestureActive()) {
            double camScale = input.onPlayerMouseDelta(this.accumulatedDX, this.accumulatedDY);
            this.accumulatedDX *= camScale;
            this.accumulatedDY *= camScale;
        }
    }
}
