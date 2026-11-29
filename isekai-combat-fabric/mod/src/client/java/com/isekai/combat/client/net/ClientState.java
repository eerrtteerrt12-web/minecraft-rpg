package com.isekai.combat.client.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.isekai.combat.client.fx.Fx;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.protocol.Proto;
import net.minecraft.client.MinecraftClient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 서버에서 받은 표시용 값 전부(04번 13장: 클라이언트는 받은 값만 표시) */
public final class ClientState {

    /** 개체 하나의 모션 진행(플레이어·허수아비·골렘 공통) */
    public static final class Anim {
        public String clip = "";
        public double t;
        public double speed = 1;
        public boolean loop;
        public double yaw;
        public double curveYaw, curvePitch, wobbleYaw, wobblePitch;
        public long attackId;
        public float visYaw;
        public int kind = -1;
        public int pause;
        public double prevT;

        public void tick() {
            prevT = t;
            if (pause > 0) { pause--; return; }
            t += speed;
        }

        public double at(float delta) {
            if (pause > 0) return t;
            return prevT + (t - prevT) * delta;
        }
    }

    public static final class Self {
        public long serverTick;
        public double hp = 20, maxHp = 20, def = 50, maxDef = 50, stamina = 100, maxStamina = 100, stagger, staggerMax = 100;
        public int speedGear = 1, powerGear = 1, speedCap = 1, powerCap = 1, reserveSpeed = -1, reservePower = -1;
        public int autoDrop, gearFail;
        public boolean exhausted;
        public int stance;
        public int critTicks, crossTicks;
        public double control = 10, curveMax = 10;
        public boolean chogoSelecting;
        public int chogoLeft, chogoTotal, chogoDefault;
        public boolean curveUnlocked;
        public final List<Object[]> cooldowns = new ArrayList<>(); // {skill, remaining, total}
        public int insightTier;
        public double revealDelay = 8;
        public boolean engaged;
        public boolean keyCard;
        public int quickCooldown;
        public final List<String> failFlash = new ArrayList<>();
        public int actionKind = -1;
        public long attackId;
        public boolean curveAllowed;
    }

    public static final class Boss {
        public int entityId = -1;
        public double hp, maxHp = 300, stagger, staggerMax = 250;
        public int phase = 1, state;
        public final double[] shell = new double[5], shellMax = new double[5];
        public double intro = 1;
        public boolean neckExpanded;
        public double yaw, prevYaw;
        public double speedMult = 1;
        public final Anim anim = new Anim();
        public double hpTrail;
        public int phaseFlash;
    }

    public static final class Telegraph {
        public int entityId;
        public String clip;
        public double startT;      // 클라이언트 기준 시작 시각(서버 틱)
        public double speed;
        public double activeStart, activeEnd;
        public int shape;
        public boolean parryable, blockable, deflectable;
        public int gear;
        public int combo;
        public long receivedClientTick;
    }

    public static final class Dummy {
        public int entityId;
        public int mode;
        public final Anim anim = new Anim();
    }

    public record Contact(Vec3 pos, String label, int[] life) {}
    public record ServerBlade(int entityId, long attackId, double t, Vec3 hilt, Vec3 tip, int[] life) {}
    public record Toast(String text, int kind, int[] life) {}
    public record DamageNumber(Vec3 pos, double value, int color, int[] life) {}
    public record LogLine(String time, boolean boss, String text) {}

    public final Self self = new Self();
    public final Boss boss = new Boss();
    public final Map<Integer, Anim> actions = new HashMap<>();
    public final Map<Integer, Integer> stances = new HashMap<>();
    public final Map<Integer, Dummy> dummies = new LinkedHashMap<>();
    public final List<Telegraph> telegraphs = new ArrayList<>();
    public final List<Contact> contacts = new ArrayList<>();
    public final List<ServerBlade> serverBlades = new ArrayList<>();
    public final List<Toast> toasts = new ArrayList<>();
    public final List<DamageNumber> damageNumbers = new ArrayList<>();
    public final List<LogLine> log = new ArrayList<>();
    public boolean dbgBlade, dbgHurtbox, dbgContact, dbgPath;
    public JsonObject status, train;
    public String trainFeedback = "";
    public double hitFlash, shake;
    /** 피드백 3: 내가 때렸을 때 카메라 킥(틱마다 줄어듦), 무거운 타격의 화면 가장자리 섬광, 맞은 대상 움찔(개체 → 남은 틱) */
    public double kick, heavyFlash;
    public final Map<Integer, int[]> flinch = new HashMap<>();
    public long clientTick;
    public long lastSelfServerTick, lastSelfClientTick;
    public int hpTrailTicks;
    public double hpTrail = 20, prevHp = 20, prevDef = 50;
    public int defCrackTicks;

