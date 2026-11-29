package com.isekai.combat.plugin;

import com.isekai.combat.plugin.combat.CombatSystem;
import com.isekai.combat.plugin.combat.Fighter;
import com.isekai.combat.plugin.combat.HitResolver;
import com.isekai.combat.plugin.dummy.DummyManager;
import com.isekai.combat.plugin.golem.Arena;
import com.isekai.combat.plugin.golem.GolemBoss;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBedLeaveEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;

import java.io.File;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Paper 1.21.8 플러그인 진입점. 1차 목표(견습검사 근접전투 + 철골렘 보스전) 서버 쪽 전부를 등록한다.
 */
public final class IsekaiCombatPhase1Plugin extends JavaPlugin implements Listener, PluginMessageListener {

    private CombatSystem combat;
    private DummyManager dummies;
    private GolemBoss boss;
    private Arena arena;
    private final DebugService debug = new DebugService();
    private UiService ui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadTuning();
        Items.init(this);
        Net.init(this);

        // 모션·모델 파일 판독(서버와 클라이언트가 같은 파일)
        MotionTrack.Assets assets = MotionTrack.assets();
        GolemDefs.skeleton();
        GolemDefs.anims();
        getLogger().info(String.format("모션 파일 로드: 플레이어 모션 %d개, 칼날 길이 %.2f블록, 골렘 모션 %d개",
                assets.tracks.size(), assets.bladeLengthBlocks(), GolemDefs.anims().clips().size()));

        combat = new CombatSystem(this);
        combat.hits = new HitResolver(combat);
        debug.init(combat);
        dummies = new DummyManager(this, combat);
        arena = new Arena(getConfig());
        boss = new GolemBoss(this, combat, arena);
        ui = new UiService(this, combat);
        combat.addTargets(dummies);
        combat.addTargets(boss);

        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getMessenger().registerIncomingPluginChannel(this, Proto.CHANNEL_C2S, this);
        Bukkit.getMessenger().registerOutgoingPluginChannel(this, Proto.CHANNEL_S2C);

