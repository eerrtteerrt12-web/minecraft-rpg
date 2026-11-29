package com.isekai.rpg.entity;

import org.bukkit.Location;
import org.bukkit.entity.IronGolem;

import java.util.Optional;

/** Server-side spawn contract shared with the development spawn item. */
public interface HamletIronGolemSpawner {

    String HAMLET_IRON_GOLEM = "HAMLET_IRON_GOLEM";

    /** Call on the server thread after checking the caller's development permission. */
    Optional<IronGolem> spawn(Location location);
}
