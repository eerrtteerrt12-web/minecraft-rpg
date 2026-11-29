package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.EntityRenderer;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 01번 5장: 전투 모드 중 다른 개체 이름표 숨김 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin<T extends Entity> {
    @Inject(method = "hasLabel", at = @At("HEAD"), cancellable = true)
    private void isekai$hideLabels(T entity, double sqDist, CallbackInfoReturnable<Boolean> cir) {
        if (InputController.inCombat() && entity != MinecraftClient.getInstance().player) cir.setReturnValue(false);
    }
}
