package com.isekai.combat.server;

import com.isekai.combat.server.combat.CombatSystem;
import com.isekai.combat.server.combat.Fighter;
import com.isekai.combat.server.combat.HitResolver;
import com.isekai.combat.server.dummy.DummyManager;
import com.isekai.combat.server.golem.Arena;
import com.isekai.combat.server.golem.GolemBoss;
import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GameServer;
import com.isekai.combat.server.platform.ModItem;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.Tuning;

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 서버 쪽 1차 목표(견습검사 근접전투 + 철골렘 보스전) 전부를 묶는 곳. 예전 Paper 플러그인 진입점(IsekaiCombatPhase1Plugin)을
 * 그대로 옮겼고, 마인크래프트 이벤트는 fabric 패키지(IsekaiCombatMod)가 받아서 여기의 on... 메서드를 부른다.
 */
public final class CombatServer {

    private final GameServer server;
    private ServerConfig config;
    private CombatSystem combat;
    private DummyManager dummies;
    private GolemBoss boss;
    private Arena arena;
    private final DebugService debug = new DebugService();
    private UiService ui;
    private TrainCommand train;
    private long tickCount;

    public CombatServer(GameServer server) {
        this.server = server;
    }

    /** 서버가 켜졌을 때(월드가 다 열린 뒤) 한 번 */
    public void start() {
        loadConfig();
        loadTuning();
        Net.init(server);

        // 모션·모델 파일 판독(서버와 클라이언트가 같은 파일)
        MotionTrack.Assets assets = MotionTrack.assets();
        GolemDefs.skeleton();
        GolemDefs.anims();
        server.log().info(String.format("모션 파일 로드: 플레이어 모션 %d개, 칼날 길이 %.2f블록, 골렘 모션 %d개",
                assets.tracks.size(), assets.bladeLengthBlocks(), GolemDefs.anims().clips().size()));

        combat = new CombatSystem(this);
        combat.hits = new HitResolver(combat);
        debug.init(combat);
        dummies = new DummyManager(this, combat);
        arena = new Arena(server, config);
        boss = new GolemBoss(this, combat, arena);
        ui = new UiService(this, combat);
        train = new TrainCommand(this, combat);
        combat.addTargets(dummies);
        combat.addTargets(boss);

        for (GamePlayer p : server.online()) combat.join(p);

        if (config.arena.buildOnStart) {
            server.later(1, () -> {
                server.log().info("경기장 생성: 블록 " + arena.build() + "개");
                Arena.Spot e = arena.entrance();
                e.world().setSpawn(e.pos(), e.yaw());
                // 시험 서버: 맑은 낮 고정(스크린샷·시야)
                e.world().fixClearDay();
            });
        }
        // 피드백 3: 시험 지도 정리(몹·말·상인·순찰대 없음, 발전 과제 알림 없음). config.json testMap.quiet (기본 켬)
        if (config.testMap.quiet) {
            server.later(1, () -> {
                server.quietWorlds();
                int n = server.removeStrayMobs(this::isOurEntity);
                server.log().info("시험 지도 정리: 몹 생성 끔, 남아 있던 개체 " + n + "마리 제거");
            });
        }
        server.log().info("이세계 근접전투 1차 목표 활성화 완료 (/train, 전투 판정 20틱 루프)");
    }

    /** 서버가 꺼질 때 */
    public void stop() {
        if (dummies != null) dummies.clear();
        if (boss != null) boss.remove();
        if (combat != null) for (GamePlayer p : server.online()) combat.quit(p);
    }

    /** 매 서버 틱(20TPS) */
    public void tick() {
        if (combat == null) return;
        combat.tickAll();
        dummies.tick();
        boss.tick();
        if (config.testMap.quiet && ++tickCount % 200 == 0) server.removeStrayMobs(this::isOurEntity);
    }

    private Path configFile() { return server.configDir().resolve("config.json"); }

    private void loadConfig() {
        try {
            config = ServerConfig.load(configFile());
        } catch (Exception e) {
            server.log().warn("config.json 읽기 실패, 기본값 사용: " + e.getMessage());
            config = new ServerConfig();
        }
    }

    public void saveConfig() {
        try {
            config.save(configFile());
        } catch (Exception e) {
            server.log().warn("config.json 저장 실패: " + e.getMessage());
        }
    }

