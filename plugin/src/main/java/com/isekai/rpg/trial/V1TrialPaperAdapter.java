package com.isekai.rpg.trial;

import com.isekai.combat.shared.joint.JointMotionSchema;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1RequestState;
import com.isekai.combat.shared.protocol.CombatPacketCodec.C2sV1ToolAction;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1JudgmentLogBatch;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1ToolAck;
import com.isekai.combat.shared.protocol.CombatPacketCodec.S2cV1TrialState;
import com.isekai.rpg.combat.M3CombatModuleHook;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentConfig;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService.HumanoidOpponentState;
import com.isekai.rpg.combat.sync.CombatMessengerService;
import com.isekai.rpg.combat.sync.M1CombatSyncModuleHook;
import com.isekai.rpg.combat.sync.Stage2CombatPrototypeService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.entity.HamletIronGolemEncounter;
import com.isekai.rpg.entity.HamletIronGolemPattern;
import com.isekai.rpg.entity.HamletIronGolemSpawner;
import com.isekai.rpg.trial.V1TrialToolsService.ActionResult;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Paper adapter wiring V1TrialToolsService (V1-1..V1-4) to:
 * - Commands: /v1hub, /v1stat, /v1golem, /v1preset, /v1reset, /v1scenario (all gated by V1CombatGate)
 * - Additive isekai:combat_v1 packets: 0x05 / 0x06 -> 0x8A / 0x8B / 0x8C
 * - Idempotent trial kit items (PDC trial_kit_id) with zero duplicate grants across episode resets
 */
public final class V1TrialPaperAdapter implements V1TrialToolsService.PaperBridge, CommandExecutor, TabCompleter {

    public static final String KIT_TRIAL_SWORD = "trial_sword";
    public static final String KIT_TRIAL_BOOK = "trial_swordsman_book";
    public static final String KIT_TRIAL_EGG = "trial_golem_egg";
    public static final String KIT_ARMOR_HEAD = "trial_armor_head";
    public static final String KIT_ARMOR_CHEST = "trial_armor_chest";
    public static final String KIT_ARMOR_LEGS = "trial_armor_legs";
    public static final String KIT_ARMOR_BOOTS = "trial_armor_boots";
    public static final NamespacedKey TRIAL_ITEM_KEY = new NamespacedKey("isekairpg", "trial_item");

    public static boolean isHamletGolemEgg(ItemStack item) {
        if (item == null || item.getType() != Material.IRON_GOLEM_SPAWN_EGG || item.getAmount() <= 0 || !item.hasItemMeta()) {
            return false;
        }
        String tag = item.getItemMeta().getPersistentDataContainer().get(TRIAL_ITEM_KEY, PersistentDataType.STRING);
        return HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(tag);
    }

    private final JavaPlugin plugin;
    private final IsekaiRpgRuntime runtime;
    private final CombatMessengerService messenger;
    private final Stage2CombatPrototypeService prototype;
    private final V1TrialToolsService toolsService;
    private final NamespacedKey trialItemKey;
    private final NamespacedKey trialKitIdKey;
    private final HamletIronGolemEncounter golemEncounter;

    private V1TrialPaperAdapter(
            JavaPlugin plugin,
            IsekaiRpgRuntime runtime,
            CombatMessengerService messenger,
            Stage2CombatPrototypeService prototype,
            HamletIronGolemEncounter golemEncounter
    ) {
        this.plugin = plugin;
        this.runtime = runtime;
        this.messenger = messenger;
        this.prototype = prototype;
        this.golemEncounter = golemEncounter;
        this.trialItemKey = new NamespacedKey(plugin, "trial_item");
        this.trialKitIdKey = new NamespacedKey(plugin, "trial_kit_id");
        this.toolsService = new V1TrialToolsService(runtime, messenger, prototype);
        this.toolsService.setPaperBridge(this);
    }

