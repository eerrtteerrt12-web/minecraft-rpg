package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import net.minecraft.client.render.Frustum;
import net.minecraft.client.render.entity.EntityRenderDispatcher;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** 06번 8장: 보스(바닐라 철골렘 개체)와 허수아비(갑옷 거치대)는 바닐라 모델 대신 우리 모델로 그린다 */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
    @Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
    private <E extends Entity> void isekai$replaceModels(E entity, Frustum frustum, double x, double y, double z, CallbackInfoReturnable<Boolean> cir) {
        var st = InputController.state();
        if (st == null) return;
        int id = entity.getId();
        if (id == st.boss.entityId || st.dummies.containsKey(id)) cir.setReturnValue(false);
    }
}
