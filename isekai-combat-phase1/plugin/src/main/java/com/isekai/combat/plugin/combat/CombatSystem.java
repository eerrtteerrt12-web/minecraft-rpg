package com.isekai.combat.plugin.combat;

import com.isekai.combat.plugin.IsekaiCombatPhase1Plugin;
import com.isekai.combat.plugin.Items;
import com.isekai.combat.plugin.Net;
import com.isekai.combat.plugin.profile.Profile;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 플레이어 전투의 서버 권한 처리(01·02·03·04번): 입력 버퍼, 전투 모드, 콤보, 공격 판정, 막기, 대시·구르기,
 * 기어·스태미나, 경직·쓰러짐, 스킬. 매 틱 실행되고 HUD 값을 클라이언트로 보낸다.
 */
public final class CombatSystem {

    public final IsekaiCombatPhase1Plugin plugin;
    public final JudgmentLog log;
    public HitResolver hits;
    public final Map<UUID, Fighter> fighters = new HashMap<>();
    public long tick;
    private long attackSeq = 1;
    private final NamespacedKey moveKey;
    private final NamespacedKey healthKey;
    private final NamespacedKey jumpKey;
    private final List<TargetProvider> targetProviders = new ArrayList<>();

    public interface TargetProvider { Collection<? extends Target> targets(); }

    public CombatSystem(IsekaiCombatPhase1Plugin plugin) {
        this.plugin = plugin;
        this.log = new JudgmentLog(plugin.getLogger());
        this.moveKey = new NamespacedKey(plugin, "combat_move");
        this.healthKey = new NamespacedKey(plugin, "combat_health");
        this.jumpKey = new NamespacedKey(plugin, "combat_jump");
    }

    public void addTargets(TargetProvider p) { targetProviders.add(p); }

    public List<Target> allTargets() {
        List<Target> out = new ArrayList<>();
        for (TargetProvider p : targetProviders) out.addAll(p.targets());
        return out;
    }

    public Fighter fighter(Player p) { return p == null ? null : fighters.get(p.getUniqueId()); }

    // ------------------------------------------------------------ 접속
    public Fighter join(Player p) {
        Profile prof = Profile.load(plugin, p);
        Fighter f = new Fighter(p, prof);
        fighters.put(p.getUniqueId(), f);
        grantStarterIfNeeded(f, false);
        syncMaxHealth(f);
        return f;
    }

    public void quit(Player p) {
        Fighter f = fighters.remove(p.getUniqueId());
        if (f != null) {
            f.profile.save(plugin, p);
            removeMoveModifier(p);
            AttributeInstance ji = p.getAttribute(Attribute.JUMP_STRENGTH);
            if (ji != null) for (AttributeModifier m : new ArrayList<>(ji.getModifiers())) if (m.getKey().equals(jumpKey)) ji.removeModifier(m);
        }
    }

    /** 04번 9.3 기본 지급: 견습 직검(핫바 1번), 전직서(가방), 치유 물약 3개(핫바 8번). 한 번만 */
    public boolean grantStarterIfNeeded(Fighter f, boolean force) {
        if (f.profile.starterGranted && !force) return false;
        Player p = f.player;
        p.getInventory().setItem(0, Items.sword());
        p.getInventory().setItem(7, Items.potion(3));
        p.getInventory().addItem(Items.scroll());
        f.profile.starterGranted = true;
        f.profile.save(plugin, p);
        return true;
    }

    // ------------------------------------------------------------ 입력 수신
    public void onInput(Player p, int kind, int a, int b) {
        Fighter f = fighter(p);
        if (f == null) return;
        if (kind == Proto.IN_QUICK_USE) { useQuickItem(f, a); return; }
        if (kind == Proto.IN_OPEN_INVENTORY) { Net.toast(p, "전투 중에는 가방을 열 수 없습니다", 1); return; }
        if ((kind == Proto.IN_ATTACK || kind == Proto.IN_THRUST) && a >= 500_000) {
            // 피드백 3: 조준점/락온 쪽 몸 방향(클라이언트가 이미 몸을 돌림). 공격 시작 때 이 방향으로 판정
            f.aimYaw = Frame.wrapDeg((a - 1_000_000) / 100.0);
            f.aimTick = tick;
            a = 0;
        }
        f.inputs.add(new Fighter.Input((byte) kind, a, b, tick));
    }

    public void onKeys(Player p, int bits) {
        Fighter f = fighter(p);
        if (f == null) return;
        f.keys = bits;
        boolean held = (bits & Proto.KEY_BLOCK) != 0;
        if (held && !f.blockHeld) {
            // 피드백 3 막기 타이밍 패링: 누른 순간을 핑만큼 앞당겨 기록(서버 도착 지연 보정)
            int comp = Math.min(Tuning.get().guardParryLagCompMaxTicks, (int) Math.round((p.getPing() + f.lagSimMs) / 50.0));
            f.blockPressTick = tick - comp;
        }
        f.blockHeld = held;
    }

    /** 02번 5장: 휘기 창이 끝나면 클라이언트가 보낸 값. 서버는 최대 각으로 잘라 같은 회전을 판정에 적용 */
    public void onCurve(Player p, int attackId, double yaw, double pitch) {
        Fighter f = fighter(p);
        if (f == null || f.action == null || !f.action.isAttack() || f.action.attackId != attackId || !f.action.def.curveAllowed()) return;
        if (f.action.t >= MotionTrack.get(f.action.clip).activeStartTick()) return; // 유효 구간 시작 뒤에는 무시
        double max = CombatRules.curveMaxDeg(f.d.controlRaw);
        double len = Math.hypot(yaw, pitch);
        if (len > max) { yaw *= max / len; pitch *= max / len; }
        f.action.curveYaw = yaw;
        f.action.curvePitch = pitch;
        broadcastAction(f, f.action, -1);
    }

    /** 초고속 베기 형태 선택(마우스 누적 yaw) / 전진 찌르기 겨눔 */
    public void onAim(Player p, double yaw, double pitch) {
        Fighter f = fighter(p);
        if (f == null || f.action == null) return;
        Action a = f.action;
        if (a.kind == Action.Kind.CHOGO_STANCE && a.chogoForm < 0) {
            boolean curveOk = f.d.controlRaw >= Tuning.get().chogosokCurveControl;
            double th = Tuning.get().chogosokSelectYawDeg;
            if (curveOk && yaw <= -th) startChogosok(f, 1);
            else if (curveOk && yaw >= th) startChogosok(f, 2);
        } else if (a.isAttack() && "forward_thrust".equals(a.def.id()) && a.t < MotionTrack.get(a.clip).activeStartTick()) {
            double max = CombatRules.forwardThrustAimDeg(f.d.controlRaw);
            a.curveYaw = CombatRules.clamp(yaw, -max, max);
            a.curvePitch = CombatRules.clamp(pitch, -max, max);
            broadcastAction(f, a, -1);
        }
    }

    // ------------------------------------------------------------ 매 틱
    public void tickAll() {
        tick++;
        for (Fighter f : new ArrayList<>(fighters.values())) {
            if (!f.player.isOnline()) continue;
            try {
                tickFighter(f);
            } catch (Exception ex) {
                plugin.getLogger().warning("전투 처리 오류(" + f.player.getName() + "): " + ex);
                ex.printStackTrace();
            }
        }
    }

