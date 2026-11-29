package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.InputController;
import com.isekai.combat.client.render.RigApplier;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.render.entity.PlayerEntityRenderer;
import net.minecraft.client.render.entity.state.PlayerEntityRenderState;
import net.minecraft.client.util.math.MatrixStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 플레이어를 우리 리그로 그릴 때: 몸 방향 = 판정과 같은 방향, 검은 손에 바닐라 아이템 대신 직접 그림(SwordRenderer),
 * 모델 크기는 리그와 같은 1.0(바닐라 0.9375 축소를 하지 않아야 손과 칼 위치가 판정과 일치).
 */
@Mixin(PlayerEntityRenderer.class)
public abstract class PlayerEntityRendererMixin {

    @Inject(method = "updateRenderState(Lnet/minecraft/client/network/AbstractClientPlayerEntity;Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;F)V", at = @At("TAIL"))
    private void isekai$rigState(AbstractClientPlayerEntity player, PlayerEntityRenderState state, float delta, CallbackInfo ci) {
        // 견습 직검은 납도 중엔 칼집에, 발도 중엔 리그 손에 직접 그린다 → 바닐라 손 아이템은 비움
        if (InputController.isSword(player.getMainHandStack())) state.rightHandItemState.clear();
        RigApplier.RigInfo info = RigApplier.info(player, delta);
        if (info == null) return;
        float yaw = (float) info.yaw();
        float headYaw = player.getHeadYaw();
        state.bodyYaw = yaw;
        state.relativeHeadYaw = net.minecraft.util.math.MathHelper.wrapDegrees(headYaw - yaw);
        state.handSwinging = false;
    }

    @Inject(method = "scale(Lnet/minecraft/client/render/entity/state/PlayerEntityRenderState;Lnet/minecraft/client/util/math/MatrixStack;)V", at = @At("HEAD"), cancellable = true)
    private void isekai$fullScale(PlayerEntityRenderState state, MatrixStack matrices, CallbackInfo ci) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.world == null) return;
        var e = mc.world.getEntityById(state.id);
        if (e instanceof AbstractClientPlayerEntity p && RigApplier.info(p, mc.getRenderTickCounter().getTickProgress(false)) != null) ci.cancel();
    }
}
