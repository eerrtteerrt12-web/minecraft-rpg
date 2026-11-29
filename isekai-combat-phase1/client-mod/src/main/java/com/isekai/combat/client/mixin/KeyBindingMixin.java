package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.Keys;
import net.minecraft.client.option.KeyBinding;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 01번 1장: 전투 모드 밖에서는 바닐라와 100% 같게. 같은 키(1~6, Q, E, F, Shift)를 우리 키가 빼앗지 않도록
 * 키 → 바인딩 표에 바닐라 바인딩을 다시 넣는다. 우리 키는 실제 키 입력으로 따로 읽는다(InputController).
 */
@Mixin(KeyBinding.class)
public abstract class KeyBindingMixin {
    @Inject(method = "updateKeysByCode", at = @At("TAIL"))
    private static void isekai$vanillaWins(CallbackInfo ci) {
        var map = KeyBindingAccessor.isekai$keyToBindings();
        for (KeyBinding kb : KeyBindingAccessor.isekai$keysById().values()) {
            if (!Keys.isOurs(kb)) map.put(((KeyBindingAccessor) kb).isekai$boundKey(), kb);
        }
    }
}