    private void tickFighter(Fighter f) {
        Player p = f.player;
        double prevMaxHp = f.d.maxHp;
        f.recompute();
        if (prevMaxHp != f.d.maxHp) syncMaxHealth(f);
        f.def = Math.min(f.def, f.d.maxDef);
        f.stamina = Math.min(f.stamina, f.d.maxStamina);
        f.airborne = !p.isOnGround();

        // 손에 든 물건이 바뀌면 전투 모드 해제(핫바 잠금을 우회한 경우)
        if (f.stance == Fighter.Stance.DRAWN && !f.holdingSword()) leaveCombat(f, false);
        if (f.stance == Fighter.Stance.BARE && !f.emptyHand()) leaveCombat(f, false);

        timers(f);
        handleBlockState(f);
        processInputs(f);
        consumeBuffer(f);
        stepAction(f);
        applyReservation(f, false);
        resources(f);
        updateMovement(f);
        sendSelf(f);
    }

    private void timers(Fighter f) {
        f.cooldown.replaceAll((k, v) -> Math.max(0, v - 1));
        f.skillFailFlash.replaceAll((k, v) -> Math.max(0, v - 1));
        if (f.crossCounterTicks > 0) {
            f.crossCounterTicks--;
            if ((f.keys & Proto.KEY_BACK) != 0) {
                if (++f.crossBackTicks > Tuning.get().crossCounterRetreatTicks) f.crossCounterTicks = 0;
            }
        } else f.crossBackTicks = 0;
        if (f.parryFollowTicks > 0) f.parryFollowTicks--;
        if (f.quickCooldown > 0) f.quickCooldown--;
        if (f.autoDropFlash > 0) f.autoDropFlash--;
        if (f.gearFailShake > 0) f.gearFailShake--;
        if (f.keyCardTicks > 0) f.keyCardTicks--;
        if (f.reserveTicks > 0 && --f.reserveTicks == 0) { f.reserveSpeed = -1; f.reservePower = -1; }
        // 01번 2장 자동 해제: 마지막 공격·피격 후 30초
        if (f.stance != Fighter.Stance.SHEATHED && f.action == null
                && tick - Math.max(f.lastHit, f.lastEngage) > Tuning.get().autoSheatheSeconds * 20L) {
            startSheathe(f);
        }
    }

    // ------------------------------------------------------------ 입력 처리
    private void processInputs(Fighter f) {
        while (!f.inputs.isEmpty()) {
            Fighter.Input in = f.inputs.poll();
            switch (in.kind()) {
                case Proto.IN_TOGGLE_COMBAT -> toggleCombat(f);
                case Proto.IN_GEAR -> gearInput(f, in.a(), in.b());
                case Proto.IN_SKILL -> useSkill(f, in.a());
                case Proto.IN_JUMP -> onJump(f);
                case Proto.IN_LANDED -> onLanded(f);
                case Proto.IN_ATTACK, Proto.IN_THRUST, Proto.IN_DASH, Proto.IN_ROLL -> {
                    if (f.stance == Fighter.Stance.SHEATHED && (in.kind() == Proto.IN_ATTACK || in.kind() == Proto.IN_THRUST)) break;
                    if ((in.kind() == Proto.IN_DASH || in.kind() == Proto.IN_ROLL) && f.stance == Fighter.Stance.SHEATHED) break;
                    if (in.kind() == Proto.IN_DASH && f.airborne) { f.airShiftQueued = true; f.buffered = new Fighter.Input(in.kind(), in.a(), in.b(), tick); break; }
                    f.buffered = new Fighter.Input(in.kind(), in.a(), in.b(), tick); // 마지막 입력 1개만
                }
                default -> {}
            }
        }
    }

    private void consumeBuffer(Fighter f) {
        Fighter.Input b = f.buffered;
        if (b == null) return;
        if (tick - b.tick() > Tuning.get().inputBufferTicks) { f.buffered = null; f.airShiftQueued = false; return; }
        boolean ok = switch (b.kind()) {
            case Proto.IN_ATTACK -> tryAttack(f, false);
            case Proto.IN_THRUST -> tryAttack(f, true);
            case Proto.IN_DASH -> !f.airborne && tryDash(f, b.a(), b.b());
            case Proto.IN_ROLL -> tryRoll(f, b.a(), b.b(), false);
            default -> true;
        };
        if (ok) { f.buffered = null; f.airShiftQueued = false; }
    }

    // ------------------------------------------------------------ 전투 모드 (01번 2장)
    private void toggleCombat(Fighter f) {
        Action a = f.action;
        boolean free = a == null || a.kind == Action.Kind.BLOCK || a.kind == Action.Kind.READY_GUARD;
        if (!free) return;
        if (f.stance == Fighter.Stance.SHEATHED) {
            if (f.holdingSword()) {
                double len = CombatRules.drawTicks(f.eff(Stat.AGI));
                Action d = new Action(Action.Kind.DRAW, "draw", len);
                d.speed = MotionTrack.get("draw").totalTicks() / len;
                d.length = MotionTrack.get("draw").totalTicks();
                setAction(f, d);
                Net.sound(f.player.getWorld(), f.feet().add(0, 1, 0), "sword_draw", 0.8f, 1.0f);
            } else if (f.emptyHand()) {
                setAction(f, new Action(Action.Kind.RAISE, "bare_raise", Tuning.get().barehandRaiseTicks));
            } else {
                Net.toast(f.player, "검을 들거나 손을 비워야 합니다", 1);
            }
        } else {
            startSheathe(f);
        }
    }

    private void startSheathe(Fighter f) {
        if (f.stance == Fighter.Stance.BARE) {
            leaveCombat(f, true);
            return;
        }
        setAction(f, new Action(Action.Kind.SHEATHE, "sheathe", Tuning.get().sheatheTicks));
        Net.sound(f.player.getWorld(), f.feet().add(0, 1, 0), "sword_draw", 0.6f, 0.8f);
    }

    public void leaveCombat(Fighter f, boolean quiet) {
        f.stance = Fighter.Stance.SHEATHED;
        f.action = null;
        f.buffered = null;
        broadcastStance(f);
        broadcastAction(f, null, -1);
    }

    private void enterStance(Fighter f, Fighter.Stance s) {
        f.stance = s;
        f.lastEngage = tick;
        broadcastStance(f);
        if (!f.profile.keyCardSeen) {
            f.keyCardTicks = 200;
            f.profile.keyCardSeen = true;
        }
    }

    // ------------------------------------------------------------ 막기 (03번 3장)
    private void handleBlockState(Fighter f) {
        Action a = f.action;
        if (f.stance == Fighter.Stance.SHEATHED) return;
        boolean wantFull = (f.keys & Proto.KEY_BACK) != 0 && f.stance == Fighter.Stance.DRAWN;
        if (f.blockHeld) {
            if (a != null && a.kind == Action.Kind.BLOCK) {
                if (a.fullBlock != wantFull) {
                    a.fullBlock = wantFull;
                    a.clip = blockClip(f, wantFull);
                    a.t = 0;
                    broadcastAction(f, a, -1);
                } else {
                    String want = blockClip(f, wantFull);
                    if (!want.equals(a.clip)) {
                        a.clip = want;
                        broadcastAction(f, a, -1);
                    }
                }
                return;
            }
            if (canInterruptForDefense(f)) {
                Action b = new Action(Action.Kind.BLOCK, blockClip(f, wantFull), Tuning.get().blockEnterTicks);
                b.loop = true;
                b.fullBlock = wantFull;
                applyReservation(f, true);
                setAction(f, b);
            }
        } else if (a != null && a.kind == Action.Kind.BLOCK) {
            setAction(f, null);
        }
    }

