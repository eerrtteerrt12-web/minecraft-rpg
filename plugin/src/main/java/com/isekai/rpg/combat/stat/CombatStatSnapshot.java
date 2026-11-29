package com.isekai.rpg.combat.stat;

/**
 * Immutable 9-stat snapshot for an entity (Player or NPC combatant).
 */
public record CombatStatSnapshot(
        double str,
        double agi,
        double effectiveCombatAgi,
        double mana,
        double vit,
        double dex,
        double def,
        double reaction,
        double derivedControl,
        double effectiveControl,
        boolean controlOverridden,
        double insight
) {
    public static CombatStatSnapshot baseline() {
        double derived = 0.70 * 10.0 + 0.15 * 10.0 + 0.15 * 10.0;
        return new CombatStatSnapshot(
                10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0, 10.0,
                derived, derived, false, 10.0
        );
    }
}
