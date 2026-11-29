package com.isekai.rpg.core;

import com.isekai.rpg.IsekaiRpgPlugin;
import com.isekai.rpg.defense.UnifiedDefenseService;
import com.isekai.rpg.entity.EntityIntelligenceService;

/**
 * ServiceLoader SPI for decoupling M2 core runtime from M3 combat/entity/endgame modules.
 */
public interface RpgModuleHook {

    default String id() {
        return getClass().getName();
    }

    default void onRegister(IsekaiRpgRuntime runtime) {
    }

    default void onEnable(IsekaiRpgPlugin plugin, IsekaiRpgRuntime runtime) {
    }

    default void onDisable() {
    }

    default void registerCombatHook(CombatIntegrationHook hook) {
    }

    default UnifiedDefenseService defenseService() {
        return null;
    }

    default EntityIntelligenceService intelligenceService() {
        return null;
    }
}