    /** 03번 3.1: 위를 보면 높게, 아래를 보면 낮게(한손 ±0.4, 전신 머리 위 2.0 / 허리 0.9) */
    private String blockClip(Fighter f, boolean full) {
        if (f.stance == Fighter.Stance.BARE) return "bare_block";
        float pitch = f.player.getLocation().getPitch();
        String h = pitch < -25 ? "high" : pitch > 25 ? "low" : "mid";
        return (full ? "block_full_" : "block_one_") + h;
    }

    /** 막기·대시·구르기로 끊을 수 있는 상태인가(02번 4.4, 01번 4장) */
    boolean canInterruptForDefense(Fighter f) {
        Action a = f.action;
        if (a == null) return true;
        return switch (a.kind) {
            case BLOCK, READY_GUARD -> true;
            case ATTACK -> a.t >= MotionTrack.get(a.clip).marker("cancel_from", MotionTrack.get(a.clip).activeEndTick());
            case GUARD_PUSH -> a.t >= 4;
            case KNOCKDOWN -> a.stage == 4;
            default -> false;
        };
    }

    // ------------------------------------------------------------ 공격 시작 (02번 4장)
    private boolean tryAttack(Fighter f, boolean thrustKey) {
        if (f.stance == Fighter.Stance.SHEATHED) return true;
        Action a = f.action;
        boolean bare = f.stance == Fighter.Stance.BARE;
        // 콤보: 다음 타 연결 시점
        if (a != null && a.isAttack()) {
            MotionTrack tr = MotionTrack.get(a.clip);
            String next = a.def.comboNext();
            if (!thrustKey && next != null && !a.ended) {
                double combo = tr.marker("combo_next", tr.activeEndTick());
                if (a.t >= combo) {
                    startAttack(f, AttackDef.get(next));
                    return true;
                }
                return false; // 아직 연결 시점 전: 버퍼에 남김
            }
            if (!a.finished()) return false;
        } else if (a != null && a.kind != Action.Kind.READY_GUARD) {
            if (a.kind == Action.Kind.ROLL && a.t >= Tuning.get().rollTicks) {
                // 일어남 6틱 동안 좌클릭 → 구르기 베기
            } else if (a.kind == Action.Kind.DASH && !thrustKey) {
                // 대시 중 좌클릭 → 대시 베기
            } else {
                return false;
            }
        }
        AttackDef def;
        if (thrustKey) def = AttackDef.get(bare ? "bare_kick" : "thrust");
        else def = AttackDef.get(postMoveVariant(f, bare));
        startAttack(f, def);
        return true;
    }

    /** 02번 4.6 / 4.7 이동 뒤 공격 자동 선택(좌클릭 누른 순간) */
    private String postMoveVariant(Fighter f, boolean bare) {
        Tuning t = Tuning.get();
        boolean dashing = f.action != null && f.action.kind == Action.Kind.DASH;
        boolean rolling = f.action != null && f.action.kind == Action.Kind.ROLL;
        if (f.airborne) return bare ? "bare_hammer" : "jump_slash";
        if (rolling || tick - f.lastRollEnd <= t.postRollWindow) return bare ? "bare_low_hook" : "roll_slash";
        if (dashing || tick - f.lastDashEnd <= t.postDashWindow) return bare ? "bare_shoulder" : "dash_slash";
        boolean moving = (f.keys & (Proto.KEY_FORWARD)) != 0;
        if ((f.keys & Proto.KEY_SPRINT) != 0 && moving) return bare ? "bare_run_straight" : "run_slash";
        return bare ? "bare_jab" : "slash_1";
    }

    public double attackCost(Fighter f, AttackDef def) {
        double c = def.cost();
        boolean basic = def.skillId() == null && !def.bare();
        if (basic && f.profile.job == JobClass.APPRENTICE_SWORDSMAN && f.holdingSword()) {
            int lv = f.profile.skill(Profile.SWORD_MASTERY);
            if (lv > 0) c *= 1 - Tuning.get().swordMasteryStaminaCut[lv - 1];
        }
        String prof = def.skillId() == null ? Profile.SWORDSMANSHIP : def.skillId();
        c *= 1 - CombatRules.proficiencyBonus(CombatRules.proficiencyStage(f.profile.prof(prof)));
        return c;
    }

    public void startAttack(Fighter f, AttackDef def) {
        double cost = attackCost(f, def);
        if (f.stamina < cost) {
            Net.toast(f.player, "스태미나 부족", 1);
            return;
        }
        spendStamina(f, cost);
        applyReservation(f, true);
        MotionTrack tr = MotionTrack.get(def.clip());
        Action a = new Action(Action.Kind.ATTACK, def.clip(), tr.totalTicks());
        a.def = def;
        a.attackId = ++attackSeq;
        a.speed = f.actionSpeed();
        a.yaw = attackYaw(f);
        a.origin = f.feet();
        a.lungeDir = Frame.forward(a.yaw);
        a.startedInCrossWindow = f.crossCounterTicks > 0;
        if (!def.bare()) {
            double wob = CombatRules.wobbleDeg(f.eff(Stat.STR), f.eff(Stat.AGI), f.d.controlRaw);
            double[] wv = CombatRules.wobbleVector(a.attackId, wob);
            a.wobbleYaw = wv[0];
            a.wobblePitch = wv[1];
        }
        f.lastEngage = tick;
        setAction(f, a);
        if (def.lungeDistance() > 0) sendLunge(f, a);
    }

    /** 공격 방향: 방금 받은 조준 방향(입력 버퍼 + 2틱 안) > 지금 플레이어 방향 */
    double attackYaw(Fighter f) {
        if (tick - f.aimTick <= Tuning.get().inputBufferTicks + 2) return f.aimYaw;
        return f.player.getLocation().getYaw();
    }

    private void sendLunge(Fighter f, Action a) {
        Vec3 dir = a.lungeDir.scale(a.def.lungeDistance());
        double ticks = Math.max(1, (a.def.lungeTo() - a.def.lungeFrom()) / a.speed);
        int delay = (int) Math.round(a.def.lungeFrom() / a.speed);
        double allowed = clearDistance(f.player.getWorld(), a.origin, a.lungeDir, a.def.lungeDistance());
        dir = a.lungeDir.scale(allowed);
        // S2C_MOVE: 종류, 총 이동 x, 총 이동 z, 틱 수, 지연 틱
        Net.send(f.player, new Proto.Writer(Proto.S2C_MOVE).b(Proto.MOVE_LUNGE).f(dir.x()).f(dir.z()).b((int) Math.round(ticks)).b(delay));
    }

    /** 돌진형 공격: 판정용 발 위치 = 시작 위치 + 진행분(벽에 막히면 멈춤) */
    Vec3 attackFeet(Fighter f, Action a, double t) {
        if (a.def == null || a.def.lungeDistance() <= 0) return f.feet();
        double from = a.def.lungeFrom(), to = a.def.lungeTo();
        double prog = t <= from ? 0 : t >= to ? 1 : (t - from) / (to - from);
        double want = prog * a.def.lungeDistance();
        Vec3 o = a.origin;
        double allowed = clearDistance(f.player.getWorld(), o, a.lungeDir, a.def.lungeDistance());
        return o.add(a.lungeDir.scale(Math.min(want, allowed)));
    }

