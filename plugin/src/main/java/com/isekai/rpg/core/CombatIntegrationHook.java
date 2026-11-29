package com.isekai.rpg.core;

import com.isekai.rpg.defense.HitLocation;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * Integration hook implemented by M3 combat module to supply hit-location detection
 * and weight/knockback modifiers without modifying M2 core internals.
 */
public interface CombatIntegrationHook {

    HitLocation resolveHitLocation(EntityDamageEvent event, Player victim);

    double applyCombatWeightAndKnockback(EntityDamageEvent event, Player victim, HitLocation location);
}
