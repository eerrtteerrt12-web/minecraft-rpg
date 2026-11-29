package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.item.HeldItemRenderer;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.ItemDisplayContext;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 02번 2.1: 납도 중에는 손에 아무것도 안 보임(검은 왼쪽 허리 칼집). 1인칭에서도 견습 직검을 손에 그리지 않는다 */
@Mixin(HeldItemRenderer.class)
public abstract class HeldItemRendererMixin {
    @Inject(method = "renderItem(Lnet/minecraft/entity/LivingEntity;Lnet/minecraft/item/ItemStack;Lnet/minecraft/item/ItemDisplayContext;Lnet/minecraft/client/util/math/MatrixStack;Lnet/minecraft/client/render/VertexConsumerProvider;I)V",
            at = @At("HEAD"), cancellable = true)
    private void isekai$hideSword(LivingEntity entity, ItemStack stack, ItemDisplayContext mode, MatrixStack m, VertexConsumerProvider v, int light, CallbackInfo ci) {
        if (mode.isFirstPerson() && InputController.isSword(stack)) ci.cancel();
    }
}