    /** 앞으로 몸이 지나갈 수 있는 거리(허리 높이에 블록이 있으면 그 앞에서 멈춤) */
    public static double clearDistance(org.bukkit.World w, Vec3 from, Vec3 dir, double max) {
        double step = 0.1;
        for (double d = step; d <= max + 1e-6; d += step) {
            Vec3 p = from.add(dir.scale(d + 0.3));
            for (double h : new double[]{0.5, 1.2}) {
                Block b = w.getBlockAt((int) Math.floor(p.x()), (int) Math.floor(p.y() + h), (int) Math.floor(p.z()));
                if (b.getType().isSolid()) return Math.max(0, d - step);
            }
        }
        return max;
    }

    // ------------------------------------------------------------ 대시·구르기 (03번 2장)
    private boolean tryDash(Fighter f, int dx, int dz) {
        if (!canInterruptForDefense(f) && !(f.action != null && f.action.kind == Action.Kind.DASH && tick >= f.dashReady && f.action.t >= 8)) return false;
        if (f.action != null && f.action.kind == Action.Kind.DASH) return false;
        if (tick < f.dashReady) return false;
        Tuning t = Tuning.get();
        if (f.exhausted || f.stamina < t.costDash) { Net.toast(f.player, f.exhausted ? "기력이 바닥났습니다" : "스태미나 부족", 1); return true; }
        if (dx == 0 && dz == 0) dz = -1;
        spendStamina(f, t.costDash);
        double mult = dz > 0 ? (dx == 0 ? 1.0 : t.dashSideMult) : dz == 0 ? t.dashSideMult : t.dashBackMult;
        double dist = t.dashDistance[f.speedGear] * mult;
        Vec3 local = new Vec3(dx, 0, dz).normalize();
        Vec3 world = Frame.toWorldDir(f.player.getLocation().getYaw(), local);
        Action a = new Action(Action.Kind.DASH, "dash", t.dashAccelTicks + t.dashDecelTicks);
        a.dirX = world.x();
        a.dirZ = world.z();
        a.visYaw = (float) Math.toDegrees(Math.atan2(-local.x(), local.z()));
        applyReservation(f, true);
        setAction(f, a);
        f.lastEngage = tick;
        Net.send(f.player, new Proto.Writer(Proto.S2C_MOVE).b(Proto.MOVE_DASH).f(world.x() * dist).f(world.z() * dist).b(t.dashAccelTicks + t.dashDecelTicks).b(0));
        Net.sound(f.player.getWorld(), f.feet(), "dash_push_off", 0.8f, 1.0f);
        Net.fx(f.player.getWorld(), Proto.FX_DUST, f.feet(), world, 1);
        return true;
    }

    public boolean tryRoll(Fighter f, int dx, int dz, boolean auto) {
        if (!auto && !canInterruptForDefense(f)) return false;
        Tuning t = Tuning.get();
        double cost = auto ? t.costAutoDodge : t.costRoll;
        if (f.exhausted || f.stamina < cost) { if (!auto) Net.toast(f.player, "스태미나 부족", 1); return !auto; }
        if (dx == 0 && dz == 0) dz = -1;
        spendStamina(f, cost);
        Vec3 local = new Vec3(dx, 0, dz).normalize();
        Vec3 world = Frame.toWorldDir(f.player.getLocation().getYaw(), local);
        Action a = new Action(Action.Kind.ROLL, "roll", t.rollTicks + t.rollGetupTicks);
        a.visYaw = (float) Math.toDegrees(Math.atan2(-local.x(), local.z()));
        a.dirX = world.x();
        a.dirZ = world.z();
        applyReservation(f, true);
        setAction(f, a);
        f.lastEngage = tick;
        double dist = t.rollDistance;
        Net.send(f.player, new Proto.Writer(Proto.S2C_MOVE).b(Proto.MOVE_ROLL).f(world.x() * dist).f(world.z() * dist).b(t.rollTicks).b(0));
        Net.sound(f.player.getWorld(), f.feet(), "roll_cloth", 0.8f, 1.0f);
        Net.fx(f.player.getWorld(), Proto.FX_DUST, f.feet(), world, 0.6);
        return true;
    }

    public boolean rollInvulnerable(Fighter f) {
        Action a = f.action;
        Tuning t = Tuning.get();
        return a != null && a.kind == Action.Kind.ROLL && a.t >= t.rollIframeFrom && a.t < t.rollIframeTo + 1;
    }

    private void onJump(Fighter f) {
        Action a = f.action;
        if (a != null && a.kind == Action.Kind.DASH) {
            // 대시 → 점프: 2틱 연결 후 수평 속도의 90% 이어받기(클라이언트가 이동 처리)
            Action j = new Action(Action.Kind.DASH_JUMP, "dash_jump", Tuning.get().dashJumpLinkTicks);
            j.visYaw = a.visYaw;
            setAction(f, j);
            Net.send(f.player, new Proto.Writer(Proto.S2C_MOVE).b(Proto.MOVE_DASH_JUMP).f(a.dirX).f(a.dirZ).b(Tuning.get().dashJumpLinkTicks).b(0));
        }
    }

    private void onLanded(Fighter f) {
        if (f.airShiftQueued && f.buffered != null && f.buffered.kind() == Proto.IN_DASH) {
            f.buffered = new Fighter.Input(Proto.IN_DASH, f.buffered.a(), f.buffered.b(), tick);
        }
    }

    // ------------------------------------------------------------ 동작 진행
    private void stepAction(Fighter f) {
        Action a = f.action;
        if (a == null) return;
        if (a.hitstop > 0) { a.hitstop--; return; }
        double prev = a.t;
        a.t += a.speed;
        switch (a.kind) {
            case ATTACK -> stepAttack(f, a, prev);
            case DRAW -> { if (a.finished()) { setAction(f, null); enterStance(f, Fighter.Stance.DRAWN); } }
            case RAISE -> { if (a.finished()) { setAction(f, null); enterStance(f, Fighter.Stance.BARE); } }
            case SHEATHE -> { if (a.finished()) leaveCombat(f, true); }
            case BLOCK -> { if (a.t > a.length) a.t = a.length; }
            case DASH -> {
                if (a.finished()) {
                    f.lastDashEnd = tick;
                    f.dashReady = tick + Tuning.get().dashRepushTicks;
                    if (f.speedGear > 0) f.speedGear--; // 03번 2.1: 끝나면 속도 기어 −1
                    setAction(f, null);
                }
            }
            case DASH_JUMP, PARRY_STUN, RECOIL, DEFLECT, HIT -> { if (a.finished()) setAction(f, null); }
            case ROLL -> { if (a.finished()) { f.lastRollEnd = tick; setAction(f, null); } }
            case GUARD_PUSH -> { if (a.finished()) setAction(f, null); }
            case GUARD_BREAK -> { if (a.finished()) startKnockdown(f, true); }
            case CRIT_STAGGER -> { if (a.finished()) { f.stagger = 0; setAction(f, null); } }
            case KNOCKDOWN -> stepKnockdown(f, a);
            case CHOGO_STANCE -> {
                if (a.t >= 4 && "chogosok_stance".equals(a.clip)) { a.clip = "chogosok_hold"; a.loop = true; }
                if (--a.chogoWindow <= 0 && a.chogoForm < 0) {
                    boolean curveOk = f.d.controlRaw >= Tuning.get().chogosokCurveControl;
                    startChogosok(f, curveOk ? f.profile.chogosokDefaultForm : 0);
                }
            }
            case TIP_RECOVERY -> {
                if (a.finished()) {
                    int lv = Math.max(1, f.profile.skill(Profile.TIP_RECOVERY));
                    Action g = new Action(Action.Kind.READY_GUARD, "ready_guard", Tuning.get().readyGuardTicks[lv - 1]);
                    setAction(f, g);
                }
            }
            case READY_GUARD -> { if (a.finished()) setAction(f, null); }
            default -> {}
        }
    }

