package com.isekai.combat.client.qa;

import com.isekai.combat.client.input.CombatKeybinds;
import com.isekai.combat.client.net.ClientCombatState.ShowcaseMode;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.ui.V1DiagnosticScreen;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.minecraft.client.Minecraft;

import java.util.Locale;

/**
 * Local QA visual showcase driver (/isekaivisual <state> and /v1menu).
 * Strictly client-presentation only; never modifies authoritative combat truth or 0x01..0x03 packets.
 */
public final class VisualShowcaseController {

    private static volatile int pendingOpenMenuTicks = 0;

    private VisualShowcaseController() {
    }

    public static void registerCommands(ClientSyncController syncController, CombatKeybinds keybinds) {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("v1menu")
                    .executes(ctx -> {
                        pendingOpenMenuTicks = 2;
                        return 1;
                    }));

            dispatcher.register(ClientCommandManager.literal("isekaivisual")
                    .then(ClientCommandManager.argument("state", StringArgumentType.word())
                            .executes(ctx -> {
                                String raw = StringArgumentType.getString(ctx, "state").trim().toLowerCase(Locale.ROOT);
                                ShowcaseMode mode = parseMode(raw);
                                Minecraft mc = Minecraft.getInstance();
                                mc.execute(() -> applyShowcase(mc, syncController, keybinds, mode));
                                return 1;
                            })));
        });
    }

    public static void onClientTick(Minecraft mc, ClientSyncController syncController, CombatKeybinds keybinds) {
        if (pendingOpenMenuTicks > 0) {
            pendingOpenMenuTicks--;
            if (pendingOpenMenuTicks == 0 && mc != null) {
                if (mc.screen instanceof V1DiagnosticScreen) {
                    mc.setScreen(null);
                } else {
                    mc.setScreen(new V1DiagnosticScreen(syncController, keybinds));
                }
            }
        }
    }

    public static void applyShowcase(
            Minecraft mc,
            ClientSyncController syncController,
            CombatKeybinds keybinds,
            ShowcaseMode mode
    ) {
        if (mc == null || mc.player == null) {
            return;
        }
        if (mc.gui != null) {
            mc.gui.getChat().clearMessages(true);
        }
        syncController.setDebugOverlayEnabled(false);
        syncController.combatState().setShowcaseMode(
                mode,
                mc.player.getX(),
                mc.player.getY(),
                mc.player.getZ(),
                mc.player.getYRot()
        );
        if (mode == ShowcaseMode.V1_MENU) {
            // Defer opening Screen by 2 ticks so ChatScreen.setScreen(null) finishes first
            pendingOpenMenuTicks = 2;
        } else if (mc.screen instanceof V1DiagnosticScreen) {
            mc.setScreen(null);
        }
    }

    private static ShowcaseMode parseMode(String raw) {
        return switch (raw) {
            case "in_combat" -> ShowcaseMode.IN_COMBAT;
            case "out_of_combat" -> ShowcaseMode.OUT_OF_COMBAT;
            case "defense_shatter" -> ShowcaseMode.DEFENSE_SHATTER;
            case "gear_buffer" -> ShowcaseMode.GEAR_BUFFER;
            case "telegraph_unparryable" -> ShowcaseMode.TELEGRAPH_UNPARRYABLE;
            case "telegraph_parryable" -> ShowcaseMode.TELEGRAPH_PARRYABLE;
            case "telegraph_heavy" -> ShowcaseMode.TELEGRAPH_HEAVY;
            case "telegraph_early" -> ShowcaseMode.TELEGRAPH_EARLY;
            case "telegraph_late" -> ShowcaseMode.TELEGRAPH_LATE;
            case "v1_menu" -> ShowcaseMode.V1_MENU;
            case "high_insight" -> ShowcaseMode.HIGH_INSIGHT;
            case "off" -> ShowcaseMode.OFF;
            default -> ShowcaseMode.OFF;
        };
    }
}
