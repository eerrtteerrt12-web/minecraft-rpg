package com.isekai.rpg.defense;

import java.util.UUID;

/**
 * Single Unified Defense pool contract shared between core, UI, and combat modules.
 */
public interface UnifiedDefenseService {

    DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade);

    DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade, double bonusMultiplier);

    double getDefense(UUID playerId);

    double getMaxDefense(UUID playerId);

    void restoreDefense(UUID playerId, double amount);
}
