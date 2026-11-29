package com.isekai.combat.client.mixin;

import com.isekai.combat.client.render.RigApplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.entity.model.PlayerEntityModel;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 서버 판정과 같은 모션 파일 자세를 플레이어 모델에 넣는다 */
@Mixin(PlayerEntityModel.class)
public abstract class PlayerEntityModelMixin {
    @Inject(method = "setAngles(Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;)V", at = @At("TAIL"))
    private void isekai$applyRig(PlayerEntityRenderState state, CallbackInfo ci) {
        RigApplier.apply((PlayerEntityModel) (Object) this, state.id, MinecraftClient.getInstance().getRenderTickCounter().getTickProgress(false));
    }
}
