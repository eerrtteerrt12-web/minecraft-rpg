package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.CameraCtl;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 피드백 3 분리 카메라: 전투 모드 3인칭에서는 마우스가 캐릭터 대신 카메라를 돌린다 */
@Mixin(Entity.class)
public abstract class EntityLookMixin {
    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void isekai$cameraOnly(double cursorDeltaX, double cursorDeltaY, CallbackInfo ci) {
        if ((Object) this == MinecraftClient.getInstance().player && CameraCtl.active()) {
            CameraCtl.onMouse(cursorDeltaX, cursorDeltaY);
            ci.cancel();
        }
    }
}