    private void loadTuning() {
        Path f = server.configDir().resolve("combat-tuning.json");
        try {
            if (!Files.exists(f)) {
                Files.createDirectories(f.getParent());
                Files.writeString(f, new Tuning().toJson(), StandardCharsets.UTF_8);
            }
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                Tuning.set(Tuning.load(r));
            }
        } catch (Exception e) {
            server.log().warn("combat-tuning.json 읽기 실패, 기본값 사용: " + e.getMessage());
            Tuning.set(new Tuning());
        }
    }

    public GameServer server() { return server; }
    public ServerConfig config() { return config; }
    public CombatSystem combat() { return combat; }
    public DummyManager dummies() { return dummies; }
    public GolemBoss boss() { return boss; }
    public Arena arena() { return arena; }
    public DebugService debug() { return debug; }
    public UiService ui() { return ui; }
    public TrainCommand train() { return train; }

    /** 우리 골렘·허수아비인가(바닐라 피해·상호작용 막기) */
    public boolean isOurEntity(UUID id) {
        return dummies != null && (dummies.isDummy(id) || boss.isCarrier(id));
    }

    /** 전투 모드(검을 뽑았거나 맨손 자세)인가: 바닐라 공격·사용·버리기를 막는다 */
    public boolean inCombat(GamePlayer p) {
        Fighter f = combat == null ? null : combat.fighter(p);
        return f != null && f.stance != Fighter.Stance.SHEATHED;
    }

    // ------------------------------------------------------------ 이벤트
    public void onJoin(GamePlayer p) {
        if (combat == null) return;
        Fighter f = combat.join(p);
        server.later(20, () -> {
            if (!p.online()) return;
            debug.sync(p);
            combat.syncOthersTo(p);
            dummies.syncTo(p);
            boss.syncTo(p);
            ui.sendStatus(f);
        });
    }

    public void onQuit(GamePlayer p) {
        if (combat != null) combat.quit(p);
    }

    /**
     * 00번 6장: 전투 모드 중 바닐라 근접 피해는 0(우리 판정과 중복 금지). 허수아비·골렘은 바닐라 피해를 전혀 받지 않음.
     * victim/attacker 는 개체 UUID(공격자가 없으면 null). 돌려주는 값이 false 면 바닐라 피해 취소
     */
    public boolean allowVanillaDamage(UUID victim, UUID attacker, GamePlayer attackerPlayer) {
        if (isOurEntity(victim)) return false;
        if (attacker != null && isOurEntity(attacker)) return false;
        if (attackerPlayer != null && inCombat(attackerPlayer)) return false;
        return true;
    }

    /**
     * 우리 아이템 우클릭(전직서·수문장의 핵). true 를 돌려주면 처리함(바닐라 동작 없음).
     * 전투 모드 중 우클릭 = 막기라서 아이템 사용은 하지 않는다.
     */
    public boolean useItem(GamePlayer p, ModItem item) {
        if (inCombat(p)) return true;
        switch (item) {
            case SCROLL -> { ui.requestClassChange(p); return true; }
            case CORE -> {
                String err = boss.spawn(p, 1);
                if (err != null) Net.toast(p, err, 1);
                else consumeHeld(p, ModItem.CORE);
                return true;
            }
            case POTION -> {
                Net.toast(p, "치유 물약은 퀵 아이템 칸에서 4로 사용합니다", 1);
                return true;
            }
            default -> { return false; }
        }
    }

    private void consumeHeld(GamePlayer p, ModItem item) {
        for (int i = 0; i < p.inventorySize(); i++) {
            if (item.code.equals(p.itemAt(i))) {
                p.setCountAt(i, p.countAt(i) - 1);
                return;
            }
        }
    }

    public void onDeath(GamePlayer p) {
        if (combat == null) return;
        Fighter f = combat.fighter(p);
        if (f != null) combat.leaveCombat(f, true);
        if (boss.present() && arena.inside(p.feet(), 6)) boss.resetToDormant("플레이어 사망");
    }

    /**
     * 부활 직후(새 플레이어 개체). 보스전 중이거나 경기장 근처에서 죽었으면 경기장 입구로.
     * diedNearArena: 죽은 위치가 경기장 근처였는가
     */
    public void onRespawn(GamePlayer p, boolean diedNearArena) {
        if (combat == null) return;
        Fighter f = combat.fighter(p);
        if (boss.present() || diedNearArena) {
            Arena.Spot e = arena.entrance();
            p.teleport(e.world(), e.pos(), e.yaw(), e.pitch());
        }
        if (f != null) {
            f.player = p;
            server.later(2, () -> {
                f.recompute();
                f.def = f.d.maxDef;
                f.stamina = f.d.maxStamina;
                f.stagger = 0;
                f.exhausted = false;
                combat.syncMaxHealth(f);
                p.setHealth(f.d.maxHp);
            });
        }
    }

    /** 바닐라 물병(우리 아이템 아님)을 마셨을 때: 목마름 회복 */
    public void onDrinkWater(GamePlayer p) {
        Fighter f = combat == null ? null : combat.fighter(p);
        if (f != null) f.profile.thirst = 100;
    }

    /** 침대에서 일어났을 때: 피로 회복 */
    public void onWakeUp(GamePlayer p) {
        Fighter f = combat == null ? null : combat.fighter(p);
        if (f != null) f.profile.fatigue = 0;
    }

    /** 훈련장 명령 권한 */
    public boolean mayTrain(GamePlayer p) {
        return p == null || p.privileged() || config.train.allowAll;
    }

    // ------------------------------------------------------------ 클라이언트 메시지
    public void onClientMessage(GamePlayer player, byte[] message) {
        if (combat == null || message.length == 0) return;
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
                    else if (mayTrain(player)) train.execute(TrainCommand.Sender.of(player), parts);
                    else Net.toast(player, "훈련장 메뉴는 권한이 있는 사람만 쓸 수 있습니다", 1);
                }
                default -> {}
            }
        } catch (Exception ex) {
            server.log().warn("클라이언트 메시지 처리 오류: " + ex);
        }
    }
}
