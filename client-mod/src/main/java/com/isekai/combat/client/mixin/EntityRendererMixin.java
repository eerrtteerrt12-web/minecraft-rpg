package com.isekai.combat.client.mixin;

import com.isekai.combat.client.IsekaiCombatClientMod;
import com.isekai.combat.client.net.ClientCombatState;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin<T extends Entity, S extends EntityRenderState> {

    @Inject(method = "shouldShowName", at = @At("HEAD"), cancellable = true)
    private void isekai$hideNametagsInCombat(T entity, double distSq, CallbackInfoReturnable<Boolean> cir) {
        IsekaiCombatClientMod mod = IsekaiCombatClientMod.getInstance();
        if (mod == null || mod.getConfig() == null || !mod.getConfig().hideNametagsInCombat) {
            return;
        }
        ClientCombatState st = mod.getCombatState();
        if (mod.getSyncController().isConnected() || st.getShowcaseMode() != ClientCombatState.ShowcaseMode.OFF) {
            cir.setReturnValue(false);
        }
    }
}
