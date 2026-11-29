package com.isekai.rpg.defense;

import java.util.Objects;
import java.util.UUID;

/**
 * Request describing an incoming hit against a player's unified defense pool.
 */
public record DefenseHitRequest(
        UUID playerId,
        double rawDamage,
        HitLocation location,
        String sourceTag
) {
    public DefenseHitRequest {
        Objects.requireNonNull(playerId, "playerId must not be null");
        if (location == null) {
            location = HitLocation.TORSO;
        }
        if (sourceTag == null) {
            sourceTag = "";
        }
    }
}
