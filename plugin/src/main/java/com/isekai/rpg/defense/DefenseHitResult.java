package com.isekai.rpg.defense;

/**
 * Outcome of applying a hit against Unified Defense.
 */
public record DefenseHitResult(
        double absorbedByDefense,
        double overflowHpDamage,
        double remainingDefense,
        double maxDefense,
        boolean defenseExhausted
) {
}