    // 이동 지시(대시·구르기·돌진·밀림)
    public double moveVx, moveVz;
    public int moveTicks, moveDelay;
    public int moveKind;
    public int lockOnEntity = -1, lockOnTicks;
    public String confirmKind, confirmText;
    public int parryTextTicks;
    public String parryText = "";

    /** 지금 서버 틱(소수, 프레임 보간 포함) 추정 */
    public double serverTickNow(float delta) {
        return lastSelfServerTick + (clientTick - lastSelfClientTick) + delta;
    }

    public void tick() {
        clientTick++;
        for (Anim a : actions.values()) a.tick();
        boss.anim.tick();
        boss.prevYaw = boss.yaw;
        for (Dummy d : dummies.values()) d.anim.tick();
        contacts.removeIf(c -> --c.life()[0] <= 0);
        serverBlades.removeIf(c -> --c.life()[0] <= 0);
        toasts.removeIf(c -> --c.life()[0] <= 0);
        damageNumbers.removeIf(c -> --c.life()[0] <= 0);
        telegraphs.removeIf(t -> serverTickNow(0) - t.startT > (t.activeEnd / Math.max(0.01, t.speed)) + 4);
        hitFlash = Math.max(0, hitFlash - 0.125);
        shake = Math.max(0, shake - 1);
        kick = Math.max(0, kick * 0.6 - 0.05);
        heavyFlash = Math.max(0, heavyFlash - 0.12);
        flinch.values().removeIf(v -> --v[0] <= 0);
        if (hpTrailTicks > 0) hpTrailTicks--; else hpTrail = self.hp;
        if (defCrackTicks > 0) defCrackTicks--;
        if (parryTextTicks > 0) parryTextTicks--;
        if (boss.hpTrail > boss.hp) boss.hpTrail = Math.max(boss.hp, boss.hpTrail - (boss.maxHp * 0.004));
        if (boss.phaseFlash > 0) boss.phaseFlash--;
    }

