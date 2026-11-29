package com.isekai.combat.server;

import com.isekai.combat.server.combat.CombatSystem;
import com.isekai.combat.server.combat.Fighter;
import com.isekai.combat.server.dummy.DummyManager;
import com.isekai.combat.server.golem.Arena;
import com.isekai.combat.server.golem.GolemBoss;
import com.isekai.combat.server.platform.GamePlayer;
import com.isekai.combat.server.platform.GamePlayer.MsgColor;
import com.isekai.combat.server.platform.ModItem;
import com.isekai.combat.server.profile.Profile;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 00번 8장 결정: 훈련장 기능은 J 메뉴와 /train 명령어 둘 다(OP, 서버 콘솔 가능).
 * J 메뉴 버튼도 내부적으로 이 명령을 실행한다. 콘솔에서는 [플레이어]를 생략하면 접속 중인 첫 플레이어가 대상.
 * 명령 등록(브리가디어)은 fabric 패키지 TrainBrigadier 가 하고, 실제 처리는 여기서 한다.
 */
public final class TrainCommand {

    /** 명령을 보낸 쪽: 플레이어 또는 서버 콘솔(RCON 포함) */
    public interface Sender {
        /** 플레이어가 보냈으면 그 플레이어, 콘솔이면 null */
        GamePlayer player();

        void reply(String text, MsgColor color);

        static Sender of(GamePlayer p) {
            return new Sender() {
                @Override public GamePlayer player() { return p; }
                @Override public void reply(String text, MsgColor color) { p.message(text, color); }
            };
        }
    }

    public static final String USAGE = "사용법: /train <dummy|clear|kit|sword|core|debug|dmgnum|insight|lag|log|level|xp|class|stat|statsreset|points|skill|prof|fill|god|lockcond|preset|boss|arena|status>";

    private final CombatServer plugin;
    private final CombatSystem cs;

    public TrainCommand(CombatServer plugin, CombatSystem cs) {
        this.plugin = plugin;
        this.cs = cs;
    }

    private void ok(Sender s, String m) {
        s.reply(m, MsgColor.GREEN);
        if (s.player() != null) Net.toast(s.player(), m, 3);
    }

    private void err(Sender s, String m) {
        s.reply(m, MsgColor.RED);
        if (s.player() != null) Net.toast(s.player(), m, 1);
    }

    private GamePlayer target(Sender s, String[] args, int idx) {
        if (args.length > idx) {
            GamePlayer p = plugin.server().player(args[idx]);
            if (p != null) return p;
        }
        if (s.player() != null) return s.player();
        return plugin.server().online().stream().findFirst().orElse(null);
    }

    /** 권한 확인은 부르는 쪽(명령 등록·J 메뉴)에서 이미 했다 */
    public void execute(Sender s, String[] a) {
        if (a.length == 0 || (a.length == 1 && a[0].isEmpty())) {
            s.reply(USAGE, MsgColor.GOLD);
            return;
        }
        try {
            run(s, a);
        } catch (Exception e) {
            err(s, "명령 처리 실패: " + e.getMessage());
        }
        if (s.player() != null) {
            Fighter f = cs.fighter(s.player());
            if (f != null) plugin.ui().sendTrain(f);
        }
    }