    public static V1TrialPaperAdapter register(JavaPlugin plugin, IsekaiRpgRuntime runtime) {
        M1CombatSyncModuleHook syncHook = findHook(runtime, M1CombatSyncModuleHook.class);
        M3CombatModuleHook m3Hook = findHook(runtime, M3CombatModuleHook.class);
        if (syncHook == null || syncHook.messengerService() == null || syncHook.prototypeService() == null) {
            return null;
        }
        CombatMessengerService messenger = syncHook.messengerService();
        Stage2CombatPrototypeService proto = syncHook.prototypeService();
        HamletIronGolemEncounter encounter = m3Hook != null ? m3Hook.ironGolemEncounter() : null;

        V1TrialPaperAdapter adapter = new V1TrialPaperAdapter(plugin, runtime, messenger, proto, encounter);
        for (String cmdName : List.of("v1hub", "v1stat", "v1golem", "v1preset", "v1reset", "v1scenario")) {
            PluginCommand cmd = plugin.getCommand(cmdName);
            if (cmd != null) {
                cmd.setExecutor(adapter);
                cmd.setTabCompleter(adapter);
            }
        }
        if (V1CombatGate.isV1ToolsEnabled(plugin)) {
            messenger.setV1ToolActionHandler(adapter::onPacketToolAction);
            messenger.setV1RequestStateHandler(adapter::onPacketRequestState);
        } else {
            messenger.setV1ToolActionHandler(null);
            messenger.setV1RequestStateHandler(null);
        }
        return adapter;
    }

    public V1TrialToolsService toolsService() {
        return toolsService;
    }

    private void onPacketToolAction(Player player, C2sV1ToolAction action) {
        String denial = V1CombatGate.gateDenialReason(plugin, player);
        if (denial != null) {
            boolean v1Enabled = V1CombatGate.isV1ToolsEnabled(plugin);
            boolean auth = player != null && player.hasPermission(V1CombatGate.DEV_PERMISSION);
            long gen = messenger.getCurrentEpisodeGenId();
            messenger.sendPacket(player, new S2cV1ToolAck(
                    JointMotionSchema.SCHEMA_VERSION,
                    action != null ? action.requestId() : 0L,
                    gen,
                    false,
                    denial,
                    V1CombatGate.denialMessage(denial)
            ));
            if (player != null) {
                messenger.sendPacket(player, toolsService.buildTrialStatePacket(
                        player.getUniqueId(), v1Enabled, auth, denial));
            }
            return;
        }
        S2cV1ToolAck ack = toolsService.handleToolAction(player.getUniqueId(), true, true, action);
        messenger.sendPacket(player, ack);
        syncPlayerAttributes(player);
        messenger.sendPacket(player, toolsService.buildTrialStatePacket(
                player.getUniqueId(), true, true, ack.detail()));
        if ("LOG_CLEAR".equalsIgnoreCase(action.actionId()) || "SCENARIO_CMD".equalsIgnoreCase(action.actionId())
                || "EPISODE_RESET".equalsIgnoreCase(action.actionId())) {
            boolean cleared = "LOG_CLEAR".equalsIgnoreCase(action.actionId());
            messenger.sendPacket(player, toolsService.buildJudgmentLogBatchPacket(
                    true, true, 0L, CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES, cleared));
        }
    }