    public void handle(byte[] raw, MinecraftClient client) {
        Proto.Reader r = new Proto.Reader(raw);
        try {
            switch (r.type) {
                case Proto.S2C_SELF -> readSelf(r);
                case Proto.S2C_ACTION -> readAction(r, client);
                case Proto.S2C_HITSTOP -> {
                    int id = r.i();
                    int ticks = r.b();
                    Anim a = actions.get(id);
                    if (a != null) a.pause = Math.max(a.pause, ticks);
                    if (id == boss.entityId) boss.anim.pause = Math.max(boss.anim.pause, ticks);
                    Dummy d = dummies.get(id);
                    if (d != null) d.anim.pause = Math.max(d.anim.pause, ticks);
                    // 피드백 3 타격감: 내 공격이 맞음 → 카메라 킥(+무거우면 화면 가장자리 섬광), 맞은 쪽 → 움찔
                    if (client.player != null && id == client.player.getId()) {
                        kick = Math.max(kick, 0.6 + ticks * 0.35);
                        if (ticks >= 5) heavyFlash = 1.0;
                    } else {
                        flinch.put(id, new int[]{ticks + 3, ticks + 3});
                    }
                }
                case Proto.S2C_COMBAT_STANCE -> stances.put(r.i(), r.b());
                case Proto.S2C_FX -> Fx.spawn(r.b(), r.v(), r.v(), r.f());
                case Proto.S2C_TOAST -> {
                    String text = r.s();
                    int kind = r.b();
                    if (kind == 2) { parryText = text; parryTextTicks = 12; }
                    else if (kind == 3) trainFeedback = text;
                    else toasts.add(new Toast(text, kind, new int[]{kind == 1 ? 30 : 50}));
                    if (kind == 1 && client.player != null) client.player.sendMessage(net.minecraft.text.Text.literal(text), true);
                }
                case Proto.S2C_HIT_FEEDBACK -> {
                    double s = r.f();
                    hitFlash = 1.0;
                    shake = Math.max(shake, Math.round(2 + s * 4));
                }
                case Proto.S2C_MOVE -> {
                    moveKind = r.b();
                    double dx = r.f(), dz = r.f();
                    int ticks = Math.max(1, r.b());
                    moveDelay = r.b();
                    moveTicks = ticks;
                    moveVx = dx / ticks;
                    moveVz = dz / ticks;
                    if (moveKind == Proto.MOVE_DASH_JUMP) moveTicks = 0;
                }
                case Proto.S2C_BOSS -> readBoss(r);
                case Proto.S2C_BOSS_ANIM -> {
                    int id = r.i();
                    boss.entityId = id;
                    Anim a = boss.anim;
                    a.clip = r.s();
                    long st = r.l();
                    double t0 = r.f();
                    a.speed = r.f();
                    a.loop = r.bool();
                    a.yaw = r.f();
                    a.t = t0 + Math.max(0, serverTickNow(0) - st) * a.speed;
                    a.prevT = a.t;
                    a.pause = 0;
                }
                case Proto.S2C_TELEGRAPH -> {
                    Telegraph t = new Telegraph();
                    t.entityId = r.i();
                    t.clip = r.s();
                    t.startT = r.l();
                    t.speed = r.f();
                    t.activeStart = r.f();
                    t.activeEnd = r.f();
                    t.shape = r.b();
                    t.parryable = r.bool();
                    t.blockable = r.bool();
                    t.deflectable = r.bool();
                    t.gear = r.b();
                    t.combo = r.b();
                    t.receivedClientTick = clientTick;
                    telegraphs.add(t);
                }
                case Proto.S2C_DUMMY -> {
                    boolean add = r.b() == 1;
                    int id = r.i();
                    if (!add) { dummies.remove(id); return; }
                    Dummy d = dummies.computeIfAbsent(id, k -> new Dummy());
                    d.entityId = id;
                    d.mode = r.b();
                    d.anim.clip = r.s();
                    double t0 = r.f();
                    long st = r.l();
                    d.anim.yaw = r.f();
                    d.anim.t = t0 + Math.max(0, serverTickNow(0) - st);
                    d.anim.prevT = d.anim.t;
                    d.anim.speed = 1;
                }
                case Proto.S2C_JSON -> {
                    String kind = r.s();
                    JsonObject o = JsonParser.parseString(r.s()).getAsJsonObject();
                    if (kind.equals("status")) status = o;
                    else if (kind.equals("train")) { train = o; status = o; }
                }
                case Proto.S2C_LOG -> {
                    log.add(new LogLine(r.s(), r.bool(), r.s()));
                    if (log.size() > 300) log.remove(0);
                }
                case Proto.S2C_DEBUG_TOGGLES -> { dbgBlade = r.bool(); dbgHurtbox = r.bool(); dbgContact = r.bool(); dbgPath = r.bool(); }
                case Proto.S2C_DEBUG_BLADE -> {
                    int id = r.i();
                    long aid = r.l();
                    double t = r.f();
                    Vec3 h = r.v(), tp = r.v();
                    serverBlades.add(new ServerBlade(id, aid, t, h, tp, new int[]{30}));
                    while (serverBlades.size() > 120) serverBlades.remove(0);
                }
                case Proto.S2C_DEBUG_CONTACT -> contacts.add(new Contact(r.v(), r.s(), new int[]{40}));
                case Proto.S2C_CONFIRM -> {
                    confirmKind = r.s();
                    confirmText = r.s();
                    client.setScreen(new com.isekai.combat.client.ui.ConfirmScreen(confirmKind, confirmText));
                }
                case Proto.S2C_DAMAGE_NUMBER -> damageNumbers.add(new DamageNumber(r.v(), r.f(), r.b(), new int[]{30}));
                default -> {}
            }
        } catch (Exception e) {
            // 잘못된 패킷은 무시
        }
    }