    private void run(Sender s, String[] a) throws Exception {
        String sub = a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "dummy" -> {
                DummyManager.Mode mode = DummyManager.Mode.of(a.length > 1 ? a[1] : "still");
                GamePlayer p = target(s, a, 2);
                Vec3 at;
                float yaw;
                com.isekai.combat.server.platform.GameWorld world;
                if (p != null) {
                    Vec3 dir = p.lookDir().withY(0).normalize();
                    double dist = a.length > 3 ? Double.parseDouble(a[3]) : 1.9;
                    at = p.feet().add(dir.scale(dist));
                    yaw = p.yaw() + 180f;
                    world = p.world();
                } else {
                    Arena.Spot e = plugin.arena().entrance();
                    at = e.pos();
                    yaw = e.yaw();
                    world = e.world();
                }
                plugin.dummies().spawn(world, at, yaw, mode);
                ok(s, String.format(Locale.ROOT, "허수아비(%s)를 소환했습니다 [%.1f, %.1f, %.1f]", mode.korean, at.x(), at.y(), at.z()));
            }
            case "clear" -> ok(s, "허수아비 " + plugin.dummies().clear() + "개를 제거했습니다");
            case "kit" -> {
                Fighter f = cs.fighter(target(s, a, 1));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                cs.grantStarterIfNeeded(f, true);
                ok(s, "기본 장비를 다시 지급했습니다");
            }
            case "sword" -> {
                GamePlayer p = target(s, a, 1);
                if (p == null) { err(s, "대상 플레이어가 없습니다"); return; }
                p.setItem(0, ModItem.SWORD, 1);
                ok(s, "견습 직검을 지급했습니다");
            }
            case "core" -> {
                GamePlayer p = target(s, a, 1);
                if (p == null) { err(s, "대상 플레이어가 없습니다"); return; }
                p.giveItem(ModItem.CORE, 1);
                ok(s, "수문장의 핵을 지급했습니다");
            }
            case "debug" -> {
                if (a.length < 3) { err(s, "사용법: /train debug <blade|hurtbox|contact|path|all> <on|off> [플레이어]"); return; }
                GamePlayer p = target(s, a, 3);
                if (p == null) { err(s, "대상 플레이어가 없습니다"); return; }
                boolean on = a[2].equalsIgnoreCase("on");
                DebugService.Toggles t = plugin.debug().of(p.uuid());
                switch (a[1]) {
                    case "blade" -> t.blade = on;
                    case "hurtbox" -> t.hurtbox = on;
                    case "contact" -> t.contact = on;
                    case "path" -> t.path = on;
                    case "all" -> { t.blade = on; t.hurtbox = on; t.contact = on; t.path = on; }
                    default -> { err(s, "알 수 없는 표시 항목: " + a[1]); return; }
                }
                plugin.debug().sync(p);
                ok(s, "표시 " + korDebug(a[1]) + " " + (on ? "켬" : "끔"));
            }
            case "dmgnum", "insight", "god" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                boolean on = a.length > 1 && a[1].equalsIgnoreCase("on");
                if (sub.equals("dmgnum")) { f.showDamageNumbers = on; ok(s, "피해 숫자 " + (on ? "켬" : "끔")); }
                else if (sub.equals("insight")) { f.debugInsightMax = on; ok(s, "통찰 최대처럼 보기 " + (on ? "켬" : "끔")); }
                else { f.god = on; ok(s, "무적 " + (on ? "켬" : "끔")); }
            }
            case "lag" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.lagSimMs = Integer.parseInt(a[1]);
                ok(s, "지연 흉내 " + f.lagSimMs + "ms");
            }
            case "log" -> {
                if (a.length > 1 && a[1].equals("save")) {
                    Path f = cs.log.save(plugin.server().gameDir());
                    ok(s, "판정 기록을 저장했습니다: " + f.toAbsolutePath());
                } else if (a.length > 1 && a[1].equals("clear")) {
                    cs.log.clear();
                    ok(s, "판정 기록을 비웠습니다");
                } else {
                    var list = cs.log.entries();
                    s.reply("=== 판정 기록 (" + list.size() + "건) ===", MsgColor.GOLD);
                    for (int i = Math.max(0, list.size() - 10); i < list.size(); i++) s.reply(list.get(i).time() + " " + list.get(i).line(), MsgColor.WHITE);
                }
            }
            case "level" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                int lv = Math.max(1, Math.min(50, Integer.parseInt(a[1])));
                int gained = lv - f.profile.level;
                f.profile.level = lv;
                f.profile.xp = 0;
                if (gained > 0) { f.profile.statPoints += gained * 5; f.profile.skillPoints += gained; }
                f.profile.save(f.player);
                ok(s, "레벨을 " + lv + "(으)로 바꿨습니다");
            }
            case "xp" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                cs.addXp(f, Integer.parseInt(a[1]));
                ok(s, "경험치 +" + a[1]);
            }
            case "class" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                boolean sw = a[1].equalsIgnoreCase("swordsman") || a[1].equals("견습검사");
                if (sw) cs.changeClass(f, JobClass.APPRENTICE_SWORDSMAN);
                else {
                    f.profile.job = JobClass.NONE;
                    f.profile.save(f.player);
                    f.recompute();
                    cs.syncMaxHealth(f);
                }
                ok(s, "직업을 " + (sw ? "견습검사" : "무직") + "(으)로 바꿨습니다");
            }
            case "stat" -> {
                Fighter f = cs.fighter(target(s, a, 3));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                int v = Math.max(1, Math.min(100, Integer.parseInt(a[2])));
                if (a[1].equalsIgnoreCase("all")) for (Stat st : Stat.values()) f.profile.stats.put(st, v);
                else f.profile.stats.put(parseStat(a[1]), v);
                f.profile.save(f.player);
                f.recompute();
                cs.syncMaxHealth(f);
                ok(s, (a[1].equalsIgnoreCase("all") ? "모든 스탯" : parseStat(a[1]).korean) + "을(를) " + v + "(으)로 바꿨습니다");
            }
            case "statsreset" -> {
                Fighter f = cs.fighter(target(s, a, 1));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                int refund = 0;
                for (Stat st : Stat.values()) { refund += Math.max(0, f.profile.stat(st) - 10); f.profile.stats.put(st, 10); }
                f.profile.statPoints += refund;
                f.profile.save(f.player);
                f.recompute();
                cs.syncMaxHealth(f);
                ok(s, "스탯을 되돌렸습니다(포인트 " + refund + " 반환)");
            }
            case "points" -> {
                Fighter f = cs.fighter(target(s, a, 3));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.profile.statPoints = Integer.parseInt(a[1]);
                f.profile.skillPoints = Integer.parseInt(a[2]);
                f.profile.save(f.player);
                ok(s, "스탯 포인트 " + a[1] + ", 스킬 포인트 " + a[2]);
            }
            case "skill" -> {
                Fighter f = cs.fighter(target(s, a, 3));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                String id = a[1].toUpperCase(Locale.ROOT);
                int lv = Math.max(0, Math.min(5, Integer.parseInt(a[2])));
                f.profile.skillLevels.put(id, lv);
                if (lv > 0) f.profile.placeDefaultSlot(id);
                f.profile.save(f.player);
                ok(s, UiService.skillName(id) + " 단계를 " + lv + "(으)로 바꿨습니다");
            }
            case "prof" -> {
                Fighter f = cs.fighter(target(s, a, 3));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.profile.proficiency.put(a[1].toUpperCase(Locale.ROOT), Double.parseDouble(a[2]));
                f.profile.save(f.player);
                ok(s, UiService.skillName(a[1].toUpperCase(Locale.ROOT)) + " 숙련 점수를 " + a[2] + "(으)로 바꿨습니다");
            }
            case "fill" -> {
                Fighter f = cs.fighter(target(s, a, 1));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.recompute();
                f.player.setHealth(f.d.maxHp);
                f.def = f.d.maxDef;
                f.stamina = f.d.maxStamina;
                f.exhausted = false;
                f.stagger = 0;
                ok(s, "체력·방어도·스태미나를 채웠습니다");
            }
            case "stamina" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.stamina = Double.parseDouble(a[1]);
                ok(s, "스태미나를 " + a[1] + "(으)로 바꿨습니다");
            }
            case "lockcond" -> {
                Fighter f = cs.fighter(target(s, a, 2));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.profile.conditionsLocked = a.length > 1 && a[1].equalsIgnoreCase("on");
                f.profile.save(f.player);
                ok(s, "인간 조건 고정 " + (f.profile.conditionsLocked ? "켬" : "끔"));
            }
            case "preset" -> {
                Fighter f = cs.fighter(target(s, a, 3));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                int idx = Integer.parseInt(a[2]) - 1;
                if (a[1].equals("save")) {
                    Profile copy = Profile.fromJson(f.profile.toJson());
                    copy.presets = new String[3];
                    f.profile.presets[idx] = copy.toJson();
                    ok(s, "프리셋 " + (idx + 1) + "에 저장했습니다");
                } else {
                    String json = f.profile.presets[idx];
                    if (json == null) { err(s, "빈 프리셋입니다"); return; }
                    Profile loaded = Profile.fromJson(json);
                    loaded.presets = f.profile.presets;
                    loaded.starterGranted = true;
                    f.profile = loaded;
                    f.recompute();
                    cs.syncMaxHealth(f);
                    ok(s, "프리셋 " + (idx + 1) + "을(를) 불러왔습니다");
                }
                f.profile.save(f.player);
            }
            case "boss" -> boss(s, a);
            case "arena" -> {
                if (a.length > 1 && a[1].equals("here") && s.player() != null) {
                    GamePlayer p = s.player();
                    ServerConfig c = plugin.config();
                    c.arena.world = p.world().id();
                    c.arena.x = Math.floor(p.feet().x()) + 0.5;
                    c.arena.y = Math.floor(p.feet().y());
                    c.arena.z = Math.floor(p.feet().z()) + 0.5;
                    plugin.saveConfig();
                    plugin.arena().reload(c);
                    ok(s, "경기장 중심을 지금 위치로 정했습니다");
                } else {
                    int n = plugin.arena().build();
                    ok(s, "경기장을 지었습니다(블록 " + n + "개, 반지름 14, 기둥 4개)");
                }
            }
            case "tp" -> {
                GamePlayer p = target(s, a, 1);
                if (p != null) { Arena.Spot e = plugin.arena().entrance(); p.teleport(e.world(), e.pos(), e.yaw(), e.pitch()); ok(s, "경기장 입구로 이동했습니다"); }
            }
            case "status" -> {
                Fighter f = cs.fighter(target(s, a, 1));
                if (f == null) { err(s, "대상 플레이어가 없습니다"); return; }
                f.recompute();
                CombatRules.Derived d = f.d;
                s.reply(String.format(Locale.ROOT,
                        "%s · %s Lv%d · 힘 %.0f 민첩 %.0f 체력 %.0f 손재주 %.0f 방어도 %.0f 통찰 %.0f · 통제력 %.1f · 최대 체력 %.1f · 최대 방어도 %.0f · 최대 스태미나 %.0f · 경직 한계 %.0f · 휘기 최대 %.1f°",
                        f.player.name(), f.profile.job.korean, f.profile.level, f.eff(Stat.STR), f.eff(Stat.AGI), f.eff(Stat.VIT), f.eff(Stat.DEX), f.eff(Stat.DEF), f.eff(Stat.INSIGHT),
                        d.control, d.maxHp, d.maxDef, d.maxStamina, d.staggerLimit, CombatRules.curveMaxDeg(d.controlRaw)), MsgColor.GOLD);
            }
            default -> err(s, "알 수 없는 하위 명령: " + sub);
        }
    }

    private void boss(Sender s, String[] a) {
        GolemBoss b = plugin.boss();
        String op = a.length > 1 ? a[1] : "spawn";
        switch (op) {
            case "spawn" -> {
                int phase = a.length > 2 ? Integer.parseInt(a[2]) : 1;
                String e = b.spawn(null, phase);
                if (e != null) err(s, e); else ok(s, "녹슨 수문장을 소환했습니다(페이즈 " + phase + ")");
            }
            case "remove" -> { b.remove(); ok(s, "녹슨 수문장을 제거했습니다"); }
            case "phase" -> { b.setPhase(Integer.parseInt(a[2])); ok(s, "보스 페이즈를 " + a[2] + "(으)로 바꿨습니다"); }
            case "ai" -> { b.aiFrozen = a.length > 2 && a[2].equals("off"); ok(s, "보스 AI " + (b.aiFrozen ? "정지(서 있기만)" : "켬")); }
            case "pattern" -> {
                String id = a[2].toUpperCase(Locale.ROOT);
                if (!id.startsWith("HAMLET_GOLEM_")) id = "HAMLET_GOLEM_" + id;
                if (!GolemDefs.PATTERNS.containsKey(id)) { err(s, "알 수 없는 패턴: " + a[2]); return; }
                b.forcedPattern = id;
                if (b.state() == GolemBoss.State.IDLE || b.state() == GolemBoss.State.WALK) b.startPattern(id);
                ok(s, "다음 패턴: " + GolemDefs.PATTERNS.get(id).korean());
            }
            case "shell" -> { b.shellCommand(a[2], a.length > 3 && a[3].equals("break")); ok(s, "외피 " + a[2] + " " + (a.length > 3 && a[3].equals("break") ? "파괴" : "리셋")); }
            case "invuln" -> { b.invulnerable = a.length > 2 && a[2].equals("on"); ok(s, "보스 무적 " + (b.invulnerable ? "켬" : "끔")); }
            case "speed" -> { b.speedMult = Double.parseDouble(a[2]); ok(s, String.format(Locale.ROOT, "보스 속도 %.2f배", b.speedMult)); }
            case "hp" -> { b.hp = Math.max(1, Double.parseDouble(a[2])); ok(s, "보스 체력을 " + a[2] + "(으)로 바꿨습니다"); }
            default -> err(s, "사용법: /train boss <spawn [1|2|3]|remove|phase n|ai on|off|pattern 이름|shell 부위 reset|break|invuln on|off|speed 0.5>");
        }
    }

    private static Stat parseStat(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "str", "힘" -> Stat.STR;
            case "agi", "민첩" -> Stat.AGI;
            case "vit", "체력" -> Stat.VIT;
            case "dex", "손재주" -> Stat.DEX;
            case "def", "방어도" -> Stat.DEF;
            case "insight", "ins", "통찰" -> Stat.INSIGHT;
            default -> throw new IllegalArgumentException("알 수 없는 스탯: " + s);
        };
    }

    private static String korDebug(String k) {
        return switch (k) {
            case "blade" -> "판정 칼날";
            case "hurtbox" -> "피격 상자";
            case "contact" -> "접촉 지점";
            case "path" -> "칼끝 경로";
            default -> "4종 전부";
        };
    }

    /** 탭 자동 완성: a = 지금까지 입력한 단어들(마지막 단어는 입력 중) */
    public List<String> complete(String[] a) {
        if (a.length == 1) return List.of("dummy", "clear", "kit", "sword", "core", "debug", "dmgnum", "insight", "lag", "log", "level", "xp", "class",
                "stat", "statsreset", "points", "skill", "prof", "fill", "stamina", "god", "lockcond", "preset", "boss", "arena", "tp", "status");
        if (a.length == 2) {
            return switch (a[0]) {
                case "dummy" -> List.of("still", "block", "swing");
                case "debug" -> List.of("blade", "hurtbox", "contact", "path", "all");
                case "class" -> List.of("none", "swordsman");
                case "stat" -> List.of("str", "agi", "vit", "dex", "def", "insight", "all");
                case "skill", "prof" -> List.of("SWORD_MASTERY", "CHOGOSOK_SLASH", "FORWARD_THRUST", "TIP_RECOVERY", "SWORDSMANSHIP");
                case "boss" -> List.of("spawn", "remove", "phase", "ai", "pattern", "shell", "invuln", "speed");
                case "log" -> List.of("save", "clear");
                case "arena" -> List.of("build", "here");
                case "preset" -> List.of("save", "load");
                default -> List.of("on", "off");
            };
        }
        if (a.length == 3 && a[0].equals("boss") && a[1].equals("pattern")) {
            List<String> l = new ArrayList<>();
            for (String k : GolemDefs.PATTERNS.keySet()) l.add(k.replace("HAMLET_GOLEM_", "").toLowerCase(Locale.ROOT));
            return l;
        }
        return List.of();
    }
}