        PluginCommand cmd = getCommand("train");
        if (cmd != null) {
            TrainCommand exec = new TrainCommand(this, combat);
            cmd.setExecutor(exec);
            cmd.setTabCompleter(exec);
        }
        for (Player p : Bukkit.getOnlinePlayers()) combat.join(p);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            combat.tickAll();
            dummies.tick();
            boss.tick();
        }, 1L, 1L);
        if (getConfig().getBoolean("arena.buildOnStart", false)) {
            Bukkit.getScheduler().runTask(this, () -> {
                getLogger().info("경기장 생성: 블록 " + arena.build() + "개");
                arena.world().setSpawnLocation(arena.entrance());
                // 시험 서버: 맑은 낮 고정(스크린샷·시야)
                arena.world().setStorm(false);
                arena.world().setThundering(false);
                arena.world().setTime(6000);
                arena.world().setGameRule(org.bukkit.GameRule.DO_WEATHER_CYCLE, false);
                arena.world().setGameRule(org.bukkit.GameRule.DO_DAYLIGHT_CYCLE, false);
            });
        }
        // 피드백 3: 시험 지도 정리(몹·말·상인·순찰대 없음, 발전 과제 알림 없음). config.yml testMap.quiet (기본 켬)
        if (getConfig().getBoolean("testMap.quiet", true)) {
            Bukkit.getScheduler().runTask(this, this::quietTestWorlds);
            Bukkit.getScheduler().runTaskTimer(this, this::removeStrayMobs, 200L, 200L);
        }
        getLogger().info("이세계 근접전투 1차 목표 플러그인 활성화 완료 (/train, 전투 판정 20틱 루프)");
    }

    /** 시험 서버 월드 규칙: 몹 자연 생성·불면증(팬텀)·순찰대·떠돌이 상인 끔, 발전 과제 알림 끔 */
    private void quietTestWorlds() {
        for (org.bukkit.World w : Bukkit.getWorlds()) {
            w.setGameRule(org.bukkit.GameRule.DO_MOB_SPAWNING, false);
            w.setGameRule(org.bukkit.GameRule.DO_INSOMNIA, false);
            w.setGameRule(org.bukkit.GameRule.DO_PATROL_SPAWNING, false);
            w.setGameRule(org.bukkit.GameRule.DO_TRADER_SPAWNING, false);
            w.setGameRule(org.bukkit.GameRule.ANNOUNCE_ADVANCEMENTS, false);
            w.setGameRule(org.bukkit.GameRule.SPAWN_RADIUS, 0);
        }
        int n = removeStrayMobs();
        getLogger().info("시험 지도 정리: 몹 생성 끔, 남아 있던 개체 " + n + "마리 제거");
    }

    /** 우리 골렘·허수아비를 뺀 살아 있는 개체(말·동물·몬스터 등) 제거 */
    private int removeStrayMobs() {
        int n = 0;
        for (org.bukkit.World w : Bukkit.getWorlds()) {
            for (org.bukkit.entity.Entity e : w.getEntities()) {
                if (!(e instanceof org.bukkit.entity.LivingEntity) || e instanceof Player) continue;
                if (e.getScoreboardTags().contains("isekai_golem") || e.getScoreboardTags().contains("isekai_dummy")) continue;
                if (e instanceof org.bukkit.entity.ArmorStand) continue;
                e.remove();
                n++;
            }
        }
        return n;
    }

    private void loadTuning() {
        File f = new File(getDataFolder(), "combat-tuning.json");
        try {
            if (!f.exists()) {
                getDataFolder().mkdirs();
                Files.writeString(f.toPath(), new Tuning().toJson(), StandardCharsets.UTF_8);
            }
            try (Reader r = new InputStreamReader(Files.newInputStream(f.toPath()), StandardCharsets.UTF_8)) {
                Tuning.set(Tuning.load(r));
            }
        } catch (Exception e) {
            getLogger().warning("combat-tuning.json 읽기 실패, 기본값 사용: " + e.getMessage());
            Tuning.set(new Tuning());
        }
    }

    @Override
    public void onDisable() {
        if (dummies != null) dummies.clear();
        if (boss != null) boss.remove();
        if (combat != null) for (Player p : Bukkit.getOnlinePlayers()) combat.quit(p);
        Bukkit.getMessenger().unregisterIncomingPluginChannel(this);
        Bukkit.getMessenger().unregisterOutgoingPluginChannel(this);
    }

    public CombatSystem combat() { return combat; }
    public DummyManager dummies() { return dummies; }
    public GolemBoss boss() { return boss; }
    public Arena arena() { return arena; }
    public DebugService debug() { return debug; }
    public UiService ui() { return ui; }

    // ------------------------------------------------------------ 이벤트
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Fighter f = combat.join(p);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            debug.sync(p);
            combat.syncOthersTo(p);
            dummies.syncTo(p);
            boss.syncTo(p);
            ui.sendStatus(f);
        }, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        combat.quit(e.getPlayer());
    }

    /** 00번 6장: 전투 모드 중 바닐라 근접 피해는 0(우리 판정과 중복 금지). 허수아비·골렘은 바닐라 피해를 전혀 받지 않음 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamageBy(EntityDamageByEntityEvent e) {
        if (dummies.isDummy(e.getEntity().getUniqueId()) || boss.isCarrier(e.getEntity().getUniqueId())) {
            e.setCancelled(true);
            return;
        }
        if (boss.isCarrier(e.getDamager().getUniqueId())) { e.setCancelled(true); return; }
        if (e.getDamager() instanceof Player p) {
            Fighter f = combat.fighter(p);
            if (f != null && f.stance != Fighter.Stance.SHEATHED) e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (dummies.isDummy(e.getEntity().getUniqueId()) || boss.isCarrier(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onTarget(EntityTargetEvent e) {
        if (boss.isCarrier(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Fighter f = combat.fighter(p);
        String id = Items.id(e.getItem());
        if (f != null && f.stance != Fighter.Stance.SHEATHED) {
            e.setCancelled(true); // 전투 모드 중 우클릭 = 막기, 좌클릭 = 베기(바닐라 동작 없음)
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (Items.SCROLL.equals(id)) {
            e.setCancelled(true);
            ui.requestClassChange(p);
        } else if (Items.CORE.equals(id)) {
            e.setCancelled(true);
            String err = boss.spawn(p.getLocation(), 1);
            if (err != null) Net.toast(p, err, 1);
            else {
                var item = e.getItem();
                item.setAmount(item.getAmount() - 1);
            }
        } else if (Items.isConsumable(e.getItem())) {
            e.setCancelled(true); // 치유 물약은 퀵 아이템(4)으로
        }
    }

    @EventHandler
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null && f.stance != Fighter.Stance.SHEATHED) e.setCancelled(true);
        if (dummies.isDummy(e.getRightClicked().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null && f.stance != Fighter.Stance.SHEATHED) e.setCancelled(true);
    }

    @EventHandler
    public void onHeld(PlayerItemHeldEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null && f.stance != Fighter.Stance.SHEATHED) e.setCancelled(true); // 01번 2장: 숫자키·휠로 손의 물건이 바뀌지 않음
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null && f.stance != Fighter.Stance.SHEATHED) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
        Fighter f = combat.fighter(e.getEntity());
        if (f != null) combat.leaveCombat(f, true);
        if (boss.present() && arena.inside(Net.vec(e.getEntity().getLocation()), 6)) boss.resetToDormant("플레이어 사망");
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (boss.present() || arena.inside(Net.vec(e.getPlayer().getLocation()), 6)) e.setRespawnLocation(arena.entrance());
        if (f != null) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                f.recompute();
                f.def = f.d.maxDef;
                f.stamina = f.d.maxStamina;
                f.stagger = 0;
                f.exhausted = false;
                combat.syncMaxHealth(f);
                e.getPlayer().setHealth(f.d.maxHp);
            }, 2L);
        }
    }

    @EventHandler
    public void onConsume(PlayerItemConsumeEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null && e.getItem().getType() == Material.POTION && Items.id(e.getItem()) == null) {
            f.profile.thirst = 100;
        }
    }

    @EventHandler
    public void onBed(PlayerBedLeaveEvent e) {
        Fighter f = combat.fighter(e.getPlayer());
        if (f != null) f.profile.fatigue = 0;
    }

    // ------------------------------------------------------------ 클라이언트 메시지
    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, byte @NotNull [] message) {
        if (!Proto.CHANNEL_C2S.equals(channel) || message.length == 0) return;
        try {
            Proto.Reader r = new Proto.Reader(message);
            switch (r.type) {
                case Proto.C2S_HELLO -> {
                    int ver = r.i();
                    if (ver != Proto.PROTOCOL_VERSION) Net.toast(player, "클라이언트 모드 버전이 서버와 다릅니다", 1);
                    Fighter f = combat.fighter(player);
                    if (f != null) ui.sendStatus(f);
                    debug.sync(player);
                }
                case Proto.C2S_INPUT -> {
                    int kind = r.b();
                    int a = r.available() >= 4 ? r.i() : 0;
                    int b = r.available() >= 4 ? r.i() : 0;
                    combat.onInput(player, kind, a, b);
                }
                case Proto.C2S_KEYS -> combat.onKeys(player, r.i());
                case Proto.C2S_CURVE -> combat.onCurve(player, r.i(), r.f(), r.f());
                case Proto.C2S_AIM -> combat.onAim(player, r.f(), r.f());
                case Proto.C2S_COMMAND -> {
                    String cmd = r.s();
                    String[] parts = cmd.trim().split("\\s+");
                    if (parts.length > 0 && parts[0].equals("ui")) ui.handle(player, parts);
                    else if (player.isOp() || player.hasPermission("isekaicombat.train") || getConfig().getBoolean("train.allowAll", false)) Bukkit.dispatchCommand(player, "train " + cmd);
                    else Net.toast(player, "훈련장 메뉴는 권한이 있는 사람만 쓸 수 있습니다", 1);
                }
                default -> {}
            }
        } catch (Exception ex) {
            getLogger().warning("클라이언트 메시지 처리 오류: " + ex);
        }
    }
}
