package com.isekai.combat.plugin.golem;

import com.isekai.combat.plugin.IsekaiCombatPhase1Plugin;
import com.isekai.combat.plugin.Items;
import com.isekai.combat.plugin.Net;
import com.isekai.combat.plugin.combat.Action;
import com.isekai.combat.plugin.combat.CombatSystem;
import com.isekai.combat.plugin.combat.Fighter;
import com.isekai.combat.plugin.combat.HitResolver;
import com.isekai.combat.plugin.combat.Target;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.golem.GolemDefs.Pattern;
import com.isekai.combat.shared.golem.GolemDefs.Shell;
import com.isekai.combat.shared.golem.GolemDefs.Window;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 06번 녹슨 수문장 · 고대 철골렘. 서버에는 표시용 바닐라 철골렘(AI·피해 끔)을 두고,
 * 모든 판정·이동·모션은 이 클래스가 같은 골렘 모션 파일로 계산한다. 클라이언트는 그 개체를 골렘 모델로 바꿔 그린다.
 */
public final class GolemBoss implements CombatSystem.TargetProvider {

    public enum State { NONE, INTRO, IDLE, WALK, ATTACK, SIDESTEP, TRANSITION, STUN, KNEEL, SHELL_STAGGER, PARRIED, DEFLECTED, DEAD, DORMANT }

    private final IsekaiCombatPhase1Plugin plugin;
    private final CombatSystem cs;
    private final Random rng = new Random();
    public final Arena arena;

    private IronGolem carrier;
    public State state = State.NONE;
    public Vec3 pos;
    public double yaw;
    public String clip = "golem_idle";
    public double animT;
    public double animSpeed = 1;
    public boolean loop = true;
    private long animStartTick;
    public double hp;
    public final Map<Shell, Double> shells = new EnumMap<>(Shell.class);
    public double stagger;
    public int phase = 1;
    private int stateTicks;
    private int restTicks;
    private Pattern pattern;
    private final List<Set<UUID>> windowHits = new ArrayList<>();
    private final boolean[] windowDone = new boolean[2];
    private final Deque<String> recent = new ArrayDeque<>();
    private long behindSince = -1;
    private long sidestepReady;
    private int sidestepAlt = 1;
    private Vec3 sidestepVel = Vec3.ZERO;
    private boolean neckExpanded;
    private int pause;
    private long leashSince = -1;
    private int deathTicks;
    private boolean autoDodgeDone;
    private final Set<UUID> introSeen = new HashSet<>();
    public double speedMult = 1.0;
    public boolean aiFrozen, invulnerable;
    public String forcedPattern;
    private UUID targetId;
    private int recoveryHold;

    private record Snap(long tick, String clip, double t, Vec3 pos, double yaw) {}
    private final Deque<Snap> history = new ArrayDeque<>();

    public GolemBoss(IsekaiCombatPhase1Plugin plugin, CombatSystem cs, Arena arena) {
        this.plugin = plugin;
        this.cs = cs;
        this.arena = arena;
    }

    public boolean present() { return state != State.NONE; }