    private void stepAttack(Fighter f, Action a, double prev) {
        MotionTrack tr = MotionTrack.get(a.clip);
        double as = tr.activeStartTick(), ae = tr.activeEndTick();
        if (prev < as && a.t >= as) {
            boolean heavy = a.def.heavy();
            Net.sound(f.player.getWorld(), f.feet().add(0, 1.2, 0), heavy ? "swing_heavy" : "swing_light", 0.9f, 1.0f);
            if (a.def.skillId() != null) plugin.boss().notifySkillActive(f, a);
        }
        if (!a.ended && prev < ae && a.t > as) {
            double t0 = Math.max(as, prev), t1 = Math.min(ae, a.t);
            if (t1 > t0) {
                int rewind = Math.min(Tuning.get().maxLagRewindTicks, (int) Math.round((f.player.getPing() + f.lagSimMs) / 50.0));
                List<Sweeper.Contact> contacts = Sweeper.sweep(a, f.id, t0, t1, prev <= as,
                        t -> attackFeet(f, a, t), a.yaw, allTargets(), this::solidAt, rewind);
                for (Sweeper.Contact c : contacts) {
                    hits.onPlayerContact(f, a, c);
                    if (a.ended || f.action != a) break;
                }
                if (f.action == a) plugin.debug().serverBlade(f, a);
            }
        }
        if (f.action != a) return;
        // 전진 찌르기: 빗나가면 회복 16틱(앞으로 쏠린 몸)
        if ("forward_thrust".equals(a.clip) && a.t >= ae && !a.anyHit) {
            a.clip = "forward_thrust_miss";
            a.length = MotionTrack.get(a.clip).totalTicks();
            broadcastAction(f, a, -1);
        }
        if (a.finished()) setAction(f, null);
    }

    public boolean solidAt(Vec3 p) {
        Player any = null;
        for (Fighter f : fighters.values()) { any = f.player; break; }
        if (any == null) return false;
        Block b = any.getWorld().getBlockAt((int) Math.floor(p.x()), (int) Math.floor(p.y()), (int) Math.floor(p.z()));
        if (!b.getType().isSolid()) return false;
        BoundingBox bb = b.getBoundingBox();
        return bb.contains(p.x(), p.y(), p.z());
    }

    // ------------------------------------------------------------ 쓰러짐 (04번 6장)
    public void startKnockdown(Fighter f, boolean fromGuardBreak) {
        boolean lying = f.action != null && f.action.kind == Action.Kind.KNOCKDOWN && f.action.stage <= 2;
        if (lying) f.consecutiveDowns++; else f.consecutiveDowns = 1;
        Action k = new Action(Action.Kind.KNOCKDOWN, "knockdown_fall", 9999);
        k.loop = false;
        k.speed = 1;
        if (f.consecutiveDowns >= 3) {
            k.stage = 2;
            k.clip = "knockdown_getup";
            k.invulnerableRise = true;
            k.stageTicks = CombatRules.getupTicks(f.eff(Stat.AGI));
            k.speed = MotionTrack.get("knockdown_getup").totalTicks() / k.stageTicks;
        } else {
            k.stage = 1;
            k.stageTicks = 6 + CombatRules.groggyTicks(f.eff(Stat.VIT));
        }
        f.reserveSpeed = f.reservePower = -1;
        setAction(f, k);
    }

    private void stepKnockdown(Fighter f, Action a) {
        if (a.stage == 1 && a.t >= 6 && "knockdown_fall".equals(a.clip)) {
            a.clip = "knockdown_lie";
            a.loop = true;
            broadcastAction(f, a, -1);
        }
        if (--a.stageTicks > 0) return;
        if (a.stage == 1) {
            a.stage = 2;
            a.clip = "knockdown_getup";
            a.loop = false;
            a.t = 0;
            a.stageTicks = CombatRules.getupTicks(f.eff(Stat.AGI));
            a.speed = MotionTrack.get("knockdown_getup").totalTicks() / a.stageTicks;
            broadcastAction(f, a, -1);
        } else if (a.stage == 2) {
            a.stage = 3;
            a.stageTicks = CombatRules.postureTicks(f.d.controlRaw);
        } else {
            f.consecutiveDowns = 0;
            setAction(f, null);
        }
    }

    // ------------------------------------------------------------ 기어 (04번 7장)
    private void gearInput(Fighter f, int ds, int dp) {
        boolean busy = f.action != null && f.action.isAttack() && !f.action.finished();
        if (busy) {
            if (ds != 0) f.reserveSpeed = clampGear((f.reserveSpeed >= 0 ? f.reserveSpeed : f.speedGear) + ds);
            if (dp != 0) f.reservePower = clampGear((f.reservePower >= 0 ? f.reservePower : f.powerGear) + dp);
            f.reserveTicks = Tuning.get().gearReserveTicks;
            return;
        }
        if (ds != 0) setGear(f, true, f.speedGear + ds);
        if (dp != 0) setGear(f, false, f.powerGear + dp);
    }

    private static int clampGear(int g) { return Math.max(0, Math.min(3, g)); }

    /** 다음 전환 가능 시점에 예약된 기어 적용. force: 지금이 전환 시점 */
    void applyReservation(Fighter f, boolean force) {
        if (f.reserveTicks <= 0) return;
        boolean point = force || f.action == null || !f.action.isAttack() || f.action.finished();
        if (!point) return;
        if (f.reserveSpeed >= 0) setGear(f, true, f.reserveSpeed);
        if (f.reservePower >= 0) setGear(f, false, f.reservePower);
        f.reserveSpeed = f.reservePower = -1;
        f.reserveTicks = 0;
    }

    public void setGear(Fighter f, boolean speed, int target) {
        target = clampGear(target);
        int cur = speed ? f.speedGear : f.powerGear;
        int cap = speed ? f.d.speedCap : f.d.powerCap;
        if (target <= cur) {
            if (speed) f.speedGear = target; else f.powerGear = target;
            return;
        }
        if (f.exhausted || target > cap) { f.gearFailShake = 6; return; }
        Tuning t = Tuning.get();
        double disc = CombatRules.upkeepDiscount(speed ? f.eff(Stat.AGI) : f.eff(Stat.STR));
        double cost = (speed ? t.speedGearRaiseCost : t.powerGearRaiseCost) * disc * (target - cur);
        if (f.stamina < cost) { f.gearFailShake = 6; return; }
        spendStamina(f, cost);
        if (speed) f.speedGear = target; else f.powerGear = target;
    }

