package com.isekai.combat.client.mixin;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.net.ClientCombatState;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.contextualbar.ContextualBarRenderer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Suppresses vanilla hearts, armor, food, XP bar/level, crosshair, and legacy server actionbar
 * when the dark-fantasy Isekai Combat HUD is active, while keeping the 9-slot hotbar intact.
 */
@Mixin(Gui.class)
public abstract class GuiMixin {

    private static boolean isCombatHudActive() {
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null) {
            return false;
        }
        return mod.getSyncController().isConnected()
                || mod.getCombatState().getShowcaseMode() != ClientCombatState.ShowcaseMode.OFF;
    }

    @Inject(method = "renderPlayerHealth", at = @At("HEAD"), cancellable = true)
    private void isekai$hideVanillaPlayerHealth(GuiGraphics graphics, CallbackInfo ci) {
        if (isCombatHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderVehicleHealth", at = @At("HEAD"), cancellable = true)
    private void isekai$hideVanillaVehicleHealth(GuiGraphics graphics, CallbackInfo ci) {
        if (isCombatHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
    private void isekai$hideVanillaCrosshair(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (isCombatHudActive()) {
            ci.cancel();
        }
    }

    @Inject(method = "renderOverlayMessage", at = @At("HEAD"), cancellable = true)
    private void isekai$hideVanillaOverlayMessage(GuiGraphics graphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        if (isCombatHudActive()) {
            ci.cancel();
        }
    }

    @Redirect(
            method = "renderHotbarAndDecorations",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;renderBackground(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V")
    )
    private void isekai$hideContextualBarBg(ContextualBarRenderer renderer, GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (!isCombatHudActive()) {
            renderer.renderBackground(graphics, deltaTracker);
        }
    }

    @Redirect(
            method = "renderHotbarAndDecorations",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/contextualbar/ContextualBarRenderer;render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V")
    )
    private void isekai$hideContextualBarFg(ContextualBarRenderer renderer, GuiGraphics graphics, DeltaTracker deltaTracker) {
        if (!isCombatHudActive()) {
            renderer.render(graphics, deltaTracker);
        }
    }

    @Redirect(
            method = "renderHotbarAndDecorations",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;hasExperience()Z")
    )
    private boolean isekai$hideExperienceLevelText(MultiPlayerGameMode gameMode) {
        if (isCombatHudActive()) {
            return false;
        }
        return gameMode.hasExperience();
    }
}
