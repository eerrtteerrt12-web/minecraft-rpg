package com.isekai.rpg.ui;

import com.isekai.rpg.core.ProfileService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Objects;

/**
 * Handles clicks inside the 27-slot "상태창" GUI to prevent item extraction
 * and dispatch stat point allocation.
 */
public final class StatusGuiListener implements Listener {

    private final ProfileService profileService;
    private final StatusUiService statusUiService;

    public StatusGuiListener(ProfileService profileService, StatusUiService statusUiService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.statusUiService = Objects.requireNonNull(statusUiService, "statusUiService must not be null");
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        String title = PlainTextComponentSerializer.plainText().serialize(event.getView().title());
        if (!StatusUiService.GUI_TITLE.equals(title)) {
            return;
        }
        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType().isAir() || !clicked.hasItemMeta()) {
            return;
        }
        ItemMeta meta = clicked.getItemMeta();
        String statTag = meta.getPersistentDataContainer().get(StatusUiService.KEY_STAT_BUTTON, PersistentDataType.STRING);
        if (statTag == null || statTag.isBlank()) {
            return;
        }

        int amount = event.isShiftClick() ? 5 : 1;
        boolean allocated = profileService.allocateStat(player.getUniqueId(), statTag, amount);
        if (allocated) {
            player.sendMessage(Component.text("[상태창] " + statTag + " 스탯에 +" + amount + " 포인트를 투자했습니다."));
            statusUiService.openStatusGui(player);
        } else {
            player.sendMessage(Component.text("[상태창] 자유 스탯 포인트가 부족합니다."));
        }
    }
}
