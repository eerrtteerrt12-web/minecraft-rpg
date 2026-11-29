package com.isekai.rpg.trial;

import com.isekai.rpg.core.CustomMonsterSpawner;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.entity.HamletIronGolemSpawner;
import com.isekai.rpg.entity.StarterZoneEntityTagger;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.logging.Level;

public final class StarterTrial implements CommandExecutor, Listener {
    static final String DEV_PERMISSION = "isekai.rpg.dev";
    private static final String GOLEM_ID = HamletIronGolemSpawner.HAMLET_IRON_GOLEM;
    private static final String SWORDSMAN_BOOK = "trial_swordsman";

    private final JavaPlugin plugin;
    private final IsekaiRpgRuntime runtime;
    private final NamespacedKey trialItemKey;
    private final NamespacedKey trialKitIdKey;
    private final boolean enabled;
    private final DeveloperMap map;

    private StarterTrial(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        this.plugin = plugin;
        this.runtime = runtime;
        trialItemKey = new NamespacedKey(plugin, "trial_item");
        trialKitIdKey = new NamespacedKey(plugin, "trial_kit_id");
        enabled = plugin.getConfig().getBoolean("trial.enabled");
        map = enabled ? new DeveloperMap(plugin) : null;
    }

    public static void register(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        StarterTrial trial = new StarterTrial(plugin, runtime);
        var events = plugin.getServer().getPluginManager();
        events.registerEvents(trial, plugin);
        if (!trial.enabled) {
            return;
        }
        events.registerEvents(trial.map, plugin);
        events.registerEvents(new HamletResidents(plugin, runtime), plugin);
        plugin.getCommand("rpgdev").setExecutor(trial);
        boolean v1Tools = V1CombatGate.isV1ToolsEnabled(plugin);
        List<String> subs = v1Tools
                ? List.of("map", "installmap", "givebook", "giveegg", "xp", "hub")
                : List.of("map", "installmap");
        plugin.getCommand("rpgdev").setTabCompleter((sender, command, alias, args) ->
                args.length == 1 ? subs.stream()
                        .filter(subcommand -> subcommand.startsWith(args[0])).toList() : List.of());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("개발 명령은 플레이어만 사용할 수 있습니다.");
            return true;
        }
        if (!player.hasPermission(DEV_PERMISSION)) {
            player.sendMessage("개발 권한이 필요합니다.");
            return true;
        }
        if (args.length == 0) {
            return false;
        }
        switch (args[0]) {
            case "map" -> map.open(player);
            case "installmap" -> map.install(player);
            case "givebook" -> {
                if (!checkV1Gate(player)) return true;
                give(player, Material.WRITTEN_BOOK, SWORDSMAN_BOOK, V1TrialPaperAdapter.KIT_TRIAL_BOOK, "검사 전직서");
            }
            case "giveegg" -> {
                if (!checkV1Gate(player)) return true;
                CustomMonsterSpawner spawner = monsterSpawner();
                if (spawner == null || !spawner.supports(GOLEM_ID)) {
                    player.sendMessage("시험 철골렘 소환 서비스가 아직 준비되지 않았습니다.");
                } else {
                    give(player, Material.IRON_GOLEM_SPAWN_EGG, GOLEM_ID, V1TrialPaperAdapter.KIT_TRIAL_EGG, "시험 철골렘 스폰알");
                }
            }
            case "xp" -> {
                if (!checkV1Gate(player)) return true;
                if (args.length != 2) {
                    return false;
                }
                try {
                    int xp = Integer.parseInt(args[1]);
                    if (xp < 1 || xp > 10000) {
                        player.sendMessage("시험 경험치는 1~10000 사이로 입력하세요.");
                    } else {
                        awardXp(player, xp);
                    }
                } catch (NumberFormatException ex) {
                    player.sendMessage("시험 경험치를 정수로 입력하세요.");
                }
            }
            case "hub" -> {
                if (!checkV1Gate(player)) return true;
                player.performCommand("v1hub");
            }
            default -> { return false; }
        }
        return true;
    }

    private boolean checkV1Gate(Player player) {
        String denial = V1CombatGate.gateDenialReason(plugin, player);
        if (denial != null) {
            player.sendMessage(V1CombatGate.denialMessage(denial));
            return false;
        }
        return true;
    }

    private void give(Player player, Material material, String itemId, String kitId, String name) {
        if (player.getInventory().firstEmpty() < 0) {
            player.sendMessage("인벤토리에 빈 칸이 필요합니다.");
            return;
        }
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(name));
        if (meta instanceof BookMeta book) {
            book.title(Component.text(name));
            book.author(Component.text("솔샘뜰 훈련장"));
            book.addPages(Component.text("무직 Lv.1부터 이 전직서를 사용해 견습 검사가 될 수 있습니다."));
        }
        meta.getPersistentDataContainer().set(trialItemKey, PersistentDataType.STRING, itemId);
        meta.getPersistentDataContainer().set(trialKitIdKey, PersistentDataType.STRING, kitId);
        item.setItemMeta(meta);
        player.getInventory().addItem(item);
        player.sendMessage("지급했습니다. " + name);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUseTrialItem(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        if (map != null && map.isBoardClick(event)) {
            return;
        }
        ItemStack item = event.getItem();
        String key = itemId(item);
        if (key == null) {
            return;
        }
        boolean denied = event.getAction() == Action.RIGHT_CLICK_BLOCK && event.useItemInHand() == Event.Result.DENY;
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);
        if (denied || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player player = event.getPlayer();
        String denial = V1CombatGate.gateDenialReason(plugin, player);
        if (denial != null) {
            player.sendMessage(V1CombatGate.denialMessage(denial));
            return;
        }
        try {
            if (SWORDSMAN_BOOK.equals(key) && item.getType() == Material.WRITTEN_BOOK) {
                if (runtime.classService().learnTrialSwordsman(player.getUniqueId())) {
                    consume(player, item);
                    player.sendMessage("견습 검사로 전직했습니다.");
                } else {
                    player.sendMessage("무직 Lv.1 이상일 때 검사 전직서를 사용할 수 있습니다.");
                }
            } else if (item.getType() == Material.IRON_GOLEM_SPAWN_EGG) {
                useEgg(event, item, key);
            }
        } catch (RuntimeException ex) {
            plugin.getLogger().log(Level.WARNING, "시험 아이템 사용 실패", ex);
            player.sendMessage("시험 아이템을 사용할 수 없습니다. 서버 로그를 확인해 주세요.");
        }
    }

    @EventHandler
    public void onDispenseTrialItem(BlockDispenseEvent event) {
        if (itemId(event.getItem()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onBossDefeated(EntityDeathEvent event) {
        Player killer = event.getEntity().getKiller();
        if (V1CombatGate.isV1ToolsEnabled(plugin) && killer != null
                && V1CombatGate.isPlayerInV1World(plugin, killer)
                && GOLEM_ID.equals(StarterZoneEntityTagger.readEntityKey(event.getEntity()))) {
            awardXp(killer, Math.max(0, plugin.getConfig().getInt("trial.golem-xp", 120)));
        }
    }

    private void useEgg(PlayerInteractEvent event, ItemStack item, String key) {
        Player player = event.getPlayer();
        if (!player.hasPermission(DEV_PERMISSION)) {
            player.sendMessage("시험 스폰알은 개발 권한으로 사용할 수 있습니다.");
            return;
        }
        if (player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.ADVENTURE) {
            player.sendMessage("시험 철골렘 스폰알은 SURVIVAL 또는 ADVENTURE 모드에서만 사용할 수 있습니다.");
            return;
        }
        Block clicked = event.getClickedBlock();
        if (clicked == null) {
            player.sendMessage("빈 착지 공간에 접한 블록을 우클릭하세요.");
            return;
        }
        CustomMonsterSpawner spawner = monsterSpawner();
        if (!GOLEM_ID.equals(key) || spawner == null || !spawner.supports(key)) {
            player.sendMessage("등록된 시험 몬스터를 찾을 수 없습니다.");
            return;
        }
        Block feet = clicked.getRelative(event.getBlockFace());
        Location location = feet.getLocation().add(0.5, 0, 0.5);
        if (!spawner.spawn(key, location)) {
            player.sendMessage("이 위치(아레나 범위 밖 또는 장애물)에서 시험 철골렘을 소환할 수 없습니다.");
            return;
        }
        consume(player, item);
        player.sendMessage("시험 철골렘을 소환했습니다.");
    }

    private CustomMonsterSpawner monsterSpawner() {
        return plugin.getServer().getServicesManager().load(CustomMonsterSpawner.class);
    }

    private String itemId(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        return item.getItemMeta().getPersistentDataContainer().get(trialItemKey, PersistentDataType.STRING);
    }

    private static void consume(Player player, ItemStack item) {
        if (item.getAmount() == 1) {
            player.getInventory().setItemInMainHand(null);
        } else {
            ItemStack remaining = item.clone();
            remaining.setAmount(item.getAmount() - 1);
            player.getInventory().setItemInMainHand(remaining);
        }
    }

    private void awardXp(Player player, int xp) {
        if (xp == 0) {
            return;
        }
        int levels = runtime.profileService().grantXp(player.getUniqueId(), xp);
        PlayerRpgProfile profile = runtime.profileService().createOrLoad(player.getUniqueId());
        player.sendMessage("RPG 경험치 +" + xp + " | Lv." + profile.getLevel() + " · XP " + profile.getXp()
                + (levels > 0 ? " | 레벨 상승!" : ""));
    }
}
