package com.isekai.combat.client.mixin;

import com.isekai.combat.client.hud.Hud;
import net.minecraft.client.sound.MusicTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 피드백 3: 우리 서버(전투 HUD 활성)에 있는 동안 바닐라 배경 음악을 끈다 */
@Mixin(MusicTracker.class)
public abstract class MusicTrackerMixin {
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void isekai$noVanillaMusic(CallbackInfo ci) {
        if (Hud.active()) {
            ((MusicTracker) (Object) this).stop();
            ci.cancel();
        }
    }
}
