package com.isekai.rpg.entity;

import com.isekai.rpg.core.ClassService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Player ending choices and the server-authorized Cassian story actions. */
public final class EndgameCommand implements CommandExecutor {
    private static final String MANAGE_PERMISSION = "isekai.rpg.endgame.manage";
    private static final Set<Material> HAZARDOUS_SUPPORT = Set.of(
            Material.CACTUS, Material.MAGMA_BLOCK, Material.CAMPFIRE, Material.SOUL_CAMPFIRE);

    private final JavaPlugin plugin;
    private final ClassService classes;
    private final EndgameService ending;
    private final NamespacedKey communicatorKey;

    private EndgameCommand(JavaPlugin plugin, ClassService classes, EndgameService ending) {
        this.plugin = plugin;
        this.classes = classes;
        this.ending = ending;
        communicatorKey = new NamespacedKey(plugin, "cross_world_communicator");
    }

    public static void register(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        var command = plugin.getCommand("rpgreturn");
        if (command == null || !(runtime.endgameService() instanceof EndgameService campaignEnding)) {
            return;
        }
        EndgameService ending = campaignEnding;
        if (runtime.isV1IsolatedMode()) {
            if (!plugin.getConfig().getBoolean("endgame.v1-rehearsal-enabled")) {
                command.setExecutor((sender, ignored, label, args) -> {
                    sender.sendMessage("V1 귀환 검증이 비활성화되어 있습니다.");
                    return true;
                });
                return;
            }
            WorldDoomCounterService rehearsal = new WorldDoomCounterService(
                    runtime.dataDir().resolve("v1-trial/ending"), new EntityIntelligenceRegistry());
            ending = new EndgameService(rehearsal, runtime.profileService());
        }
        command.setExecutor(new EndgameCommand(plugin, runtime.classService(), ending));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if ("recognize".equals(action) || "support".equals(action)) {
            return applyCassianAction(sender, action, args);
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("귀환 선택과 실행은 플레이어만 사용할 수 있습니다.");
            return true;
        }
        UUID playerId = player.getUniqueId();
        switch (action) {
            case "status" -> {
                String choice = ending.getEndingChoice(playerId);
                player.sendMessage("귀환 선택 " + (choice == null ? "없음" : choice)
                        + " | 자격 " + (ending.hasEndingReturnAuthority(playerId) ? "있음" : "없음")
                        + " | 실행 " + (ending.hasReturned(playerId) ? "완료" : "대기"));
                return true;
            }
            case "qualify" -> {
                boolean qualified = classes.qualifySssArchmage(playerId);
                player.sendMessage(qualified ? "SSS급 마법사 자격을 확인했습니다."
                        : "대마도사 또는 현자 Lv.45 이상과 카시안의 시련 인정이 필요합니다.");
                return true;
            }
            case "choose" -> {
                if (args.length != 2 || !("stay".equalsIgnoreCase(args[1]) || "return".equalsIgnoreCase(args[1]))) {
                    return false;
                }
                boolean chosen = ending.chooseEndingBranch(playerId, args[1]);
                player.sendMessage(chosen ? "엔딩 선택을 저장했습니다. " + args[1].toUpperCase(Locale.ROOT)
                        : "현재 엔딩 분기를 선택할 수 없습니다. 루프 정지와 귀환 자격을 확인해 주세요.");
                return true;
            }
            case "execute" -> {
                var result = ending.executeReturn(playerId, () -> transfer(player));
                player.sendMessage(switch (result) {
                    case RETURNED -> "차원 공명 통신 장치를 지니고 현실로 귀환했습니다.";
                    case ALREADY_RETURNED -> "이미 귀환을 완료했습니다.";
                    case NOT_SELECTED -> "먼저 귀환 분기를 선택해야 합니다.";
                    case IN_PROGRESS -> "귀환을 실행 중입니다.";
                    case TRANSFER_FAILED -> "귀환을 완료하지 못했습니다.";
                });
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private boolean applyCassianAction(CommandSender sender, String action, String[] args) {
        if (!sender.hasPermission(MANAGE_PERMISSION)) {
            sender.sendMessage("카시안의 승인 기록을 변경할 권한이 필요합니다.");
            return true;
        }
        if (args.length != 2) {
            return false;
        }
        Player target = plugin.getServer().getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage("접속 중인 대상 플레이어를 찾지 못했습니다.");
            return true;
        }
        boolean recognized = "recognize".equals(action);
        boolean applied = recognized ? classes.recordCassianTrialRecognition(target.getUniqueId())
                : ending.grantCassianReturnSupport(target.getUniqueId());
        String result = recognized ? "카시안 시련 인정을 기록했습니다." : "카시안의 귀환 지원을 기록했습니다.";
        sender.sendMessage(applied ? result : "승인을 기록할 수 없습니다.");
        if (applied && !sender.equals(target)) {
            target.sendMessage(result);
        }
        return true;
    }

    private boolean transfer(Player player) {
        Location destination = resolveDestination();
        if (destination == null) {
            player.sendMessage("안전한 귀환 목적지를 사용할 수 없습니다.");
            return false;
        }
        ItemStack provisioned = null;
        int freeSlot = -1;
        var inventory = player.getInventory();
        if (!hasCommunicator(player)) {
            freeSlot = inventory.firstEmpty();
            if (freeSlot < 0) {
                player.sendMessage("차원 공명 통신 장치를 담을 빈 칸이 필요합니다.");
                return false;
            }
            provisioned = createCommunicator();
            inventory.setItem(freeSlot, provisioned);
        }

        boolean moved = false;
        try {
            moved = player.teleport(destination, PlayerTeleportEvent.TeleportCause.PLUGIN);
            if (moved) {
                player.saveData();
            }
            return moved;
        } finally {
            if (!moved && provisioned != null && provisioned.equals(inventory.getItem(freeSlot))) {
                inventory.clear(freeSlot);
            }
        }
    }

    private Location resolveDestination() {
        ConfigurationSection config = plugin.getConfig().getConfigurationSection("endgame.return-destination");
        if (config == null) {
            return null;
        }
        String worldName = config.getString("world", "");
        World world = worldName.isBlank() ? null : plugin.getServer().getWorld(worldName);
        double x = config.getDouble("x", Double.NaN);
        double y = config.getDouble("y", Double.NaN);
        double z = config.getDouble("z", Double.NaN);
        if (world == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || Math.abs(x) >= 30_000_000 || Math.abs(z) >= 30_000_000
                || y < world.getMinHeight() + 1 || y >= world.getMaxHeight() - 1) {
            return null;
        }
        Location destination = new Location(world, x, y, z);
        if (!world.getWorldBorder().isInside(destination) || !world.isChunkGenerated(
                destination.getBlockX() >> 4, destination.getBlockZ() >> 4)) {
            return null;
        }
        Block feet = destination.getBlock();
        Block head = feet.getRelative(BlockFace.UP);
        Block support = feet.getRelative(BlockFace.DOWN);
        return feet.isPassable() && !feet.isLiquid() && head.isPassable() && !head.isLiquid()
                && support.getType().isSolid() && !HAZARDOUS_SUPPORT.contains(support.getType())
                ? destination : null;
    }

    private boolean hasCommunicator(Player player) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.hasItemMeta()
                    && item.getItemMeta().getPersistentDataContainer().has(communicatorKey, PersistentDataType.BYTE)) {
                return true;
            }
        }
        return false;
    }

    private ItemStack createCommunicator() {
        ItemStack item = new ItemStack(Material.COMPASS);
        var meta = item.getItemMeta();
        meta.displayName(Component.text("차원 공명 통신 장치"));
        meta.getPersistentDataContainer().set(communicatorKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }
}