    // ------------------------------------------------------------ 자원 (04번 4·7장)
    public void spendStamina(Fighter f, double amount) {
        f.stamina = Math.max(0, f.stamina - amount);
        f.lastStaminaSpend = tick;
        if (f.stamina <= 0) exhaust(f);
    }

    private void exhaust(Fighter f) {
        f.exhausted = true;
        f.speedGear = 0;
        f.powerGear = 0;
    }

    private void resources(Fighter f) {
        Tuning t = Tuning.get();
        double dt = 1.0 / 20.0;
        boolean combat = f.stance != Fighter.Stance.SHEATHED;
        double upkeep = 0;
        if (combat) {
            upkeep = t.speedGearUpkeep[f.speedGear] * CombatRules.upkeepDiscount(f.eff(Stat.AGI))
                    + t.powerGearUpkeep[f.powerGear] * CombatRules.upkeepDiscount(f.eff(Stat.STR));
        }
        double regen = 0;
        if (tick - f.lastStaminaSpend >= t.staminaRegenPauseSeconds * 20) {
            regen = CombatRules.staminaRegen(f.eff(Stat.VIT));
            if (f.action != null && f.action.kind == Action.Kind.BLOCK) regen *= t.staminaBlockRegenMult;
        }
        double net = regen - upkeep;
        // 자동 하락: 3초 안에 바닥날 상황이면 유지비가 큰 기어부터 1단
        if (combat && net < 0 && f.stamina + net * t.autoDropHorizonSeconds <= 0 && (f.speedGear > 0 || f.powerGear > 0)) {
            double us = t.speedGearUpkeep[f.speedGear], up = t.powerGearUpkeep[f.powerGear];
            if (us >= up && f.speedGear > 0) { f.speedGear--; f.autoDropFlash = 20 | 0x100; }
            else if (f.powerGear > 0) { f.powerGear--; f.autoDropFlash = 20 | 0x200; }
        }
        f.stamina = Math.max(0, Math.min(f.d.maxStamina, f.stamina + net * dt));
        if (f.stamina <= 0 && combat && upkeep > 0) exhaust(f);
        if (f.exhausted && f.stamina >= t.exhaustRecoverAt) f.exhausted = false;
        if (f.god) { f.stamina = f.d.maxStamina; f.exhausted = false; }

        // 경직 자연 감소
        if (tick - f.lastStaggerAdd > t.staggerDecayDelaySeconds * 20) {
            f.stagger = Math.max(0, f.stagger - CombatRules.staggerDecay(f.eff(Stat.VIT)) * dt);
        }
        if (!f.engaged(tick)) f.stagger = 0;

        // 방어도: 마지막 피격 10초 뒤부터 초당 5%. 배고픔·목마름이면 정지
        boolean regenBlocked = f.d.hungry || f.d.thirsty;
        if (!regenBlocked && tick - f.lastHit >= t.defRegenDelaySeconds * 20) {
            f.def = Math.min(f.d.maxDef, f.def + f.d.maxDef * t.defRegenFractionPerSecond * dt);
        }
        // 체력: 비전투 시 초당 0.25
        if (!f.engaged(tick) && f.player.getHealth() > 0) {
            double hp = Math.min(f.d.maxHp, f.player.getHealth() + t.hpRegenPerSecond * dt);
            f.player.setHealth(hp);
        }
        // 인간 조건(10장): 목마름·피로가 천천히 변함
        if (!f.profile.conditionsLocked && tick % 1200 == 0) f.profile.thirst = Math.max(0, f.profile.thirst - 1);
        if (!f.profile.conditionsLocked && combat && tick % 1800 == 0) f.profile.fatigue = Math.min(100, f.profile.fatigue + 1);
    }

