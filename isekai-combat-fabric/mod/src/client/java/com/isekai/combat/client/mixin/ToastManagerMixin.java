package com.isekai.combat.client.mixin;

import com.isekai.combat.client.hud.Hud;
import net.minecraft.client.toast.AdvancementToast;
import net.minecraft.client.toast.RecipeToast;
import net.minecraft.client.toast.Toast;
import net.minecraft.client.toast.ToastManager;
import net.minecraft.client.toast.TutorialToast;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 피드백 3: 우리 서버에서는 발전 과제·튜토리얼("나무를 찾으세요")·제작법 알림을 띄우지 않는다 */
@Mixin(ToastManager.class)
public abstract class ToastManagerMixin {
    @Inject(method = "add", at = @At("HEAD"), cancellable = true)
    private void isekai$noVanillaToasts(Toast toast, CallbackInfo ci) {
        if (Hud.active() && (toast instanceof TutorialToast || toast instanceof AdvancementToast || toast instanceof RecipeToast)) ci.cancel();
    }
}
