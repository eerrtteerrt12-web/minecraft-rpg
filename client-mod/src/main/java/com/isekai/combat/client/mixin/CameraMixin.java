package com.isekai.combat.client.mixin;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.camera.CombatCameraController;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
public abstract class CameraMixin {

    @Inject(method = "setup", at = @At("TAIL"))
    private void isekai$onCameraSetup(
            BlockGetter level,
            Entity entity,
            boolean detached,
            boolean mirrored,
            float partialTick,
            CallbackInfo ci
    ) {
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null) {
            return;
        }
        CombatCameraController camCtrl = mod.getCameraController();
        if (camCtrl != null && camCtrl.shouldApplyCombatCamera(detached)) {
            camCtrl.adjustThirdPersonCamera((Camera) (Object) this, level, entity, partialTick);
        }
    }
}