    public void syncMaxHealth(Fighter f) {
        AttributeInstance inst = f.player.getAttribute(Attribute.MAX_HEALTH);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) if (m.getKey().equals(healthKey)) inst.removeModifier(m);
        double add = f.d.maxHp - inst.getBaseValue();
        if (Math.abs(add) > 1e-6) inst.addModifier(new AttributeModifier(healthKey, add, AttributeModifier.Operation.ADD_NUMBER));
        if (f.player.getHealth() > f.d.maxHp) f.player.setHealth(f.d.maxHp);
    }

    /** 01번 4장·03번·04번 이동 속도 배율 */
    private void updateMovement(Fighter f) {
        Tuning t = Tuning.get();
        double m = 1;
        if (f.stance != Fighter.Stance.SHEATHED) {
            m = f.moveSpeedMult();
            if (f.exhausted) m *= t.exhaustedMoveMult;
            Action a = f.action;
            if (a != null) {
                switch (a.kind) {
                    case ATTACK -> m *= a.def.moveMult();
                    case BLOCK -> m *= a.fullBlock ? t.blockFullMoveMult : t.blockOneHandMoveMult;
                    case CRIT_STAGGER -> m *= t.criticalStaggerMoveMult;
                    case READY_GUARD -> m *= t.readyGuardMoveMult;
                    case KNOCKDOWN, GUARD_BREAK, PARRY_STUN, RECOIL, CHOGO_STANCE, TIP_RECOVERY, DEFLECT -> m = 0;
                    default -> {}
                }
            }
        }
        setMoveModifier(f.player, m);
        // 피드백 3: 속도 기어·민첩 점프 보너스(전투 모드에서만). 높이 +5%/속도 기어 1단 + 민첩 10 초과 0.5%/점, 최대 +25%
        double h = 0;
        if (f.stance != Fighter.Stance.SHEATHED) h = jumpHeightBonus(f.speedGear, f.eff(Stat.AGI));
        setJumpModifier(f, h);
    }

    /** 점프 높이 보너스(0.25 = +25%). 높이는 처음 속도의 제곱에 비례하므로 점프 힘에는 √(1+h)−1 을 곱한다 */
    public static double jumpHeightBonus(int speedGear, double agi) {
        Tuning t = Tuning.get();
        return Math.min(t.jumpHeightMax, t.jumpHeightPerSpeedGear * Math.max(0, speedGear) + t.jumpHeightPerAgi * Math.max(0, agi - 10));
    }

    private void setJumpModifier(Fighter f, double heightBonus) {
        if (Math.abs(f.jumpBonusApplied - heightBonus) < 1e-4) return;
        f.jumpBonusApplied = heightBonus;
        AttributeInstance inst = f.player.getAttribute(Attribute.JUMP_STRENGTH);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) if (m.getKey().equals(jumpKey)) inst.removeModifier(m);
        double strength = Math.sqrt(1 + heightBonus) - 1;
        if (strength > 1e-4) inst.addModifier(new AttributeModifier(jumpKey, strength, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private final Map<UUID, Double> lastMove = new HashMap<>();

    private void setMoveModifier(Player p, double mult) {
        Double prev = lastMove.get(p.getUniqueId());
        if (prev != null && Math.abs(prev - mult) < 1e-4) return;
        lastMove.put(p.getUniqueId(), mult);
        AttributeInstance inst = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) if (m.getKey().equals(moveKey)) inst.removeModifier(m);
        if (Math.abs(mult - 1) > 1e-4) inst.addModifier(new AttributeModifier(moveKey, mult - 1, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private void removeMoveModifier(Player p) {
        lastMove.remove(p.getUniqueId());
        AttributeInstance inst = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (inst == null) return;
        for (AttributeModifier m : new ArrayList<>(inst.getModifiers())) if (m.getKey().equals(moveKey)) inst.removeModifier(m);
    }

    // ------------------------------------------------------------ 퀵 아이템 (01번 3.1: 4로 사용, 경직 중에도)
    private void useQuickItem(Fighter f, int slot) {
        if (f.quickCooldown > 0) return;
        if (slot < 0 || slot >= f.player.getInventory().getSize()) return;
        ItemStack s = f.player.getInventory().getItem(slot);
        if (!Items.isConsumable(s)) return;
        double hp = Math.min(f.d.maxHp, f.player.getHealth() + Tuning.get().healingPotionHeal);
        f.player.setHealth(hp);
        s.setAmount(s.getAmount() - 1);
        f.player.getInventory().setItem(slot, s.getAmount() <= 0 ? null : s);
        f.quickCooldown = Tuning.get().quickItemCooldownTicks;
        Net.vanillaSound(f.player.getWorld(), f.feet().add(0, 1.5, 0), Sound.ENTITY_GENERIC_DRINK, 0.8f, 1.1f);
        Net.toast(f.player, "치유 물약 사용: 체력 +" + (int) Tuning.get().healingPotionHeal, 0);
    }

    // ------------------------------------------------------------ 스킬 (03번 5~9장)
    private void useSkill(Fighter f, int slot) {
        if (slot < 0 || slot >= f.profile.slots.length) return;
        String skill = f.profile.slots[slot];
        Action a = f.action;
        // 초고속 베기 자세 중 스킬 키를 한 번 더 → 기본형 즉시
        if (a != null && a.kind == Action.Kind.CHOGO_STANCE && Profile.CHOGOSOK.equals(skill) && a.chogoForm < 0) {
            boolean curveOk = f.d.controlRaw >= Tuning.get().chogosokCurveControl;
            startChogosok(f, curveOk ? f.profile.chogosokDefaultForm : 0);
            return;
        }
        if (skill == null || skill.isEmpty()) return;
        String fail = skillFailReason(f, skill);
        if (fail != null) {
            f.skillFailFlash.put(skill, 6);
            Net.toast(f.player, fail, 1);
            return;
        }
        Tuning t = Tuning.get();
        int lv = f.profile.skill(skill);
        switch (skill) {
            case Profile.CHOGOSOK -> {
                spendStamina(f, t.chogosokStamina * (1 - CombatRules.proficiencyBonus(CombatRules.proficiencyStage(f.profile.prof(skill)))));
                startCooldown(f, skill, t.chogosokCooldown[lv - 1]);
                Action st = new Action(Action.Kind.CHOGO_STANCE, "chogosok_stance", 9999);
                st.chogoWindow = CombatRules.chogosokWindowTicks(f.d.controlRaw);
                st.yaw = f.player.getLocation().getYaw();
                setAction(f, st);
                int lock = lockOnTarget(f);
                broadcastAction(f, st, lock);
            }
            case Profile.FORWARD_THRUST -> {
                spendStamina(f, t.forwardThrustStamina * (1 - CombatRules.proficiencyBonus(CombatRules.proficiencyStage(f.profile.prof(skill)))));
                startCooldown(f, skill, t.forwardThrustCooldown);
                AttackDef def = AttackDef.get("forward_thrust").withMult(t.forwardThrustDamage[lv - 1]);
                startAttackFree(f, def);
                broadcastAction(f, f.action, lockOnTarget(f));
            }
            case Profile.TIP_RECOVERY -> {
                spendStamina(f, t.tipRecoveryStamina[lv - 1]);
                startCooldown(f, skill, t.tipRecoveryCooldown);
                setAction(f, new Action(Action.Kind.TIP_RECOVERY, "tip_recovery", t.tipRecoveryTicks));
            }
            default -> {}
        }
    }

    private String skillFailReason(Fighter f, String skill) {
        if (Profile.SWORD_MASTERY.equals(skill)) return "지속 효과 스킬입니다";
        if (f.profile.job != JobClass.APPRENTICE_SWORDSMAN) return "견습검사만 쓸 수 있습니다";
        int lv = f.profile.skill(skill);
        if (lv <= 0) return "아직 배우지 않은 스킬입니다";
        if (f.stance != Fighter.Stance.DRAWN || !f.holdingSword()) return "검을 뽑아야 합니다";
        if (f.onCooldown(skill)) return "재사용 대기 중";
        Action a = f.action;
        if (a != null && (a.kind == Action.Kind.CRIT_STAGGER || a.kind == Action.Kind.KNOCKDOWN || a.kind == Action.Kind.GUARD_BREAK)) return "지금은 쓸 수 없습니다";
        Tuning t = Tuning.get();
        double cost = switch (skill) {
            case Profile.CHOGOSOK -> t.chogosokStamina;
            case Profile.FORWARD_THRUST -> t.forwardThrustStamina;
            case Profile.TIP_RECOVERY -> t.tipRecoveryStamina[lv - 1];
            default -> 0;
        };
        if (f.stamina < cost) return "스태미나 부족";
        if (Profile.TIP_RECOVERY.equals(skill)) {
            if (a == null || !a.isAttack() || !a.def.tipRecoverable()) return "가벼운 공격 직후에만 쓸 수 있습니다";
            if (a.t < MotionTrack.get(a.clip).activeEndTick()) return "가벼운 공격 직후에만 쓸 수 있습니다";
            return null;
        }
        if (!canInterruptForDefense(f) && !(a != null && a.kind == Action.Kind.CHOGO_STANCE)) return "지금은 쓸 수 없습니다";
        return null;
    }

    private void startCooldown(Fighter f, String skill, double seconds) {
        int ticks = (int) Math.round(seconds * 20);
        f.cooldown.put(skill, ticks);
        f.cooldownTotal.put(skill, ticks);
    }

    private void startChogosok(Fighter f, int form) {
        Action st = f.action;
        if (st == null || st.kind != Action.Kind.CHOGO_STANCE) return;
        st.chogoForm = form;
        int lv = Math.max(1, f.profile.skill(Profile.CHOGOSOK));
        Tuning t = Tuning.get();
        String id = switch (form) { case 1 -> "chogosok_curve_l"; case 2 -> "chogosok_curve_r"; default -> "chogosok_straight"; };
        double mult = t.chogosokDamage[lv - 1] * (form == 0 ? 1 : t.chogosokCurveDamageMult);
        AttackDef def = AttackDef.get(id).withMult(mult);
        startAttackFree(f, def);
        f.action.yaw = st.yaw;
        f.action.lungeDir = Frame.forward(st.yaw);
        broadcastAction(f, f.action, -1);
    }

    /** 스태미나는 이미 낸 스킬 공격 시작 */
    private void startAttackFree(Fighter f, AttackDef def) {
        MotionTrack tr = MotionTrack.get(def.clip());
        Action a = new Action(Action.Kind.ATTACK, def.clip(), tr.totalTicks());
        a.def = def;
        a.attackId = ++attackSeq;
        a.speed = f.actionSpeed();
        a.yaw = attackYaw(f);
        a.origin = f.feet();
        a.lungeDir = Frame.forward(a.yaw);
        a.startedInCrossWindow = f.crossCounterTicks > 0;
        double wob = CombatRules.wobbleDeg(f.eff(Stat.STR), f.eff(Stat.AGI), f.d.controlRaw);
        double[] wv = CombatRules.wobbleVector(a.attackId, wob);
        a.wobbleYaw = wv[0];
        a.wobblePitch = wv[1];
        f.lastEngage = tick;
        setAction(f, a);
        if (def.lungeDistance() > 0) sendLunge(f, a);
    }

    /** 01번 5장 스킬 순간 락온: 12블록·전방 60° 안 가장 가까운 적 */
    private int lockOnTarget(Fighter f) {
        Tuning t = Tuning.get();
        Vec3 me = f.feet();
        Vec3 fwd = Frame.forward(f.player.getLocation().getYaw());
        int best = -1;
        double bestD = Double.MAX_VALUE;
        for (Target tg : allTargets()) {
            if (!tg.alive()) continue;
            Vec3 d = tg.feet().sub(me).withY(0);
            double dist = d.length();
            if (dist > t.lockOnRange || dist < 1e-3) continue;
            double ang = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, d.normalize().dot(fwd)))));
            if (ang > t.lockOnHalfAngle) continue;
            if (dist < bestD) { bestD = dist; best = tg.entityId(); }
        }
        return best;
    }

    // ------------------------------------------------------------ 동작 설정·방송
    public void setAction(Fighter f, Action a) {
        f.action = a;
        if (a != null) a.startTick = tick;
        broadcastAction(f, a, -1);
    }

    public void broadcastAction(Fighter f, Action a, int lockOn) {
        Proto.Writer w = new Proto.Writer(Proto.S2C_ACTION).i(f.player.getEntityId());
        if (a == null) {
            w.s("").l(tick).f(1).f(0).f(0).f(0).f(0).f(0).f(0).bool(false).l(0).i(-1).f(0).b(0);
        } else {
            w.s(a.clip == null ? "" : a.clip).l(tick).f(a.speed).f(a.yaw).f(a.curveYaw).f(a.curvePitch).f(a.wobbleYaw).f(a.wobblePitch)
                    .f(a.t).bool(a.loop).l(a.attackId).i(lockOn).f(a.visYaw).b(a.kind.ordinal());
        }
        Net.near(f.player.getWorld(), f.feet(), w);
    }

    public void broadcastStance(Fighter f) {
        Net.near(f.player.getWorld(), f.feet(), new Proto.Writer(Proto.S2C_COMBAT_STANCE).i(f.player.getEntityId()).b(f.stance.ordinal()));
    }

    /** 새로 들어온 플레이어에게 주변 사람들의 자세·동작 */
    public void syncOthersTo(Player viewer) {
        for (Fighter o : fighters.values()) {
            if (o.player == viewer) continue;
            Net.send(viewer, new Proto.Writer(Proto.S2C_COMBAT_STANCE).i(o.player.getEntityId()).b(o.stance.ordinal()));
        }
    }

    // ------------------------------------------------------------ HUD 값 (05번 2장)
    private void sendSelf(Fighter f) {
        Player p = f.player;
        Proto.Writer w = new Proto.Writer(Proto.S2C_SELF);
        w.l(tick).f(p.getHealth()).f(f.d.maxHp).f(f.def).f(f.d.maxDef).f(f.stamina).f(f.d.maxStamina).f(f.stagger).f(f.d.staggerLimit);
        w.b(f.speedGear).b(f.powerGear).b(f.d.speedCap).b(f.d.powerCap).b(f.reserveSpeed).b(f.reservePower);
        w.i(f.autoDropFlash).b(f.gearFailShake).bool(f.exhausted).b(f.stance.ordinal());
        Action a = f.action;
        int crit = a != null && a.kind == Action.Kind.CRIT_STAGGER ? (int) Math.max(0, a.length - a.t) : 0;
        w.b(crit).b(f.crossCounterTicks).f(f.d.controlRaw).f(CombatRules.curveMaxDeg(f.d.controlRaw));
        boolean stance = a != null && a.kind == Action.Kind.CHOGO_STANCE && a.chogoForm < 0;
        w.bool(stance).b(stance ? a.chogoWindow : 0).b(stance ? CombatRules.chogosokWindowTicks(f.d.controlRaw) : 0)
                .bool(f.d.controlRaw >= Tuning.get().chogosokCurveControl).b(f.profile.chogosokDefaultForm);
        int n = 0;
        for (Map.Entry<String, Integer> e : f.cooldown.entrySet()) if (e.getValue() > 0) n++;
        w.b(n);
        for (Map.Entry<String, Integer> e : f.cooldown.entrySet()) {
            if (e.getValue() <= 0) continue;
            w.s(e.getKey()).i(e.getValue()).i(f.cooldownTotal.getOrDefault(e.getKey(), e.getValue()));
        }
        int tier = f.debugInsightMax ? 4 : f.d.insightTier;
        w.b(tier).f(f.debugInsightMax ? 0 : f.d.revealDelayTicks);
        w.bool(f.engaged(tick)).b(f.keyCardTicks > 0 ? 1 : 0).b(f.quickCooldown);
        int fails = 0;
        for (int v : f.skillFailFlash.values()) if (v > 0) fails++;
        w.b(fails);
        for (Map.Entry<String, Integer> e : f.skillFailFlash.entrySet()) if (e.getValue() > 0) w.s(e.getKey());
        w.i(a == null ? -1 : a.kind.ordinal()).l(a != null && a.isAttack() ? a.attackId : 0).bool(a != null && a.isAttack() && a.def.curveAllowed());
        Net.send(p, w);
    }

    // ------------------------------------------------------------ 성장
    public void addXp(Fighter f, int amount) {
        Profile pr = f.profile;
        pr.xp += amount;
        while (pr.level < Tuning.get().maxLevel && pr.xp >= CombatRules.xpToNext(pr.level)) {
            pr.xp -= CombatRules.xpToNext(pr.level);
            pr.level++;
            pr.statPoints += Tuning.get().statPointsPerLevel;
            pr.skillPoints += Tuning.get().skillPointsPerLevel;
            Net.toast(f.player, "레벨 " + pr.level + " 달성! 스탯 포인트 +5, 스킬 포인트 +1", 0);
        }
        pr.save(plugin, f.player);
    }

    /** 04번 9장 전직: 무직 → 견습검사. 전직 보상 스킬 포인트(레벨−1)는 한 번만 */
    public boolean changeClass(Fighter f, JobClass job) {
        Profile pr = f.profile;
        if (pr.job == job) return false;
        pr.job = job;
        if (job == JobClass.APPRENTICE_SWORDSMAN) {
            if (pr.skill(Profile.SWORD_MASTERY) == 0) pr.skillLevels.put(Profile.SWORD_MASTERY, 1);
            if (!pr.classSkillPointsGranted) {
                pr.skillPoints += pr.level - 1;
                pr.classSkillPointsGranted = true;
            }
        }
        pr.save(plugin, f.player);
        f.recompute();
        syncMaxHealth(f);
        return true;
    }

    public Collection<Fighter> all() { return fighters.values(); }

    public static Entity entityById(org.bukkit.World w, int id) {
        for (Entity e : w.getEntities()) if (e.getEntityId() == id) return e;
        return null;
    }

    public Location loc(Vec3 v, org.bukkit.World w) { return new Location(w, v.x(), v.y(), v.z()); }

    public static Vector vec(Vec3 v) { return new Vector(v.x(), v.y(), v.z()); }
}
