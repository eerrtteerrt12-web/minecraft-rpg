package com.isekai.rpg.entity;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Tags starter-zone slimes and custom RPG entities (e.g. LIZARDMAN, SPIRIT, ANGEL_OF_DOOM,
 * SCIENTIST_BOSS) with the canonical PDC key isekai:entity_key.
 */
public final class StarterZoneEntityTagger implements Listener {

    public static final NamespacedKey KEY_ENTITY_KEY = new NamespacedKey("isekai", "entity_key");
    public static final NamespacedKey KEY_SHIELD_LOCATION = new NamespacedKey("isekai", "shield_location");

    public static void tagCustomEntity(Entity entity, String entityKey) {
        if (entity == null || entityKey == null || entityKey.isBlank()) {
            return;
        }
        String normalized = EntityIntelligenceRegistry.normalizeKey(entityKey);
        if (!normalized.isEmpty()) {
            entity.getPersistentDataContainer().set(KEY_ENTITY_KEY, PersistentDataType.STRING, normalized);
        }
    }

    public static String readEntityKey(Entity entity) {
        if (entity == null) {
            return "";
        }
        PersistentDataContainer pdc = entity.getPersistentDataContainer();
        String raw = pdc.get(KEY_ENTITY_KEY, PersistentDataType.STRING);
        if (raw != null && !raw.isBlank()) {
            return EntityIntelligenceRegistry.normalizeKey(raw);
        }
        return entity.getType().name();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (event.getEntityType() == EntityType.SLIME) {
            PersistentDataContainer pdc = event.getEntity().getPersistentDataContainer();
            if (!pdc.has(KEY_ENTITY_KEY, PersistentDataType.STRING)) {
                tagCustomEntity(event.getEntity(), "SLIME");
            }
        }
    }
}
