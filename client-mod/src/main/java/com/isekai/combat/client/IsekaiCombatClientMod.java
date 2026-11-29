package com.isekai.combat.client;

import com.isekai.combat.client.camera.CombatCameraController;
import com.isekai.combat.client.config.CombatClientConfig;
import com.isekai.combat.client.hud.CombatHudRenderer;
import com.isekai.combat.client.input.CombatInputController;
import com.isekai.combat.client.input.CombatKeybinds;
import com.isekai.combat.client.net.ClientCombatState;
import com.isekai.combat.client.net.ClientSyncController;
import com.isekai.combat.client.net.CombatPayload;
import com.isekai.combat.client.qa.VisualShowcaseController;
import com.isekai.combat.client.render.ArticulatedSkeletonRenderer;
import com.isekai.combat.client.render.TelegraphWorldRenderer;
import com.isekai.combat.client.ui.V1DiagnosticScreen;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.minecraft.client.Minecraft;

import java.nio.file.Path;

/**
 * Fabric 1.21.8 client entrypoint for Isekai Combat V1 (Stage 2 sync + M4 Dark-Fantasy UI/HUD/3D/VFX).
 */
public final class IsekaiCombatClientMod implements ClientModInitializer {

    private static IsekaiCombatClientMod instance;

    private final ClientSyncController syncController = new ClientSyncController();
    private final ArticulatedSkeletonRenderer skeletonRenderer = new ArticulatedSkeletonRenderer(syncController);
    private final TelegraphWorldRenderer telegraphRenderer = new TelegraphWorldRenderer(syncController);
    private final CombatHudRenderer hudRenderer = new CombatHudRenderer(syncController);

    private CombatClientConfig config;
    private CombatKeybinds keybinds;
    private CombatInputController inputController;
    private CombatCameraController cameraController;

    @Override
    public void onInitializeClient() {
        instance = this;

        Minecraft mc = Minecraft.getInstance();
        Path cfgPath = (mc != null && mc.gameDirectory != null)
                ? mc.gameDirectory.toPath().resolve("config").resolve("isekaicombat.json")
                : Path.of("config", "isekaicombat.json");

        this.config = CombatClientConfig.loadOrCreate(cfgPath);
        CombatKeybinds.registerVanillaKeyMappings(this.config);
        this.keybinds = new CombatKeybinds(this.config, cfgPath);
        this.inputController = new CombatInputController(this.syncController, this.keybinds);
        this.cameraController = new CombatCameraController(this.syncController.combatState(), this.config);

        this.inputController.setMenuOpener(() -> {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.setScreen(new V1DiagnosticScreen(syncController, keybinds));
            }
        });

        PayloadTypeRegistry.playC2S().register(CombatPayload.TYPE, CombatPayload.CODEC);
        PayloadTypeRegistry.playS2C().register(CombatPayload.TYPE, CombatPayload.CODEC);

        ClientPlayNetworking.registerGlobalReceiver(CombatPayload.TYPE, (payload, context) -> {
            long rxMonoNanos = System.nanoTime();
            context.client().execute(() -> syncController.onServerPacket(context.client(), payload, rxMonoNanos));
        });

        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(syncController::onJoin)
        );

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> {
                    syncController.onDisconnect();
                    cameraController.resetOnDisconnect();
                })
        );

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            syncController.beginClientTick(client);
            inputController.onClientTick(client);
            cameraController.onClientTick(client);
            VisualShowcaseController.onClientTick(client, syncController, keybinds);
            syncController.endClientTick(client);
        });

        WorldRenderEvents.AFTER_ENTITIES.register(skeletonRenderer::renderWorld);
        WorldRenderEvents.AFTER_TRANSLUCENT.register(telegraphRenderer::renderWorld);
        HudRenderCallback.EVENT.register(hudRenderer);
        VisualShowcaseController.registerCommands(syncController, keybinds);
    }

    public static IsekaiCombatClientMod getInstance() {
        return instance;
    }

    public ClientSyncController getSyncController() {
        return syncController;
    }

    public ClientCombatState getCombatState() {
        return syncController.combatState();
    }

    public CombatClientConfig getConfig() {
        return config;
    }

    public CombatInputController getInputController() {
        return inputController;
    }

    public CombatCameraController getCameraController() {
        return cameraController;
    }
}
