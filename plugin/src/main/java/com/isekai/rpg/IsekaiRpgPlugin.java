package com.isekai.rpg;

import com.isekai.rpg.content.FactionService;
import com.isekai.rpg.content.PrologueService;
import com.isekai.rpg.content.QuestService;
import com.isekai.rpg.content.TextChannel;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.defense.ArmorAttributeListener;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.entity.EndgameCommand;
import com.isekai.rpg.magic.V1MagicTrial;
import com.isekai.rpg.trial.StarterTrial;
import com.isekai.rpg.trial.V1CombatGate;
import com.isekai.rpg.trial.V1TrialPaperAdapter;
import com.isekai.rpg.ui.StatusGuiListener;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/**
 * Paper 1.21.8 Main Plugin Entry Point for IsekaiRpg.
 */
public final class IsekaiRpgPlugin extends JavaPlugin implements Listener, CommandExecutor {

    private IsekaiRpgRuntime runtime;
    private ArmorAttributeListener armorAttributeListener;

    public static IsekaiRpgRuntime createStandaloneServices(Path dataDir) {
        return IsekaiRpgRuntime.create(dataDir);
    }

    public IsekaiRpgRuntime runtime() {
        return runtime;
    }

    public ArmorAttributeListener armorAttributeListener() {
        return armorAttributeListener;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        int maxLevel = getConfig().getInt("rpg.max-level", PlayerRpgProfile.DEFAULT_MAX_LEVEL);
        String playersSubdir = V1CombatGate.isV1ToolsEnabled(this) ? "v1-trial/players" : "players";
        this.runtime = IsekaiRpgRuntime.create(getDataFolder().toPath(), maxLevel, getClassLoader(), playersSubdir);

        loadHamletProfilesFromConfig();
        wireDefenseBonusResolver();

        this.armorAttributeListener = new ArmorAttributeListener(runtime);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(armorAttributeListener, this);
        getServer().getPluginManager().registerEvents(
                new StatusGuiListener(runtime.profileService(), runtime.statusUiService()), this);

        registerCommand("status");
        registerCommand("rpg");
        registerCommand("quest");
        registerCommand("class");
        registerCommand("sayrpg");
        registerCommand("prologue");

        for (RpgModuleHook hook : runtime.hooks()) {
            hook.onEnable(this, runtime);
        }
        StarterTrial.register(this, runtime);
        V1TrialPaperAdapter.register(this, runtime);
        V1MagicTrial.register(this, runtime);
        EndgameCommand.register(this, runtime);

        // 20-tick (1s) task for human condition & non-combat unified defense natural recovery
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player player : Bukkit.getOnlinePlayers()) {
                UUID id = player.getUniqueId();
                PlayerRpgProfile profile = runtime.profileService().createOrLoad(id);
                profile.getCondition().tickSeconds(1);
                boolean resting = player.isSleeping();
                runtime.defaultDefenseService().tickNaturalRecovery(id, 1.0, resting);
                ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(player);
                player.sendActionBar(LegacyComponentSerializer.legacySection().deserialize(
                        runtime.statusUiService().renderActionBarSummary(id, grade)));
            }
        }, 20L, 20L);

        getLogger().info("IsekaiRpg v0.1.0 enabled (hamlet profile=" + runtime.prologueService().getActiveProfileId() + ").");
    }

    @Override
    public void onDisable() {
        if (runtime != null) {
            for (RpgModuleHook hook : runtime.hooks()) {
                hook.onDisable();
            }
            runtime.close();
        }
    }

    private void registerCommand(String name) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) {
            cmd.setExecutor(this);
        }
    }

    private void wireDefenseBonusResolver() {
        runtime.defaultDefenseService().setBonusMultiplierResolver((playerId, grade) -> {
            Player player = Bukkit.getPlayer(playerId);
            if (player == null) {
                return 1.0;
            }
            return ArmorGradeResolver.resolvePlayerBonusMultiplier(player, grade);
        });
    }

    private void loadHamletProfilesFromConfig() {
        ConfigurationSection hamletSection = getConfig().getConfigurationSection("hamlet");
        if (hamletSection == null) {
            return;
        }
        ConfigurationSection profilesSection = hamletSection.getConfigurationSection("profiles");
        if (profilesSection != null) {
            for (String profileKey : profilesSection.getKeys(false)) {
                ConfigurationSection ps = profilesSection.getConfigurationSection(profileKey);
                if (ps == null) {
                    continue;
                }
                String worldName = ps.getString("world", "world");
                List<Double> spawnCoords = ps.getDoubleList("spawn");
                double sx = spawnCoords.size() > 0 ? spawnCoords.get(0) : 363.0;
                double sy = spawnCoords.size() > 1 ? spawnCoords.get(1) : 69.0;
                double sz = spawnCoords.size() > 2 ? spawnCoords.get(2) : 116.0;
                float yaw = (float) ps.getDouble("yaw", -90.0);
                runtime.prologueService().registerProfile(
                        new PrologueService.HamletProfile(profileKey, worldName, sx, sy, sz, yaw));
            }
        }
        String active = hamletSection.getString("active-profile", "trial_r00");
        runtime.prologueService().setActiveProfile(active);
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        if (V1CombatGate.isV1ToolsEnabled(this)) {
            player.sendMessage(Component.text("§e[V1 전투 시험장] §f/v1hub §7명령 또는 진단 메뉴로 1인 전투 검증 허브를 열 수 있습니다."));
            return;
        }
        String joinState = runtime.prologueService().onPlayerJoin(id);
        if (joinState.contains("PROLOGUE")) {
            player.sendMessage(Component.text(runtime.prologueService().getProloguePrompt(id)));
            player.sendMessage(Component.text("§e/prologue complete §7명령으로 소환을 완료할 수 있습니다."));
        }
    }

    @EventHandler
    public void onAsyncChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        String sourceLang = sender.locale().getLanguage();
        String raw = PlainTextComponentSerializer.plainText().serialize(event.message());
        event.renderer((source, sourceDisplayName, message, viewer) -> {
            String targetLang = sourceLang;
            if (viewer instanceof Player viewerPlayer) {
                targetLang = viewerPlayer.locale().getLanguage();
            }
            String rendered = runtime.translationService().renderForPlayer(
                    TextChannel.VOICE_CHAT, raw, sourceLang, targetLang);
            return Component.text("<").append(sourceDisplayName).append(Component.text("> " + rendered));
        });
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase();
        if ("status".equals(cmd)) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(runtime.statusUiService().renderStatusText(null));
                return true;
            }
            if (args.length >= 1 && "text".equalsIgnoreCase(args[0])) {
                player.sendMessage(runtime.statusUiService().renderStatusText(player.getUniqueId()));
                return true;
            }
            if (args.length >= 2) {
                int amount = 1;
                try {
                    amount = Integer.parseInt(args[1]);
                } catch (NumberFormatException ignored) {
                }
                boolean ok = runtime.profileService().allocateStat(player.getUniqueId(), args[0], amount);
                player.sendMessage(ok ? "스탯 투자 완료." : "스탯 투자 실패(포인트 부족 또는 잘못된 스탯).");
                return true;
            }
            runtime.statusUiService().openStatusGui(player);
            return true;
        }

        if ("rpg".equals(cmd)) {
            if (args.length > 0 && "save".equalsIgnoreCase(args[0])) {
                runtime.profileService().saveAll();
                sender.sendMessage("모든 RPG 프로파일을 저장했습니다.");
                return true;
            }
            if (sender instanceof Player player) {
                sender.sendMessage(runtime.statusUiService().renderStatusText(player.getUniqueId()));
            } else {
                sender.sendMessage("IsekaiRpg v0.1.0 | Active Hamlet Profile: " + runtime.prologueService().getActiveProfileId());
            }
            return true;
        }

        if ("quest".equals(cmd)) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("플레이어만 사용할 수 있는 명령입니다.");
                return true;
            }
            UUID id = player.getUniqueId();
            if (args.length > 0 && "accept".equalsIgnoreCase(args[0])) {
                String st = runtime.questService().acceptFirstQuest(id);
                player.sendMessage("첫 퀘스트 상태: " + st);
                return true;
            }
            if (args.length > 0 && "complete".equalsIgnoreCase(args[0])) {
                boolean done = runtime.questService().completeFirstQuest(id, runtime.questService().areFirstQuestStepsCompleted(id));
                player.sendMessage(done ? "퀘스트를 완료했습니다!" : "아직 완료 조건이 충족되지 않았습니다.");
                return true;
            }
            if (args.length > 0 && "rep".equalsIgnoreCase(args[0])) {
                int rep = runtime.factionService().getReputation(id, FactionService.FACTION_VALENTIA_CROWN);
                player.sendMessage("발렌티아 왕국 평판: " + rep);
                return true;
            }
            player.sendMessage("첫 퀘스트(Q001_SOLEIL_WELCOME) 상태: " + runtime.questService().getQuestState(id, QuestService.QUEST_FIRST));
            return true;
        }

        if ("class".equals(cmd)) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("플레이어만 사용할 수 있는 명령입니다.");
                return true;
            }
            UUID id = player.getUniqueId();
            if (args.length >= 2 && "select".equalsIgnoreCase(args[0])) {
                if (V1CombatGate.isV1ToolsEnabled(this)) {
                    player.sendMessage("V1 시험 월드에서는 검사 전직서를 사용해 전직할 수 있습니다.");
                    return true;
                }
                boolean ok = runtime.classService().selectStarterClass(id, args[1]);
                player.sendMessage(ok ? "기본 직업을 선택했습니다: " + args[1] : "선택할 수 없는 직업입니다.");
                return true;
            }
            if (args.length >= 2 && "advance".equalsIgnoreCase(args[0])) {
                boolean ok = runtime.classService().advanceClass(id, args[1]);
                player.sendMessage(ok ? "전직 완료: " + args[1] : "전직 조건(레벨/계열)을 충족하지 못했습니다.");
                return true;
            }
            player.sendMessage("현재 직업: " + runtime.profileService().createOrLoad(id).getJobDisplayName());
            return true;
        }

        if ("sayrpg".equals(cmd)) {
            if (args.length < 2) {
                sender.sendMessage("사용법: /sayrpg <targetLang> <message>");
                return true;
            }
            String targetLang = args[0];
            StringBuilder msg = new StringBuilder();
            for (int i = 1; i < args.length; i++) {
                if (i > 1) msg.append(' ');
                msg.append(args[i]);
            }
            String sourceLang = sender instanceof Player p ? p.locale().getLanguage() : "ko";
            sender.sendMessage(runtime.translationService().renderForPlayer(
                    TextChannel.VOICE_CHAT, msg.toString(), sourceLang, targetLang));
            return true;
        }

        if ("prologue".equals(cmd)) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage("플레이어만 사용할 수 있는 명령입니다.");
                return true;
            }
            UUID id = player.getUniqueId();
            if (args.length > 0 && "complete".equalsIgnoreCase(args[0])) {
                runtime.prologueService().completePrologue(id);
                PrologueService.HamletProfile hp = runtime.prologueService().getActiveProfile();
                World targetWorld = Bukkit.getWorld(hp.worldName());
                if (targetWorld != null) {
                    player.teleport(new Location(targetWorld, hp.spawnX(), hp.spawnY(), hp.spawnZ(), hp.yaw(), 0.0f));
                }
                player.sendMessage("솔레이유 촌에 도착했습니다. /status 로 상태창을 확인하세요.");
                return true;
            }
            if (args.length >= 3 && "origin".equalsIgnoreCase(args[0])) {
                runtime.prologueService().setOriginContext(id, args[1], args[2]);
                player.sendMessage("현실 기억이 기록되었습니다.");
                return true;
            }
            player.sendMessage(runtime.prologueService().getProloguePrompt(id));
            return true;
        }

        return false;
    }
}
