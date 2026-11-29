package com.isekai.combat.client.mixin;

import com.isekai.combat.client.input.CameraCtl;
import com.isekai.combat.client.input.InputController;
import net.minecraft.client.input.Input;
import net.minecraft.client.input.KeyboardInput;
import net.minecraft.util.PlayerInput;
import net.minecraft.util.math.Vec2f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 01번 3.1: 전투 모드 중 Shift 는 웅크리기 대신 대시.
 * 피드백 3: 분리 카메라에서는 WASD 가 카메라 기준 방향이 되고, 몸은 그 방향으로 돈다(CameraCtl.remapMovement).
 */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputMixin {
    @Inject(method = "tick", at = @At("TAIL"))
    private void isekai$combatInput(CallbackInfo ci) {
        if (!InputController.inCombat()) return;
        Input self = (Input) (Object) this;
        PlayerInput p = self.playerInput;
        if (p.sneak()) self.playerInput = p = new PlayerInput(p.forward(), p.backward(), p.left(), p.right(), p.jump(), false, p.sprint());
        Vec2f mv = self.getMovementInput();
        float[] r = CameraCtl.remapMovement(mv.x, mv.y);
        if (r != null) ((InputAccessor) self).isekai$setMovement(new Vec2f(r[0], r[1]));
    }
}
