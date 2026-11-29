package com.isekai.rpg.core;

import java.util.Set;

/** Server-side effects for the reviewed class traits. Class IDs match persisted profiles. */
public final class ClassTraitRules {
    private static final String INFINITY_MAGE = "EPICK_CHANGE_INFINITY_MAGE";
    private static final Set<String> EPIC_CLASSES = Set.of(
            "EPICK_DIVINE_DARK_SWORDSMAN", "EPICK_SPACE_BINDING_CHAIN", INFINITY_MAGE);

    private ClassTraitRules() {
    }

    public static int parryPauseTicks(String classId, boolean activeDuel, int baseTicks) {
        return activeDuel && "NRM_DUEL_INITIATE".equals(classId) && baseTicks > 1 ? baseTicks - 1 : baseTicks;
    }

    public static int traitSlotCapacity(String classId, int expandedCapacity) {
        return classId != null && EPIC_CLASSES.contains(classId) ? 10 : Math.clamp(expandedCapacity, 6, 10);
    }

    public static boolean hasInfiniteMana(String classId) {
        return INFINITY_MAGE.equals(classId);
    }

    public static double afterManaDebit(double currentMana, double amount, boolean infiniteMana) {
        return infiniteMana ? currentMana : Math.max(0.0, currentMana - amount);
    }
}
