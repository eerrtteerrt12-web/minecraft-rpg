package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.net.ClientNet;
import com.isekai.combat.shared.protocol.Proto;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 01번 2장 전투 모드 안: 숫자키·휠로 손의 물건이 바뀌지 않음, 가방(E) 안 열림(안내 문구), 버리기(Q) 없음,
 * 좌클릭·우클릭의 바닐라 동작(블록 부수기·아이템 사용·바닐라 공격) 없음. 전투 모드 밖은 바닐라 그대로.
 */
@Mixin(MinecraftClient.class)
public abstract class MinecraftClientMixin {

    @Inject(method = "handleInputEvents", at = @At("HEAD"))
    private void isekai$lockVanillaKeysInCombat(CallbackInfo ci) {
        if (!InputController.inCombat()) return;
        MinecraftClient mc = (MinecraftClient) (Object) this;
        for (KeyBinding k : mc.options.hotbarKeys) while (k.wasPressed()) {}
        while (mc.options.dropKey.wasPressed()) {}
        while (mc.options.swapHandsKey.wasPressed()) {}
        while (mc.options.pickItemKey.wasPressed()) {}
        boolean inv = false;
        while (mc.options.inventoryKey.wasPressed()) inv = true;
        if (inv) ClientNet.input(Proto.IN_OPEN_INVENTORY);
    }

    @Inject(method = "doAttack", at = @At("HEAD"), cancellable = true)
    private void isekai$noVanillaAttack(CallbackInfoReturnable<Boolean> cir) {
        if (InputController.inCombat()) cir.setReturnValue(false);
    }

    @Inject(method = "doItemUse", at = @At("HEAD"), cancellable = true)
    private void isekai$noVanillaUse(CallbackInfo ci) {
        if (InputController.inCombat()) ci.cancel();
    }

    @Inject(method = "handleBlockBreaking", at = @At("HEAD"), cancellable = true)
    private void isekai$noBlockBreaking(boolean breaking, CallbackInfo ci) {
        if (InputController.inCombat()) ci.cancel();
    }
}