    private void readSelf(Proto.Reader r) {
        Self s = self;
        s.serverTick = r.l();
        lastSelfServerTick = s.serverTick;
        lastSelfClientTick = clientTick;
        double hp = r.f();
        if (hp < s.hp - 1e-3) { hpTrailTicks = 10; hpTrail = Math.max(hpTrail, s.hp); }
        s.hp = hp;
        s.maxHp = r.f();
        double def = r.f();
        if (def < s.def - 1e-3) defCrackTicks = 8;
        s.def = def;
        s.maxDef = r.f(); s.stamina = r.f(); s.maxStamina = r.f(); s.stagger = r.f(); s.staggerMax = r.f();
        s.speedGear = r.b(); s.powerGear = r.b(); s.speedCap = r.b(); s.powerCap = r.b(); s.reserveSpeed = r.b(); s.reservePower = r.b();
        s.autoDrop = r.i(); s.gearFail = r.b(); s.exhausted = r.bool(); s.stance = r.b();
        s.critTicks = r.b(); s.crossTicks = r.b(); s.control = r.f(); s.curveMax = r.f();
        s.chogoSelecting = r.bool(); s.chogoLeft = r.b(); s.chogoTotal = r.b(); s.curveUnlocked = r.bool(); s.chogoDefault = r.b();
        int n = r.b();
        s.cooldowns.clear();
        for (int i = 0; i < n; i++) s.cooldowns.add(new Object[]{r.s(), r.i(), r.i()});
        s.insightTier = r.b(); s.revealDelay = r.f();
        s.engaged = r.bool(); s.keyCard = r.b() == 1; s.quickCooldown = r.b();
        int f = r.b();
        s.failFlash.clear();
        for (int i = 0; i < f; i++) s.failFlash.add(r.s());
        s.actionKind = r.i(); s.attackId = r.l(); s.curveAllowed = r.bool();
    }

    private void readAction(Proto.Reader r, MinecraftClient client) {
        int id = r.i();
        Anim a = actions.computeIfAbsent(id, k -> new Anim());
        a.clip = r.s();
        long st = r.l();
        a.speed = r.f();
        a.yaw = r.f();
        a.curveYaw = r.f(); a.curvePitch = r.f(); a.wobbleYaw = r.f(); a.wobblePitch = r.f();
        double t0 = r.f();
        a.loop = r.bool();
        long aid = r.l();
        int lock = r.i();
        a.visYaw = r.f();
        a.kind = r.b();
        boolean newAttack = aid != a.attackId;
        a.attackId = aid;
        double now = serverTickNow(0);
        double elapsed = Math.max(0, now - st);
        // 같은 공격의 갱신(휘기 값 등)은 시간을 다시 맞추지 않음
        if (newAttack || a.clip.isEmpty() || Math.abs(a.t - (t0 + elapsed * a.speed)) > 3) {
            a.t = t0 + elapsed * a.speed;
            a.prevT = a.t;
            a.pause = 0;
        }
        if (a.clip.isEmpty()) { a.t = 0; a.prevT = 0; }
        if (client.player != null && id == client.player.getId() && lock >= 0) {
            lockOnEntity = lock;
            lockOnTicks = 4;
        }
    }

    private void readBoss(Proto.Reader r) {
        int id = r.i();
        if (id < 0) { boss.entityId = -1; return; }
        boss.entityId = id;
        double hp = r.f();
        if (hp < boss.hp && boss.hpTrail < boss.hp) boss.hpTrail = boss.hp;
        boss.hp = hp;
        if (boss.hpTrail < hp) boss.hpTrail = hp;
        boss.maxHp = r.f();
        int ph = r.b();
        if (ph != boss.phase) boss.phaseFlash = 20;
        boss.phase = ph;
        boss.state = r.b();
        boss.stagger = r.f();
        boss.staggerMax = r.f();
        for (int i = 0; i < 5; i++) { boss.shell[i] = r.f(); boss.shellMax[i] = r.f(); }
        boss.intro = r.f();
        boss.neckExpanded = r.bool();
        boss.yaw = r.f();
        boss.speedMult = r.f();
    }

    public int stanceOf(int entityId) { return stances.getOrDefault(entityId, 0); }
}
