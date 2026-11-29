package com.isekai.rpg.core;

import org.bukkit.Location;

/**
 * Combat module service, registered with Bukkit's ServicesManager.
 * Implementations validate the destination and register a successful spawn in the combat module.
 */
public interface CustomMonsterSpawner {
    boolean supports(String entityId);

    boolean spawn(String entityId, Location location);
}