    private void onPacketRequestState(Player player, C2sV1RequestState req) {
        String denial = V1CombatGate.gateDenialReason(plugin, player);
        boolean v1Enabled = V1CombatGate.isV1ToolsEnabled(plugin);
        boolean auth = player != null && player.hasPermission(V1CombatGate.DEV_PERMISSION);
        if (denial != null) {
            if (player != null) {
                messenger.sendPacket(player, toolsService.buildTrialStatePacket(
                        player.getUniqueId(), v1Enabled, auth, denial));
            }
            return;
        }
        messenger.sendPacket(player, toolsService.buildTrialStatePacket(player.getUniqueId(), true, true, "Synced"));
        if (req == null || req.maxLogEntries() > 0) {
            int max = req != null ? req.maxLogEntries() : CombatChannelConstants.V1_MAX_LOG_BATCH_ENTRIES;
            long since = req != null ? req.sinceLogSeq() : 0L;
            messenger.sendPacket(player, toolsService.buildJudgmentLogBatchPacket(true, true, since, max, false));
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String denial = V1CombatGate.gateDenialReason(plugin, sender);
        if (denial != null) {
            sender.sendMessage(V1CombatGate.denialMessage(denial));
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("플레이어만 사용할 수 있는 V1 시험 명령입니다.");
            return true;
        }

        UUID pid = player.getUniqueId();
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        ActionResult res;
        switch (cmd) {
            case "v1hub" -> {
                if (args.length == 0) {
                    sendHubSummary(player);
                    return true;
                }
                String sub = args[0].toLowerCase(Locale.ROOT);
                res = switch (sub) {
                    case "golem" -> toolsService.setMode(pid, "GOLEM_PVE");
                    case "pvp" -> toolsService.setMode(pid, "HUMANOID_PVP");
                    case "none", "wait" -> toolsService.setMode(pid, "NONE");
                    case "kit" -> {
                        grantHubItem(pid, "HUB_GIVE_KIT");
                        yield ActionResult.success(messenger.getCurrentEpisodeGenId(), "시험 장비 지급 완료 (중복 방지)");
                    }
                    case "book" -> {
                        grantHubItem(pid, "HUB_GIVE_BOOK");
                        yield ActionResult.success(messenger.getCurrentEpisodeGenId(), "검사 전직서 지급 완료");
                    }
                    case "egg" -> {
                        grantHubItem(pid, "HUB_GIVE_EGG");
                        yield ActionResult.success(messenger.getCurrentEpisodeGenId(), "시험 철골렘 스폰알 지급 완료");
                    }
                    case "xp115" -> {
                        runtime.profileService().grantXp(pid, 115);
                        yield ActionResult.success(messenger.getCurrentEpisodeGenId(), "115 XP 지급 완료");
                    }
                    case "swordsman" -> toolsService.advanceSwordsman(pid);
                    default -> ActionResult.error(messenger.getCurrentEpisodeGenId(), "UNKNOWN_ACTION",
                            "사용법: /v1hub [golem|pvp|none|kit|book|egg|xp115|swordsman]");
                };
            }
            case "v1stat" -> {
                if (args.length < 2) {
                    sender.sendMessage("사용법: /v1stat <self|opponent|humanoid> <stat|control|clearcontrol> [value]");
                    return true;
                }
                String scope = args[0].toLowerCase(Locale.ROOT);
                UUID target;
                if ("humanoid".equals(scope) || "opponent".equals(scope)) {
                    target = toolsService.ensurePrimaryHumanoid(pid);
                } else if ("self".equals(scope) || "player".equals(scope)) {
                    target = pid;
                } else {
                    res = ActionResult.error(messenger.getCurrentEpisodeGenId(), "INVALID_TARGET_SCOPE",
                            "사용법: /v1stat <self|opponent|humanoid> <stat|control|clearcontrol> [value]");
                    player.sendMessage("[V1:" + res.errorCode() + "] " + res.detail());
                    return true;
                }
                String statKey = args[1];
                if ("clearcontrol".equalsIgnoreCase(statKey)) {
                    res = toolsService.clearControlOverride(target);
                } else if ("control".equalsIgnoreCase(statKey) || "control_override".equalsIgnoreCase(statKey)) {
                    if (args.length < 3) {
                        sender.sendMessage("사용법: /v1stat <self|opponent|humanoid> control <value>");
                        return true;
                    }
                    try {
                        res = toolsService.setControlOverride(target, Double.parseDouble(args[2]));
                    } catch (NumberFormatException ex) {
                        res = ActionResult.error(messenger.getCurrentEpisodeGenId(), "OUT_OF_RANGE_STAT",
                                "Invalid control value: " + args[2]);
                    }
                } else {
                    if (args.length < 3) {
                        sender.sendMessage("사용법: /v1stat <self|opponent|humanoid> <STR|AGI|MANA|VIT|DEX|DEF|REACTION|INSIGHT> <value>");
                        return true;
                    }
                    res = toolsService.setStatFromString(target, statKey, args[2]);
                }
                syncPlayerAttributes(player);
            }
            case "v1golem" -> {
                if (args.length < 2) {
                    sender.sendMessage("사용법: /v1golem <optionKey> <value>");
                    return true;
                }
                String optKey = args[0];
                String rawVal = args[1];
                double num = 0.0;
                boolean boolVal = "true".equalsIgnoreCase(rawVal) || "1".equals(rawVal) || "on".equalsIgnoreCase(rawVal);
                try {
                    num = Double.parseDouble(rawVal);
                } catch (NumberFormatException ignored) {
                }
                res = toolsService.setGolemOption(optKey, num, rawVal, boolVal);
            }
            case "v1preset" -> {
                if (args.length < 1) {
                    sender.sendMessage("사용법: /v1preset <" + String.join("|", toolsService.presets().keySet()) + ">");
                    return true;
                }
                res = toolsService.applyPreset(pid, args[0]);
                syncPlayerAttributes(player);
            }
            case "v1reset" -> {
                if (args.length < 1) {
                    sender.sendMessage("사용법: /v1reset <episode|unemployed|all|hp|defense|stamina|stagger|speed|power|speed_gear|power_gear>");
                    return true;
                }
                String what = args[0].toLowerCase(Locale.ROOT);
                if ("episode".equals(what)) {
                    res = toolsService.resetEpisode(pid);
                } else if ("unemployed".equals(what) || "none".equals(what)) {
                    res = toolsService.resetToUnemployed(pid);
                } else {
                    res = toolsService.resetResources(pid, List.of(what));
                }
                syncPlayerAttributes(player);
            }
            case "v1scenario" -> {
                if (args.length < 1) {
                    sender.sendMessage("사용법: /v1scenario <3rd_joiner|leave_3rd_joiner|golem_interruption|clear_pve_interruption|clear_scenario>");
                    return true;
                }
                double agi = 22.0;
                if (args.length >= 2) {
                    try {
                        agi = Double.parseDouble(args[1]);
                    } catch (NumberFormatException ignored) {
                    }
                }
                res = toolsService.launchScenario(pid, args[0], null, agi);
            }
            default -> {
                return false;
            }
        }

        player.sendMessage((res.ok() ? "[V1] " : "[V1:" + res.errorCode() + "] ") + res.detail());
        if (messenger.isCombatEligible(pid)) {
            messenger.sendPacket(player, toolsService.buildTrialStatePacket(pid, true, true, res.detail()));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (V1CombatGate.gateDenialReason(plugin, sender) != null) {
            return List.of();
        }
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            return switch (cmd) {
                case "v1hub" -> filterPrefix(List.of("golem", "pvp", "none", "kit", "book", "egg", "xp115", "swordsman"), args[0]);
                case "v1stat" -> filterPrefix(List.of("self", "opponent", "humanoid"), args[0]);
                case "v1golem" -> filterPrefix(List.of("locked_pattern", "weaponed", "base_dodge_ai", "auto_attack",
                        "extended_bounds", "evade_bias", "max_defense", "shell_hardness", "stagger_threshold",
                        "exposed_vital_mask", "power_gear", "heavy_parry_tier", "seed"), args[0]);
                case "v1preset" -> filterPrefix(new ArrayList<>(toolsService.presets().keySet()), args[0]);
                case "v1reset" -> filterPrefix(List.of("episode", "unemployed", "all", "hp", "defense", "stamina", "stagger",
                        "speed", "power", "speed_gear", "power_gear"), args[0]);
                case "v1scenario" -> filterPrefix(List.of("3rd_joiner", "leave_3rd_joiner", "golem_interruption", "clear_pve_interruption", "clear_scenario"), args[0]);
                default -> List.of();
            };
        }
        if (args.length == 2 && "v1stat".equals(cmd)) {
            return filterPrefix(List.of("STR", "AGI", "MANA", "VIT", "DEX", "DEF", "REACTION", "INSIGHT", "control", "clearcontrol"), args[1]);
        }
        if (args.length == 2 && "v1golem".equals(cmd)) {
            String opt = args[0].toLowerCase(Locale.ROOT);
            if ("locked_pattern".equals(opt) || "pattern".equals(opt) || "pattern_id".equals(opt)) {
                List<String> patterns = new ArrayList<>();
                patterns.add("AUTO");
                for (HamletIronGolemPattern p : HamletIronGolemPattern.allPatterns()) {
                    patterns.add(p.id());
                }
                return filterPrefix(patterns, args[1]);
            }
        }
        return List.of();
    }

    private void sendHubSummary(Player p) {
        PlayerRpgProfile prof = runtime.profileService().createOrLoad(p.getUniqueId());
        p.sendMessage("§6[V1 시험 허브]§f 모드=" + toolsService.getMode(p.getUniqueId()).name()
                + " | 직업=" + prof.getJobDisplayName() + " Lv." + prof.getLevel() + " XP=" + prof.getXp()
                + " | 회차=" + messenger.getCurrentEpisodeGenId());
        p.sendMessage("§7명령: /v1hub <golem|pvp|none|kit|book|egg|xp115|swordsman> · 진단메뉴 단축키(기본 K)");
    }

    private void syncPlayerAttributes(Player p) {
        if (p == null || !p.isOnline()) {
            return;
        }
        if (plugin instanceof com.isekai.rpg.IsekaiRpgPlugin isekai && isekai.armorAttributeListener() != null) {
            isekai.armorAttributeListener().syncPlayerAttributes(p);
        }
        PlayerRpgProfile prof = runtime.profileService().createOrLoad(p.getUniqueId());
        AttributeInstance maxHpAttr = p.getAttribute(Attribute.MAX_HEALTH);
        if (maxHpAttr != null) {
            maxHpAttr.setBaseValue(prof.humanMaxHp());
        }
        p.setHealth(Math.max(0.5, Math.min(prof.humanMaxHp(), prof.getCurrentHp())));
        if (messenger.isCombatEligible(p.getUniqueId())) {
            CombatMessengerService.SessionSyncState st = messenger.getSession(p.getUniqueId());
            int lastSeq = st != null ? st.getLastProcessedSeq() : -1;
            messenger.sendPacket(p, prototype.engine().buildCombatSnapshot(
                    p.getUniqueId(),
                    messenger.getCurrentServerTick(),
                    lastSeq,
                    messenger.getCurrentEpisodeGenId()
            ));
        }
    }

    @Override
    public HumanoidOpponentState spawnHumanoid(HumanoidOpponentConfig config) {
        HumanoidPvpOpponentService oppSvc = prototype.humanoidPvpOpponentService();
        World w = resolveTrialWorld();
        if (w == null) {
            return oppSvc.spawnHeadless(config);
        }
        return oppSvc.spawnInPaper(w, config);
    }

    @Override
    public void despawnHumanoid(UUID opponentId) {
        HumanoidPvpOpponentService oppSvc = prototype.humanoidPvpOpponentService();
        if (oppSvc != null && opponentId != null) {
            oppSvc.despawn(opponentId);
        }
    }

    @Override
    public boolean spawnGolem(double x, double y, double z) {
        if (golemEncounter == null) {
            return false;
        }
        World w = resolveTrialWorld();
        if (w == null) {
            return false;
        }
        return golemEncounter.spawn(new Location(w, x, y, z)).isPresent();
    }

    @Override
    public void despawnGolem() {
        if (golemEncounter != null) {
            golemEncounter.removeBoss();
        }
    }

    @Override
    public void restorePlayerAtPad(UUID playerId, double x, double y, double z, float yaw, float pitch, ArmorGrade armorGrade) {
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        p.setGameMode(GameMode.SURVIVAL);
        World w = resolveTrialWorld();
        if (w != null) {
            p.teleport(new Location(w, x, y, z, yaw, pitch));
        }
        syncPlayerAttributes(p);
        equipTrialArmor(playerId, armorGrade);
        giveOrReplaceKitItem(p, KIT_TRIAL_SWORD, buildTrialSword(), false);
    }

    @Override
    public void setPlayerGameMode(UUID playerId, String gameMode) {
        if (playerId == null || gameMode == null || gameMode.isBlank()) {
            return;
        }
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        try {
            p.setGameMode(GameMode.valueOf(gameMode.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
        }
    }

    @Override
    public void clearTrialEggs(UUID playerId) {
        if (playerId == null) {
            return;
        }
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        PlayerInventory inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (isHamletGolemEgg(item)) {
                inv.setItem(slot, null);
            }
        }
        if (isHamletGolemEgg(inv.getItemInOffHand())) {
            inv.setItemInOffHand(null);
        }
    }

    @Override
    public void equipTrialArmor(UUID playerId, ArmorGrade armorGrade) {
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.LIGHT;
        PlayerInventory inv = p.getInventory();
        switch (grade) {
            case NONE_SHIRT -> {
                inv.setHelmet(null);
                inv.setChestplate(tagArmor(Material.LEATHER_CHESTPLATE, "시험 아마포 셔츠 (NONE)", KIT_ARMOR_CHEST, ArmorGrade.NONE_SHIRT));
                inv.setLeggings(null);
                inv.setBoots(null);
            }
            case LIGHT -> {
                inv.setHelmet(tagArmor(Material.LEATHER_HELMET, "시험 경갑 투구 (LIGHT)", KIT_ARMOR_HEAD, ArmorGrade.LIGHT));
                inv.setChestplate(tagArmor(Material.LEATHER_CHESTPLATE, "시험 경갑 상의 (LIGHT)", KIT_ARMOR_CHEST, ArmorGrade.LIGHT));
                inv.setLeggings(tagArmor(Material.LEATHER_LEGGINGS, "시험 경갑 하의 (LIGHT)", KIT_ARMOR_LEGS, ArmorGrade.LIGHT));
                inv.setBoots(tagArmor(Material.LEATHER_BOOTS, "시험 경갑 장화 (LIGHT)", KIT_ARMOR_BOOTS, ArmorGrade.LIGHT));
            }
            case MEDIUM -> {
                inv.setHelmet(tagArmor(Material.CHAINMAIL_HELMET, "시험 사슬 투구 (MEDIUM)", KIT_ARMOR_HEAD, ArmorGrade.MEDIUM));
                inv.setChestplate(tagArmor(Material.CHAINMAIL_CHESTPLATE, "시험 사슬 상의 (MEDIUM)", KIT_ARMOR_CHEST, ArmorGrade.MEDIUM));
                inv.setLeggings(tagArmor(Material.CHAINMAIL_LEGGINGS, "시험 사슬 하의 (MEDIUM)", KIT_ARMOR_LEGS, ArmorGrade.MEDIUM));
                inv.setBoots(tagArmor(Material.CHAINMAIL_BOOTS, "시험 사슬 장화 (MEDIUM)", KIT_ARMOR_BOOTS, ArmorGrade.MEDIUM));
            }
            case HEAVY -> {
                inv.setHelmet(tagArmor(Material.IRON_HELMET, "시험 중갑 투구 (HEAVY)", KIT_ARMOR_HEAD, ArmorGrade.HEAVY));
                inv.setChestplate(tagArmor(Material.IRON_CHESTPLATE, "시험 중갑 흉갑 (HEAVY)", KIT_ARMOR_CHEST, ArmorGrade.HEAVY));
                inv.setLeggings(tagArmor(Material.IRON_LEGGINGS, "시험 중갑 각반 (HEAVY)", KIT_ARMOR_LEGS, ArmorGrade.HEAVY));
                inv.setBoots(tagArmor(Material.IRON_BOOTS, "시험 중갑 장화 (HEAVY)", KIT_ARMOR_BOOTS, ArmorGrade.HEAVY));
            }
        }
        if (plugin instanceof com.isekai.rpg.IsekaiRpgPlugin isekai && isekai.armorAttributeListener() != null) {
            isekai.armorAttributeListener().syncPlayerAttributes(p);
        }
        ArmorGrade resolved = ArmorGradeResolver.resolvePlayerArmor(p);
        var reg = prototype.engine().targetDefenseRegistry();
        if (reg != null) {
            var existing = reg.get(playerId);
            if (existing != null) {
                reg.register(new com.isekai.rpg.combat.defense.TargetCombatProfile(
                        playerId, existing.hasDefensePool(), existing.currentDefense(), existing.maxDefense(),
                        resolved, existing.shellHardness(), existing.exposedVitalMask(), existing.staggerResistance()
                ));
            }
        }
    }

    @Override
    public void grantHubItem(UUID playerId, String itemKind) {
        Player p = Bukkit.getPlayer(playerId);
        if (p == null || !p.isOnline()) {
            return;
        }
        switch (itemKind) {
            case "HUB_GIVE_KIT" -> {
                giveOrReplaceKitItem(p, KIT_TRIAL_SWORD, buildTrialSword(), false);
                equipTrialArmor(playerId, toolsService.getPresetArmor(playerId));
            }
            case "HUB_GIVE_BOOK" -> giveOrReplaceKitItem(p, KIT_TRIAL_BOOK, buildSwordsmanBook(), true);
            case "HUB_GIVE_EGG" -> giveOrReplaceKitItem(p, KIT_TRIAL_EGG, buildGolemEgg(), true);
            default -> {
            }
        }
    }

    @Override
    public void clearArenaProjectiles() {
        World w = resolveTrialWorld();
        if (w == null) {
            return;
        }
        for (Entity e : w.getEntities()) {
            if (e instanceof Projectile || e instanceof AbstractArrow) {
                Location loc = e.getLocation();
                if (loc.getX() >= 774.0 && loc.getX() <= 824.0 && loc.getZ() >= 624.0 && loc.getZ() <= 678.0) {
                    e.remove();
                }
            }
        }
    }

    @Override
    public void broadcastTrialSync(long newEpisodeGenId) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!messenger.isCombatEligible(p.getUniqueId())) {
                continue;
            }
            CombatMessengerService.SessionSyncState st = messenger.getSession(p.getUniqueId());
            int lastSeq = st != null ? st.getLastProcessedSeq() : -1;
            messenger.sendPacket(p, prototype.engine().buildCombatSnapshot(
                    p.getUniqueId(),
                    messenger.getCurrentServerTick(),
                    lastSeq,
                    newEpisodeGenId
            ));
            boolean auth = p.hasPermission(V1CombatGate.DEV_PERMISSION);
            messenger.sendPacket(p, toolsService.buildTrialStatePacket(
                    p.getUniqueId(), V1CombatGate.isV1ToolsEnabled(plugin), auth, "Episode reset"));
        }
    }

    private World resolveTrialWorld() {
        String worldName = V1CombatGate.configuredWorld(plugin);
        World w = worldName.isBlank() ? null : Bukkit.getWorld(worldName);
        if (w != null) {
            return w;
        }
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().get(0);
    }

    private void giveOrReplaceKitItem(Player p, String kitId, ItemStack stack, boolean forceAddIfAbsent) {
        PlayerInventory inv = p.getInventory();
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack existing = inv.getItem(slot);
            if (existing != null && existing.hasItemMeta()) {
                String tag = existing.getItemMeta().getPersistentDataContainer().get(trialKitIdKey, PersistentDataType.STRING);
                if (kitId.equals(tag)) {
                    inv.setItem(slot, stack);
                    return;
                }
            }
        }
        if (KIT_TRIAL_SWORD.equals(kitId) && (inv.getItemInMainHand().getType().isAir())) {
            inv.setItemInMainHand(stack);
            return;
        }
        if (forceAddIfAbsent || inv.firstEmpty() >= 0) {
            inv.addItem(stack);
        }
    }

    private ItemStack buildTrialSword() {
        ItemStack sword = new ItemStack(Material.IRON_SWORD);
        ItemMeta meta = sword.getItemMeta();
        meta.displayName(Component.text("시험용 철검"));
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(trialKitIdKey, PersistentDataType.STRING, KIT_TRIAL_SWORD);
        sword.setItemMeta(meta);
        return sword;
    }

    private ItemStack buildSwordsmanBook() {
        ItemStack book = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta meta = (BookMeta) book.getItemMeta();
        meta.displayName(Component.text("검사 전직서"));
        meta.title(Component.text("검사 전직서"));
        meta.author(Component.text("솔샘뜰 훈련장"));
        meta.addPages(Component.text("무직 Lv.1부터 이 전직서를 사용해 견습 검사가 될 수 있습니다."));
        meta.getPersistentDataContainer().set(trialItemKey, PersistentDataType.STRING, "trial_swordsman");
        meta.getPersistentDataContainer().set(trialKitIdKey, PersistentDataType.STRING, KIT_TRIAL_BOOK);
        book.setItemMeta(meta);
        return book;
    }

    private ItemStack buildGolemEgg() {
        ItemStack egg = new ItemStack(Material.IRON_GOLEM_SPAWN_EGG);
        ItemMeta meta = egg.getItemMeta();
        meta.displayName(Component.text("시험 철골렘 스폰알"));
        meta.getPersistentDataContainer().set(trialItemKey, PersistentDataType.STRING, HamletIronGolemSpawner.HAMLET_IRON_GOLEM);
        meta.getPersistentDataContainer().set(trialKitIdKey, PersistentDataType.STRING, KIT_TRIAL_EGG);
        egg.setItemMeta(meta);
        return egg;
    }

    private ItemStack tagArmor(Material mat, String displayName, String kitId, ArmorGrade grade) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(displayName));
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(trialKitIdKey, PersistentDataType.STRING, kitId);
        meta.getPersistentDataContainer().set(ArmorGradeResolver.KEY_ARMOR_GRADE, PersistentDataType.STRING, grade.name());
        item.setItemMeta(meta);
        return item;
    }

    private static List<String> filterPrefix(List<String> candidates, String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return candidates.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(p)).toList();
    }

    private static <T extends RpgModuleHook> T findHook(IsekaiRpgRuntime runtime, Class<T> type) {
        for (RpgModuleHook h : runtime.hooks()) {
            if (type.isInstance(h)) {
                return type.cast(h);
            }
        }
        return null;
    }
}
