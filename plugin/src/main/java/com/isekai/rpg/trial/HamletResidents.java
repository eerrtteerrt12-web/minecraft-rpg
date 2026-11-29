package com.isekai.rpg.trial;

import com.google.gson.JsonParser;
import com.isekai.rpg.content.TextChannel;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import net.kyori.adventure.text.Component;
import org.bukkit.Sound;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Gives dialogue to the residents already placed by the hamlet datapack. */
final class HamletResidents implements Listener {
    private final IsekaiRpgRuntime runtime;
    private final Layout layout;

    HamletResidents(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        this.runtime = runtime;
        layout = readLayout(plugin);
    }

    private static Layout readLayout(JavaPlugin plugin) {
        Path directory = plugin.getDataFolder().toPath().toAbsolutePath().normalize();
        Path file = directory.resolve(plugin.getConfig().getString(
                "trial.residents", "solsam-hamlet-coordinates.json")).normalize();
        if (!file.startsWith(directory)) {
            plugin.getLogger().warning("촌락 좌표표는 IsekaiRpg 데이터 폴더에 두어야 합니다.");
            return null;
        }

        try (var reader = Files.newBufferedReader(file)) {
            var root = JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, Resident> residents = new HashMap<>();
            for (var value : root.getAsJsonArray("residents")) {
                var entry = value.getAsJsonObject();
                String tag = entry.get("tag").getAsString();
                Resident resident = new Resident(entry.get("name").getAsString(), entry.get("job").getAsString(),
                        entry.get("line").getAsString());
                if (tag.isBlank() || residents.putIfAbsent(tag, resident) != null) {
                    throw new IllegalArgumentException("빈 원주민 태그 또는 중복 태그");
                }
            }
            return new Layout(root.get("world").getAsString(), Map.copyOf(residents));
        } catch (IOException | RuntimeException ex) {
            plugin.getLogger().warning("촌락 원주민 좌표표를 열 수 없습니다. " + ex.getMessage());
            return null;
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTalk(PlayerInteractEntityEvent event) {
        if (layout == null || !(event.getRightClicked() instanceof Villager villager)
                || !layout.world().equals(villager.getWorld().getName())) {
            return;
        }
        for (String tag : villager.getScoreboardTags()) {
            Resident resident = layout.residents().get(tag);
            if (resident == null) {
                continue;
            }
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND) {
                var player = event.getPlayer();
                String line = runtime.translationService().renderForPlayer(
                        TextChannel.NPC_VOICE, resident.line(), "ko", player.locale().getLanguage());
                player.playSound(villager.getLocation(), Sound.ENTITY_VILLAGER_AMBIENT, 0.8f, 1.0f);
                player.sendMessage(Component.text(resident.name() + " · " + resident.job() + " | " + line));
            }
            return;
        }
    }

    private record Layout(String world, Map<String, Resident> residents) {}

    private record Resident(String name, String job, String line) {}
}
