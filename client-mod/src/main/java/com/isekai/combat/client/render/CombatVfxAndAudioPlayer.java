package com.isekai.combat.client.render;

import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cCombatVfxEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;

import java.util.UUID;

/**
 * Plays authentic metallic foley and triggers discrete forge-spark / hitstop / shatter effects
 * from official shared/ CombatPacketCodec.S2cCombatVfxEvent packets.
 */
public final class CombatVfxAndAudioPlayer {

    private final ClientCombatState combatState;

    public CombatVfxAndAudioPlayer(ClientCombatState combatState) {
        this.combatState = combatState;
    }

    public boolean onVfxEvent(Minecraft mc, S2cCombatVfxEvent ev) {
        if (ev == null) {
            return false;
        }
        UUID localPlayerUuid = (mc != null && mc.player != null) ? mc.player.getUUID() : null;
        if (!combatState.applyVfxEvent(ev, localPlayerUuid)) {
            return false;
        }
        if (mc == null || mc.getSoundManager() == null) {
            return true;
        }
        playFoleyForEvent(mc, ev.eventType());
        return true;
    }

    public void playDrawSheatheFoley(Minecraft mc, boolean drawn) {
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        mc.getSoundManager().play(SimpleSoundInstance.forUI(
                SoundEvents.CHAIN_HIT, drawn ? 1.45f : 0.95f, 0.35f
        ));
    }

    public void playSwingFoley(Minecraft mc, boolean thrust) {
        if (mc == null || mc.getSoundManager() == null) {
            return;
        }
        mc.getSoundManager().play(SimpleSoundInstance.forUI(
                SoundEvents.PLAYER_ATTACK_SWEEP, thrust ? 1.35f : 0.95f, 0.40f
        ));
    }

    private static void playFoleyForEvent(Minecraft mc, int eventType) {
        switch (eventType) {
            case CombatChannelConstants.VFX_GRAZE ->
                    mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.CHAIN_HIT, 1.55f, 0.55f));
            case CombatChannelConstants.VFX_EQUAL_CLASH -> {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 1.35f, 0.65f));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.TRIDENT_HIT, 1.40f, 0.45f));
            }
            case CombatChannelConstants.VFX_POWER_OVERWHELM ->
                    mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_HIT, 0.85f, 0.70f));
            case CombatChannelConstants.VFX_DEFLECT -> {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.TRIDENT_HIT, 1.45f, 0.65f));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.SHIELD_BLOCK.value(), 1.15f, 0.60f));
            }
            case CombatChannelConstants.VFX_CROSS_COUNTER -> {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_ATTACK_CRIT, 1.25f, 0.75f));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 1.50f, 0.55f));
            }
            case CombatChannelConstants.VFX_DEFENSE_SHATTER -> {
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.GLASS_BREAK, 0.80f, 0.75f));
                mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.SHIELD_BREAK.value(), 0.90f, 0.70f));
            }
            case CombatChannelConstants.VFX_VITAL_HIT ->
                    mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.PLAYER_ATTACK_CRIT, 1.05f, 0.65f));
            case CombatChannelConstants.VFX_CRITICAL_STAGGER ->
                    mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.ANVIL_LAND, 0.70f, 0.70f));
            default -> {
            }
        }
    }
}
