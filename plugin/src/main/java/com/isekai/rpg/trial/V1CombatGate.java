package com.isekai.rpg.trial;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Explicit V1 combat-tool isolation gate (RPG 총괄-19 V1-1).
 * V2 (25568) sets trial.enabled=true solely for DeveloperMap while keeping v1-combat-tools.enabled=false.
 * Therefore ALL V1-1..V1-4 tools, profile isolation, commands, eggs/books, and 0x05/0x06 packets
 * MUST check trial.enabled && v1-combat-tools.enabled (and world match for players), blocking even OP when false.
 */
public final class V1CombatGate {

    public static final String DEFAULT_V1_WORLD = "world_three_continents_outline";
    public static final String DEV_PERMISSION = "isekai.rpg.dev";
    public static final String REASON_V1_DISABLED = "V1_TOOLS_DISABLED_ON_V2";
    public static final String REASON_MISSING_PERMISSION = "MISSING_DEV_PERMISSION";
    public static final String REASON_NOT_IN_TRIAL_WORLD = "NOT_IN_TRIAL_WORLD";

    private V1CombatGate() {
    }

    public static boolean isV1ToolsEnabled(boolean trialEnabled, boolean v1ToolsEnabled) {
        return trialEnabled && v1ToolsEnabled;
    }

    public static boolean isV1ToolsEnabled(JavaPlugin plugin) {
        if (plugin == null) {
            return false;
        }
        return isV1ToolsEnabled(
                plugin.getConfig().getBoolean("trial.enabled", false),
                plugin.getConfig().getBoolean("v1-combat-tools.enabled", false)
        );
    }

    public static String configuredWorld(JavaPlugin plugin) {
        if (plugin == null) {
            return DEFAULT_V1_WORLD;
        }
        String w = plugin.getConfig().getString("v1-combat-tools.world", DEFAULT_V1_WORLD);
        return w == null ? "" : w.trim();
    }

    public static boolean isWorldAllowed(String configuredWorld, String actualWorld) {
        if (configuredWorld == null || configuredWorld.isBlank()) {
            return true;
        }
        return actualWorld != null && configuredWorld.trim().equals(actualWorld.trim());
    }

    public static boolean isPlayerInV1World(JavaPlugin plugin, Player player) {
        if (player == null) {
            return false;
        }
        return isWorldAllowed(configuredWorld(plugin), player.getWorld().getName());
    }

    /**
     * Pure-Java access check returning null when allowed, or canonical denial code otherwise.
     * Blocks even OP when !trialEnabled || !v1ToolsEnabled.
     */
    public static String checkAccess(
            boolean trialEnabled,
            boolean v1ToolsEnabled,
            boolean hasDevPermission,
            String configuredWorld,
            String actualWorld
    ) {
        if (!isV1ToolsEnabled(trialEnabled, v1ToolsEnabled)) {
            return REASON_V1_DISABLED;
        }
        if (!hasDevPermission) {
            return REASON_MISSING_PERMISSION;
        }
        if (actualWorld != null && !isWorldAllowed(configuredWorld, actualWorld)) {
            return REASON_NOT_IN_TRIAL_WORLD;
        }
        return null;
    }

    public static String gateDenialReason(JavaPlugin plugin, CommandSender sender) {
        boolean trial = plugin != null && plugin.getConfig().getBoolean("trial.enabled", false);
        boolean v1 = plugin != null && plugin.getConfig().getBoolean("v1-combat-tools.enabled", false);
        boolean perm = sender != null && sender.hasPermission(DEV_PERMISSION);
        String actualWorld = (sender instanceof Player p) ? p.getWorld().getName() : null;
        return checkAccess(trial, v1, perm, configuredWorld(plugin), actualWorld);
    }

    public static String denialMessage(String code) {
        if (REASON_V1_DISABLED.equals(code)) {
            return "V1 전투 시험 도구는 이 서버에서 비활성화되어 있습니다 (" + REASON_V1_DISABLED + ").";
        }
        if (REASON_MISSING_PERMISSION.equals(code)) {
            return "개발 권한이 필요합니다 (" + DEV_PERMISSION + ").";
        }
        if (REASON_NOT_IN_TRIAL_WORLD.equals(code)) {
            return "V1 전투 시험 월드에서만 사용할 수 있습니다 (" + REASON_NOT_IN_TRIAL_WORLD + ").";
        }
        return "접근이 거부되었습니다 (" + code + ").";
    }
}
