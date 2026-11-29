package com.isekai.rpg.combat.sync;

import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.IsekaiRpgPlugin;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.trial.V1CombatGate;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.scheduler.BukkitTask;

/**
 * ServiceLoader hook for M1 JointMotionContract & isekai:combat_v1 sync prototype.
 * onRegister is strictly pure-Java (zero Bukkit.* calls) so AllTestsRunner isolation stays intact.
 */
public final class M1CombatSyncModuleHook implements RpgModuleHook {

    private CombatMessengerService messengerService;
    private Stage2CombatPrototypeService prototypeService;
    private IsekaiRpgPlugin plugin;
    private BukkitTask tickTask;

    @Override
    public String id() {
        return "combat-sync";
    }

    @Override
    public void onRegister(IsekaiRpgRuntime runtime) {
        this.messengerService = new CombatMessengerService();
        this.prototypeService = new Stage2CombatPrototypeService(runtime, messengerService);
        this.messengerService.setHandshakeObserver(prototypeService::onHandshakeReceived);
        this.messengerService.setInputFrameHandler(prototypeService::handleInputFrame);
        this.messengerService.setDisconnectObserver(prototypeService::onPlayerDisconnect);
        this.messengerService.setLockonQueryHandler(prototypeService::handleLockonQuery);
        this.messengerService.setEpisodeResetObserver(prototypeService::onEpisodeReset);
    }

    @Override
    public void onEnable(IsekaiRpgPlugin plugin, IsekaiRpgRuntime runtime) {
        if (this.messengerService == null) {
            onRegister(runtime);
        }
        this.plugin = plugin;
        boolean stage2Debug = plugin.getConfig().getBoolean("stage2.debug-enabled", false)
                || V1CombatGate.isV1ToolsEnabled(plugin);

        messengerService.attachPlugin(plugin);
        prototypeService.attachPlugin(plugin, stage2Debug);

        Messenger messenger = plugin.getServer().getMessenger();
        messenger.registerIncomingPluginChannel(plugin, CombatChannelConstants.CHANNEL_ID, messengerService);
        messenger.registerOutgoingPluginChannel(plugin, CombatChannelConstants.CHANNEL_ID);
        plugin.getServer().getPluginManager().registerEvents(messengerService, plugin);

        this.tickTask = plugin.getServer().getScheduler().runTaskTimer(
                plugin,
                prototypeService::tickLivePaper,
                1L,
                1L
        );
    }

    @Override
    public void onDisable() {
        if (tickTask != null) {
            tickTask.cancel();
            tickTask = null;
        }
        if (plugin != null && messengerService != null) {
            Messenger messenger = plugin.getServer().getMessenger();
            messenger.unregisterIncomingPluginChannel(plugin, CombatChannelConstants.CHANNEL_ID, messengerService);
            messenger.unregisterOutgoingPluginChannel(plugin, CombatChannelConstants.CHANNEL_ID);
            messengerService.attachPlugin(null);
        }
        if (prototypeService != null) {
            prototypeService.attachPlugin(null, false);
        }
        plugin = null;
    }

    public CombatMessengerService messengerService() {
        return messengerService;
    }

    public Stage2CombatPrototypeService prototypeService() {
        return prototypeService;
    }
}