    // ------------------------------------------------------------ 소환 (06번 7장)
    public String spawn(Location requester, int startPhase) {
        if (present()) return "이미 녹슨 수문장이 있습니다";
        World w = arena.world();
        if (w == null) return "경기장 월드를 찾을 수 없습니다";
        if (requester != null && (!requester.getWorld().equals(w) || !arena.inside(Net.vec(requester), 0))) return "경기장 안에서만 소환할 수 있습니다";
        Vec3 c = arena.center();
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy < 4; dy++) {
            if (w.getBlockAt((int) Math.floor(c.x()) + dx, (int) Math.floor(c.y()) + dy, (int) Math.floor(c.z()) + dz).getType().isSolid())
                return "소환할 공간이 부족합니다";
        }
        pos = c;
        yaw = 180;
        Tuning t = Tuning.get();
        double frac = startPhase >= 3 ? 0.29 : startPhase == 2 ? 0.59 : 1.0;
        hp = t.golemHp * frac;
        resetShells();
        phase = startPhase >= 3 ? 3 : startPhase == 2 ? 2 : 1;
        if (phase >= 2) shells.put(Shell.CHEST, Math.min(shells.get(Shell.CHEST), t.golemChestShell * t.golemChestForceCrack));
        if (phase >= 3) shells.put(Shell.CHEST, 0.0);
        stagger = 0;
        carrier = w.spawn(new Location(w, pos.x(), pos.y(), pos.z(), (float) yaw, 0), IronGolem.class, g -> {
            g.setAI(false);
            g.setSilent(true);
            g.setPersistent(false);
            g.setRemoveWhenFarAway(false);
            g.setPlayerCreated(true);
            g.addScoreboardTag("isekai_golem");
            g.setGravity(false);
        });
        setState(State.INTRO, "golem_intro", false, 1.0);
        stateTicks = t.golemIntroTicks;
        Net.sound(w, pos, "golem_joint_creak", 1.5f, 0.7f);
        Net.sound(w, pos, "golem_molten_boil", 1.0f, 1.0f);
        cs.log.add(true, "녹슨 수문장이 깨어납니다 (페이즈 " + phase + ")");
        return null;
    }

    public void remove() {
        if (carrier != null) carrier.remove();
        carrier = null;
        state = State.NONE;
        Net.all(new Proto.Writer(Proto.S2C_BOSS).i(-1));
    }

    private void resetShells() {
        Tuning t = Tuning.get();
        shells.put(Shell.HEAD, t.golemHeadShell);
        shells.put(Shell.CHEST, t.golemChestShell);
        shells.put(Shell.LEFT_ARM, t.golemLeftArmShell);
        shells.put(Shell.RIGHT_ARM, t.golemRightArmShell);
        shells.put(Shell.LEGS, t.golemLegShell);
    }

    public double shellMax(Shell s) {
        Tuning t = Tuning.get();
        return switch (s) {
            case HEAD -> t.golemHeadShell;
            case CHEST -> t.golemChestShell;
            case LEFT_ARM -> t.golemLeftArmShell;
            case RIGHT_ARM -> t.golemRightArmShell;
            case LEGS -> t.golemLegShell;
        };
    }

    /** 플레이어가 경기장 밖 4블록 이상에서 10초 / 플레이어 사망 → 체력·외피 회복, 대기 */
    public void resetToDormant(String why) {
        if (!present() || state == State.DEAD) return;
        Tuning t = Tuning.get();
        double frac = phase >= 3 ? 1 : 1;
        hp = t.golemHp * frac;
        phase = 1;
        resetShells();
        stagger = 0;
        neckExpanded = false;
        pos = arena.center();
        setState(State.DORMANT, "golem_kneel", false, 1.0);
        animT = 8;
        cs.log.add(true, "녹슨 수문장이 대기 상태로 돌아갑니다 (" + why + ")");
    }

    // ------------------------------------------------------------ 상태·모션
    private void setState(State s, String newClip, boolean lp, double speed) {
        state = s;
        clip = newClip;
        loop = lp;
        animT = 0;
        animSpeed = speed;
        animStartTick = cs.tick;
        broadcastAnim();
    }

    private void broadcastAnim() {
        if (carrier == null) return;
        Net.near(arena.world(), pos, new Proto.Writer(Proto.S2C_BOSS_ANIM).i(carrier.getEntityId()).s(clip).l(cs.tick).f(animT)
                .f(effSpeed()).bool(loop).f(yaw));
    }

    private double phaseSpeed() { return Tuning.get().golemPhaseSpeed[Math.max(0, Math.min(2, phase - 1))]; }

    private double effSpeed() {
        if (state == State.ATTACK) return animSpeed * phaseSpeed() * speedMult;
        return animSpeed * speedMult;
    }

    public RigPose poseNow() { return GolemDefs.pose(clip, animT); }

    // ------------------------------------------------------------ 매 틱
    public void tick() {
        if (!present()) return;
        if (carrier == null || !carrier.isValid()) { remove(); return; }
        Tuning t = Tuning.get();
        World w = arena.world();
        history.addLast(new Snap(cs.tick, clip, animT, pos, yaw));
        while (history.size() > 8) history.removeFirst();

        if (pause > 0) { pause--; syncCarrier(); sendState(); return; }

        double prevT = animT;
        AnimLibrary.Clip c = GolemDefs.clip(clip);
        animT += effSpeed();
        if (c != null && loop && animT >= c.lengthTicks) animT -= c.lengthTicks;

        Player target = pickTarget();
        leash(target);

        switch (state) {
            case INTRO -> { if (--stateTicks <= 0) toIdle(10); }
            case DORMANT -> {
                if (target != null && arena.inside(Net.vec(target.getLocation()), 0)) { setState(State.INTRO, "golem_intro", false, 1.0); stateTicks = t.golemIntroTicks; }
            }
            case IDLE -> tickIdle(target);
            case WALK -> tickWalk(target);
            case ATTACK -> tickAttack(target, prevT);
            case SIDESTEP -> {
                pos = moveClamped(pos, sidestepVel);
                if (--stateTicks <= 0) toIdle(4);
            }
            case TRANSITION -> { if (--stateTicks <= 0) toIdle(8); }
            case STUN, SHELL_STAGGER, PARRIED, DEFLECTED -> { if (--stateTicks <= 0) { neckExpanded = false; toIdle(6); } }
            case KNEEL -> { if (--stateTicks <= 0) { stagger = 0; toIdle(6); } }
            case DEAD -> {
                deathTicks++;
                if (deathTicks == t.golemDeathTicks) Net.sound(w, pos, "golem_collapse", 1.5f, 1f);
                if (deathTicks > t.golemDeathTicks + 600) remove();
            }
            default -> {}
        }
        // 페이즈 3: 등 뒤 2초 추적
        if (phase >= 3 && target != null) {
            if (isBehind(target)) { if (behindSince < 0) behindSince = cs.tick; } else behindSince = -1;
        }
        syncCarrier();
        sendState();
    }

    private void syncCarrier() {
        if (carrier == null) return;
        carrier.teleport(new Location(arena.world(), pos.x(), pos.y(), pos.z(), (float) yaw, 0));
    }

    private Player pickTarget() {
        Player best = null;
        double bd = Double.MAX_VALUE;
        for (Fighter f : cs.all()) {
            Player p = f.player;
            if (p.isDead() || !p.getWorld().equals(arena.world())) continue;
            double d = Net.vec(p.getLocation()).distanceTo(pos);
            if (!arena.inside(Net.vec(p.getLocation()), Tuning.get().arenaLeaveDistance)) continue;
            if (d < bd) { bd = d; best = p; }
        }
        if (best != null) targetId = best.getUniqueId();
        return best;
    }

    private void leash(Player target) {
        if (state == State.DEAD || state == State.DORMANT || state == State.INTRO) return;
        if (target == null) {
            if (leashSince < 0) leashSince = cs.tick;
            if (cs.tick - leashSince > Tuning.get().arenaLeaveSeconds * 20L) {
                resetToDormant("경기장을 벗어남");
                leashSince = -1;
            }
        } else leashSince = -1;
    }

    private void toIdle(int rest) {
        setState(State.IDLE, "golem_idle", true, 1.0);
        restTicks = rest;
        pattern = null;
    }

    private void tickIdle(Player target) {
        if (target == null || aiFrozen) return;
        turnToward(target, 6);
        if (--restTicks > 0) return;
        decide(target);
    }

    private void tickWalk(Player target) {
        if (target == null || aiFrozen) { toIdle(5); return; }
        turnToward(target, 6);
        Vec3 tp = Net.vec(target.getLocation());
        double d = tp.distanceTo(pos);
        if (d > 3.0) {
            Vec3 step = Frame.forward(yaw).scale(Tuning.get().golemWalkSpeed * speedMult);
            pos = moveClamped(pos, step);
            if (cs.tick % 10 == 0) Net.sound(arena.world(), pos, "golem_footstep", 0.9f, 1f);
        }
        if (++stateTicks % 10 == 0 || d <= 3.2) decide(target);
    }

    /** 06번 5장 행동 결정 */
    private void decide(Player target) {
        if (forcedPattern != null) { startPattern(forcedPattern); forcedPattern = null; return; }
        double d = Net.vec(target.getLocation()).distanceTo(pos);
        if (phase >= 3 && behindSince >= 0 && cs.tick - behindSince >= Tuning.get().rearStompBehindTicks) {
            if (allowed("HAMLET_GOLEM_REAR_STOMP")) { startPattern("HAMLET_GOLEM_REAR_STOMP"); behindSince = -1; return; }
        }
        String choice;
        if (d < 3.5) {
            double r = rng.nextDouble();
            if (phase >= 3) {
                if (r < 0.30) choice = "HAMLET_GOLEM_DUAL_OVERLAP";
                else { r = (r - 0.30) / 0.70; choice = melee(r); }
            } else choice = melee(r);
        } else if (d <= 9) {
            if (phase == 1) { walk(); return; }
            double r = rng.nextDouble();
            if (r < 0.40) choice = "HAMLET_GOLEM_CHARGE";
            else if (r < 0.70) choice = "HAMLET_GOLEM_WIDE_SHOCKWAVE";
            else { walk(); return; }
        } else { walk(); return; }
        if (!allowed(choice)) {
            // 같은 패턴 3번 연속 금지 → 다른 근접 패턴
            for (String alt : new String[]{"HAMLET_GOLEM_BLADE_SLASH", "HAMLET_GOLEM_FRONT_SMASH", "HAMLET_GOLEM_HEAVY_CLEAVE"}) {
                if (allowed(alt)) { choice = alt; break; }
            }
        }
        startPattern(choice);
    }

    private static String melee(double r) {
        if (r < 0.35) return "HAMLET_GOLEM_FRONT_SMASH";
        if (r < 0.75) return "HAMLET_GOLEM_BLADE_SLASH";
        return "HAMLET_GOLEM_HEAVY_CLEAVE";
    }

    private boolean allowed(String id) {
        if (recent.size() < 2) return true;
        int same = 0;
        for (String s : recent) if (s.equals(id)) same++;
        return same < 2;
    }

    private void walk() {
        if (state != State.WALK) { setState(State.WALK, "golem_walk", true, 1.0); stateTicks = 0; }
    }

    public void startPattern(String id) {
        Pattern p = GolemDefs.PATTERNS.get(id);
        if (p == null) return;
        pattern = p;
        recent.addLast(id);
        while (recent.size() > 2) recent.removeFirst();
        windowHits.clear();
        for (int i = 0; i < p.windows().size(); i++) windowHits.add(new HashSet<>());
        windowDone[0] = windowDone[1] = false;
        autoDodgeDone = false;
        recoveryHold = phase >= 3 && p.big() ? Tuning.get().golemPhase3BigRecoveryAdd : 0;
        setState(State.ATTACK, p.clip(), false, 1.0);
        // 06번 6장 공격 예고(서버가 보낸 시작 시각 기준)
        AnimLibrary.Clip c = GolemDefs.clip(p.clip());
        for (int i = 0; i < p.windows().size(); i++) {
            Window win = p.window(i);
            int gear = win.parryable() ? CombatRules.requiredGear(win.q()) : -1;
            Net.near(arena.world(), pos, new Proto.Writer(Proto.S2C_TELEGRAPH).i(carrier.getEntityId()).s(p.clip()).l(cs.tick).f(effSpeed())
                    .f(c.marker(win.startMarker(), 0)).f(c.marker(win.endMarker(), 0)).b(win.shape().ordinal())
                    .bool(win.parryable()).bool(win.blockable()).bool(win.deflectable()).b(gear).b(p.windows().size() > 1 ? i + 1 : 0));
        }
        Net.sound(arena.world(), pos, "golem_joint_creak", 1f, 1f);
    }

    private void tickAttack(Player target, double prevT) {
        Pattern p = pattern;
        if (p == null) { toIdle(10); return; }
        AnimLibrary.Clip c = GolemDefs.clip(p.clip());
        double firstStart = c.marker(p.window(0).startMarker(), 0);
        // 준비 중 회전(틱당 2°, 옆으로 돌아 들어가면 피할 수 있음). 유효·회복 중 회전 없음
        if (animT < firstStart && target != null) turnToward(target, 2);
        // 04번 8장 자동 회피: 타격 4틱 전
        if (!autoDodgeDone && animT >= firstStart - 4 * effSpeed()) {
            autoDodgeDone = true;
            autoDodge(p.window(0));
        }
        World w = arena.world();
        for (int i = 0; i < p.windows().size(); i++) {
            if (windowDone[i]) continue;
            Window win = p.window(i);
            double s = c.marker(win.startMarker(), 0), e = c.marker(win.endMarker(), 0);
            if (animT <= s || prevT >= e) continue;
            if (prevT <= s) onWindowStart(win);
            // 어깨 돌진: 직선 9블록, 벽·기둥에 부딪히면 40틱 기절
            if (win.shape() == GolemDefs.ShapeKind.BODY) {
                double perTick = 9.0 / ((e - s)) * effSpeed();
                Vec3 step = Frame.forward(yaw).scale(perTick);
                if (blocked(pos, step)) {
                    windowDone[i] = true;
                    setState(State.STUN, "golem_stun", false, 1.0);
                    stateTicks = Tuning.get().golemChargeStunTicks;
                    neckExpanded = true;
                    Net.sound(w, pos, "golem_armor_break", 1.2f, 0.6f);
                    Net.fx(w, Proto.FX_DUST, pos.add(Frame.forward(yaw).scale(1.5)).add(0, 1.5, 0), Vec3.UP, 2);
                    cs.log.add(true, "녹슨 수문장이 벽에 박혀 기절했습니다 (목 뒤 틈 확대)");
                    return;
                }
                pos = moveClamped(pos, step);
            }
            int sub = 3;
            for (int k = 1; k <= sub && !windowDone[i]; k++) {
                double tt = Math.max(s, Math.min(e, prevT + (animT - prevT) * k / sub));
                strikeAt(win, i, tt);
            }
        }
        if (state != State.ATTACK) return;
        if (animT >= c.lengthTicks) {
            if (recoveryHold-- > 0) { animT = c.lengthTicks; return; }
            int[] rest = phase >= 3 ? Tuning.get().golemRestP3 : phase == 2 ? new int[]{8, 20} : Tuning.get().golemRestP1;
            toIdle(rest[0] + rng.nextInt(rest[1] - rest[0] + 1));
        }
    }

    private void onWindowStart(Window win) {
        World w = arena.world();
        switch (win.shape()) {
            case RING -> { Net.sound(w, pos, "ground_shockwave", 1.5f, 1f); Net.fx(w, Proto.FX_SHOCKWAVE, pos, Vec3.UP, 1); }
            case REAR, ARMS, FIST -> Net.sound(w, pos, "golem_footstep", 1.3f, 0.7f);
            default -> Net.sound(w, pos, "swing_heavy", 1.3f, 0.6f);
        }
    }

    private void strikeAt(Window win, int wi, double t) {
        RigPose pose = GolemDefs.pose(clip, t);
        List<GolemDefs.Capsule> shapes = GolemDefs.shapes(win.shape(), pose, pos, yaw);
        Striker striker = new Striker(win);
        AnimLibrary.Clip c = GolemDefs.clip(clip);
        double s = c.marker(win.startMarker(), 0), e = c.marker(win.endMarker(), 0);
        for (Fighter f : new ArrayList<>(cs.all())) {
            if (windowHits.get(wi).contains(f.id) || !f.player.getWorld().equals(arena.world())) continue;
            if (f.feet().distanceTo(pos) > 12) continue;
            boolean area = false;
            if (win.shape() == GolemDefs.ShapeKind.RING) {
                double r = GolemDefs.ringRadius((t - s) / (e - s));
                area = GolemDefs.inRing(pos, r, f.feet());
                if (!area) continue;
            } else if (win.shape() == GolemDefs.ShapeKind.REAR) {
                area = GolemDefs.inRear(pos, yaw, f.feet());
                if (!area) continue;
            }
            HitResolver.StrikeResult r = cs.hits.strike(striker, win, f, shapes, area);
            if (r != HitResolver.StrikeResult.NONE) windowHits.get(wi).add(f.id);
            if (r == HitResolver.StrikeResult.CLASH_ENDED) { windowDone[wi] = true; return; }
        }
    }

    private void autoDodge(Window win) {
        Tuning t = Tuning.get();
        for (Fighter f : cs.all()) {
            if (f.stance == Fighter.Stance.SHEATHED || f.feet().distanceTo(pos) > 6) continue;
            if (f.eff(Stat.AGI) < t.golemAttackGrade + 20) continue;
            Action a = f.action;
            // 대기·이동 중이거나 끊기 가능한 회복 구간일 때만(직접 피하는 중이면 발동 안 함)
            boolean idleOrRecovery = a == null || (a.isAttack() && a.t >= com.isekai.combat.shared.motion.MotionTrack.get(a.clip).marker("cancel_from", 999));
            if (!idleOrRecovery || f.buffered != null) continue;
            if (f.stamina < t.costAutoDodge) continue;
            // 공격 범위 밖으로 가는 가장 짧은 방향: 골렘 반대쪽(뒤)으로
            Vec3 away = f.feet().sub(pos).withY(0).normalize();
            Vec3 local = Frame.toLocal(Vec3.ZERO, f.player.getLocation().getYaw(), away);
            int dx = (int) Math.round(local.x()), dz = (int) Math.round(local.z());
            if (dx == 0 && dz == 0) dz = -1;
            if (cs.tryRoll(f, dx, dz, true)) cs.log.add(true, f.player.getName() + " 자동 회피(민첩 " + (int) f.eff(Stat.AGI) + ")");
        }
    }

    private boolean blocked(Vec3 from, Vec3 step) {
        World w = arena.world();
        Vec3 n = from.add(step).add(Frame.forward(yaw).scale(1.0));
        for (double h : new double[]{0.5, 1.5, 2.5}) {
            Block b = w.getBlockAt((int) Math.floor(n.x()), (int) Math.floor(n.y() + h), (int) Math.floor(n.z()));
            if (b.getType().isSolid()) return true;
        }
        return !arena.inside(n, -0.5);
    }

    private Vec3 moveClamped(Vec3 from, Vec3 step) {
        Vec3 n = from.add(step);
        if (!arena.inside(n, -1.0)) return from;
        World w = arena.world();
        Block b = w.getBlockAt((int) Math.floor(n.x()), (int) Math.floor(n.y() + 1), (int) Math.floor(n.z()));
        if (b.getType().isSolid()) return from;
        return n;
    }

    private void turnToward(Player p, double maxDeg) {
        double want = Frame.yawTowards(pos, Net.vec(p.getLocation()));
        double d = Frame.wrapDeg(want - yaw);
        yaw = Frame.wrapDeg(yaw + Math.max(-maxDeg, Math.min(maxDeg, d)));
    }

    private boolean isBehind(Player p) {
        Vec3 d = Net.vec(p.getLocation()).sub(pos).withY(0).normalize();
        return d.dot(Frame.forward(yaw)) < -0.5; // 뒤쪽 120°
    }

    // ------------------------------------------------------------ 옆걸음 회피 (06번 4.2)
    public void notifySkillActive(Fighter f, Action a) {
        if (!present() || phase < 2 || aiFrozen) return;
        if (state != State.IDLE && state != State.WALK) return;
        if (cs.tick < sidestepReady || f.feet().distanceTo(pos) > Tuning.get().sidestepTriggerRange) return;
        if (rng.nextDouble() >= Tuning.get().sidestepChance) return;
        sidestepReady = cs.tick + Tuning.get().sidestepCooldownTicks;
        // 직선형 경로 기준: 경로(플레이어 → 정면) 밖으로 1.5블록
        Vec3 fwd = Frame.forward(a.yaw);
        Vec3 right = Frame.right(a.yaw);
        Vec3 rel = pos.sub(f.feet());
        double side = rel.dot(right);
        int dir = side >= 0 ? 1 : -1;
        Vec3 stepR = right.scale(dir * Tuning.get().sidestepDistance / Tuning.get().sidestepTicks);
        if (blocked(pos, stepR.scale(Tuning.get().sidestepTicks))) {
            dir = -dir;
            stepR = right.scale(dir * Tuning.get().sidestepDistance / Tuning.get().sidestepTicks);
        }
        sidestepVel = stepR;
        // 골렘 기준 왼쪽/오른쪽 모션
        double localSide = Frame.toLocal(Vec3.ZERO, yaw, stepR).x();
        setState(State.SIDESTEP, localSide >= 0 ? "golem_sidestep_r" : "golem_sidestep_l", false, 1.0);
        stateTicks = Tuning.get().sidestepTicks;
        cs.log.add(true, "녹슨 수문장 옆걸음 회피 (직선형 경로 밖으로)");
    }

    // ------------------------------------------------------------ 피해 (06번 2장)
    private final class Striker implements HitResolver.Striker {
        final Window win;
        Striker(Window w) { win = w; }
        @Override public String korean() { return "녹슨 수문장"; }
        @Override public World world() { return arena.world(); }
        @Override public Vec3 feet() { return pos; }
        @Override public double yaw() { return yaw; }
        @Override public int attackGrade() { return Tuning.get().golemAttackGrade; }
        @Override public boolean isBoss() { return true; }
        @Override public String patternKorean() { return pattern == null ? "" : pattern.korean(); }
        @Override public void onParried(Fighter by, int kind) { GolemBoss.this.onParried(by, kind); }
    }

    final class GolemTarget implements Target, HitResolver.Receiver, HitResolver.Striker {
        @Override public UUID uuid() { return carrier.getUniqueId(); }
        @Override public int entityId() { return carrier.getEntityId(); }
        @Override public String korean() { return "녹슨 수문장"; }
        @Override public World world() { return arena.world(); }
        @Override public Vec3 feet() { return pos; }
        @Override public double yaw() { return yaw; }
        @Override public boolean alive() { return present() && state != State.DEAD && carrier != null; }
        @Override public double radius() { return 4.5; }

        @Override
        public List<TBox> boxes(int rewind) {
            Snap s = snap(rewind);
            RigPose pose = GolemDefs.pose(s.clip(), s.t());
            List<TBox> out = new ArrayList<>();
            boolean chestBroken = shells.get(Shell.CHEST) <= 0;
            for (GolemDefs.GHurtbox g : GolemDefs.hurtboxes(pose, s.pos(), s.yaw(), neckExpanded)) {
                String sp = g.def().special();
                if ("heart".equals(sp) && !chestBroken) continue;
                if ("crack".equals(sp) && chestBroken) continue;
                out.add(new TBox(g.box(), g.def()));
            }
            return out;
        }

        @Override
        public List<GolemDefs.Capsule> parryShapes(int rewind) {
            if (state != State.ATTACK || pattern == null) return List.of();
            Snap s = snap(rewind);
            AnimLibrary.Clip c = GolemDefs.clip(s.clip());
            if (c == null) return List.of();
            for (int i = 0; i < pattern.windows().size(); i++) {
                Window w = pattern.window(i);
                if (windowDone[i] || !w.parryable()) continue;
                double st = c.marker(w.startMarker(), -1), en = c.marker(w.endMarker(), -1);
                if (s.t() >= st && s.t() <= en) {
                    List<GolemDefs.Capsule> out = new ArrayList<>();
                    for (GolemDefs.Capsule cap : GolemDefs.shapes(w.shape(), GolemDefs.pose(s.clip(), s.t()), s.pos(), s.yaw()))
                        if (cap.weapon()) out.add(cap);
                    activeIndex = i;
                    return out;
                }
            }
            return List.of();
        }

        int activeIndex;

        @Override public GolemDefs.Capsule blockSurface() { return null; }
        @Override public GolemDefs.Window activeWindow() { return pattern == null ? null : pattern.window(Math.min(activeIndex, pattern.windows().size() - 1)); }

        @Override
        public Outcome takePlayerHit(Fighter f, Action a, TBox box, double damage, double staggerMult, boolean bare, Vec3 point, String breakdown) {
            return GolemBoss.this.takeHit(f, a, box, damage, staggerMult, bare);
        }

        @Override public void pauseForHitstop(int ticks) { pause = Math.max(pause, ticks); }
        @Override public int attackGrade() { return Tuning.get().golemAttackGrade; }
        @Override public boolean isBoss() { return true; }
        @Override public void onParried(Fighter by, int kind) { GolemBoss.this.onParried(by, kind); }
        @Override public String patternKorean() { return pattern == null ? "" : pattern.korean(); }
    }

    private final GolemTarget target = new GolemTarget();

    private Snap snap(int rewind) {
        Snap best = null;
        long want = cs.tick - rewind;
        for (Snap s : history) if (s.tick() <= want) best = s;
        if (best == null) return new Snap(cs.tick, clip, animT, pos, yaw);
        return best;
    }

    private boolean invulnNow() {
        return invulnerable || state == State.INTRO || state == State.TRANSITION || state == State.DEAD || state == State.DORMANT;
    }

    HitResolver.Receiver.Outcome takeHit(Fighter f, Action a, Target.TBox tbox, double damage, double staggerMult, boolean bare) {
        Tuning t = Tuning.get();
        if (invulnNow()) return new HitResolver.Receiver.Outcome("무적(연출 중)", true, false, false);
        GolemDefs.GBox g = tbox.golem();
        String sp = g == null ? null : g.special();
        double hpDmg, shellDmg = 0, stg = 0;
        Shell shell = g == null ? null : g.shell();
        boolean metal = true;
        boolean broke = false;
        String res;
        double hpMult = (state == State.KNEEL ? t.golemKneelHpMult : 1) * (phase >= 3 ? t.golemPhase3HpMult : 1);
        if ("knee".equals(sp) || "neck".equals(sp)) {
            hpDmg = bare ? 0 : damage;
            stg = damage * t.golemExposedStaggerMult;
            metal = false;
            res = "급소(외피 무시)";
        } else if ("heart".equals(sp)) {
            hpDmg = bare ? 0 : damage;
            stg = damage * t.golemExposedStaggerMult * t.golemHeartStaggerMult;
            metal = false;
            res = "급소(심장)";
        } else if ("stone".equals(sp)) {
            hpDmg = bare ? 0 : damage * t.golemPelvisMult;
            res = "돌 몸통 ×0.6";
        } else if (shell != null && shells.get(shell) > 0) {
            double gearMult = t.golemShellBaseMult + t.golemShellPerGear * f.powerGear;
            shellDmg = bare ? damage * t.barehandGolemShellMult : damage * gearMult;
            if ("crack".equals(sp)) shellDmg *= 1.5;
            hpDmg = bare ? 0 : damage * t.golemHpThroughShell;
            res = String.format(Locale.ROOT, "%s 외피 −%.2f%s", shell.korean, shellDmg, "crack".equals(sp) ? "(균열 ×1.5)" : "");
        } else {
            hpDmg = bare ? 0 : damage;
            stg = damage * t.golemExposedStaggerMult;
            metal = false;
            res = "노출 부위";
        }
        if (shellDmg > 0 && shell != null) {
            double before = shells.get(shell);
            double after = Math.max(0, before - shellDmg);
            shells.put(shell, after);
            if (before > 0 && after <= 0) {
                broke = true;
                World w = arena.world();
                Net.sound(w, pos, "golem_armor_break", 1.5f, 1f);
                Net.fx(w, Proto.FX_SHARDS, pos.add(0, 2.2, 0), Vec3.UP, 1.5);
                cs.log.add(false, "녹슨 수문장 " + shell.korean + " 외피 파괴!");
                if (state != State.KNEEL && state != State.TRANSITION) {
                    setState(State.SHELL_STAGGER, "golem_shell_stagger", false, 1.0);
                    stateTicks = t.golemShellBreakStagger;
                    pattern = null;
                }
            }
        }
        hpDmg *= hpMult;
        double hpBefore = hp;
        hp = Math.max(0, hp - hpDmg);
        if (stg > 0 && !bare) addStagger(stg * staggerMult);
        String out = String.format(Locale.ROOT, "%s, 체력 %.1f→%.1f", res, hpBefore, hp);
        checkPhase();
        if (hp <= 0) die(f);
        return new HitResolver.Receiver.Outcome(out, metal, false, broke);
    }

    void addStagger(double v) {
        if (state == State.KNEEL || state == State.DEAD) return;
        stagger += v;
        if (stagger >= Tuning.get().golemStaggerLimit) {
            stagger = Tuning.get().golemStaggerLimit;
            setState(State.KNEEL, "golem_kneel", false, 1.0);
            stateTicks = Tuning.get().golemKneelTicks;
            pattern = null;
            cs.log.add(false, "녹슨 수문장 무릎 꿇음! (60틱, 받는 체력 피해 ×1.2)");
            Net.sound(arena.world(), pos, "golem_joint_creak", 1.5f, 0.5f);
        }
    }

    private void checkPhase() {
        Tuning t = Tuning.get();
        if (phase == 1 && hp <= t.golemHp * t.golemPhase2 && hp > 0) {
            phase = 2;
            double cap = t.golemChestShell * t.golemChestForceCrack;
            if (shells.get(Shell.CHEST) > cap) shells.put(Shell.CHEST, cap);
            setState(State.TRANSITION, "golem_roar", false, 1.0);
            stateTicks = t.golemTransitionTicks;
            pattern = null;
            Net.sound(arena.world(), pos, "golem_roar", 2f, 1f);
            for (Fighter f : cs.all()) {
                if (f.feet().distanceTo(pos) <= 3) cs.hits.push(f, pos, t.golemRoarPush);
            }
            cs.log.add(true, "페이즈 2 · 균열: 포효 (가슴 외피 균열)");
        } else if (phase == 2 && hp <= t.golemHp * t.golemPhase3 && hp > 0) {
            phase = 3;
            shells.put(Shell.CHEST, 0.0);
            setState(State.TRANSITION, "golem_overheat", false, 1.0);
            stateTicks = t.golemTransitionTicks;
            pattern = null;
            Net.sound(arena.world(), pos, "golem_molten_boil", 2f, 0.8f);
            Net.fx(arena.world(), Proto.FX_STEAM, pos.add(0, 2.5, 0), Vec3.UP, 2);
            cs.log.add(true, "페이즈 3 · 폭주: 심장 과열 (가슴 외피 파괴, 받는 체력 피해 ×1.3)");
        }
    }

    private void die(Fighter killer) {
        setState(State.DEAD, "golem_death", false, 1.0);
        deathTicks = 0;
        pattern = null;
        cs.log.add(false, "녹슨 수문장 처치!");
        for (Fighter f : cs.all()) {
            if (arena.inside(f.feet(), Tuning.get().arenaLeaveDistance)) {
                cs.addXp(f, Tuning.get().golemXp);
                f.player.getInventory().addItem(Items.shard());
                Net.toast(f.player, "녹슨 수문장을 쓰러뜨렸습니다! 경험치 +" + Tuning.get().golemXp, 0);
            }
        }
    }

    void onParried(Fighter by, int kind) {
        Tuning t = Tuning.get();
        if (state != State.ATTACK) return;
        windowDone[0] = windowDone[1] = true;
        pattern = null;
        switch (kind) {
            case 0 -> { setState(State.PARRIED, "golem_parried", false, 1.0); stateTicks = 2 + 8; }
            case 1 -> {
                setState(State.PARRIED, "golem_parried", false, 1.0);
                stateTicks = 10 + t.parryDominantRecoveryAdd;
                pos = moveClamped(pos, Frame.forward(yaw).scale(-t.parryDominantPush));
                addStagger(t.golemDominantParryStagger * (by.crossCounterTicks > 0 ? 2 : 1));
            }
            case 2 -> {
                setState(State.DEFLECTED, "golem_deflected", false, 1.0);
                stateTicks = t.deflectOpenTicks;
                addStagger(t.golemDeflectStagger);
            }
            default -> {}
        }
    }

    // ------------------------------------------------------------ 상태 전송 (05번 2.5 보스 바)
    private void sendState() {
        if (carrier == null) return;
        Proto.Writer w = new Proto.Writer(Proto.S2C_BOSS).i(carrier.getEntityId()).f(hp).f(Tuning.get().golemHp).b(phase)
                .b(state.ordinal()).f(stagger).f(Tuning.get().golemStaggerLimit);
        for (Shell s : Shell.values()) w.f(shells.get(s)).f(shellMax(s));
        double intro = state == State.INTRO ? 1 - stateTicks / (double) Tuning.get().golemIntroTicks : 1;
        w.f(intro).bool(neckExpanded).f(yaw).f(speedMult);
        Net.near(arena.world(), pos, w);
    }

    public void syncTo(Player p) {
        if (!present() || carrier == null) return;
        Net.send(p, new Proto.Writer(Proto.S2C_BOSS_ANIM).i(carrier.getEntityId()).s(clip).l(cs.tick).f(animT).f(effSpeed()).bool(loop).f(yaw));
    }

    public void setPhase(int ph) {
        Tuning t = Tuning.get();
        if (!present()) return;
        if (ph == 2) { hp = t.golemHp * 0.59; phase = 1; checkPhase(); }
        else if (ph == 3) { hp = t.golemHp * 0.29; phase = 2; checkPhase(); }
        else { hp = t.golemHp; phase = 1; resetShells(); }
    }

    public void shellCommand(String part, boolean destroy) {
        for (Shell s : Shell.values()) {
            if (part.equals("all") || s.name().equalsIgnoreCase(part) || s.korean.equals(part)) shells.put(s, destroy ? 0.0 : shellMax(s));
        }
    }

    public boolean isCarrier(UUID id) { return carrier != null && carrier.getUniqueId().equals(id); }

    @Override
    public Collection<? extends Target> targets() {
        return target.alive() ? List.of(target) : List.of();
    }

    public State state() { return state; }
    public Pattern pattern() { return pattern; }
    public int entityId() { return carrier == null ? -1 : carrier.getEntityId(); }
    public Material dummy() { return Material.AIR; }
}
