package com.isekai.combat.plugin.combat;

import com.isekai.combat.plugin.Items;
import com.isekai.combat.plugin.profile.Profile;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.Derived;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.entity.Player;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** 플레이어 한 명의 전투 실시간 상태(서버가 권한을 가짐) */
public final class Fighter {

    public enum Stance { SHEATHED, DRAWN, BARE }

    public record Input(byte kind, int a, int b, long tick) {}

    public final UUID id;
    public Player player;
    public Profile profile;
    public Derived d;

    public Stance stance = Stance.SHEATHED;
    public Action action;

    public double def, stamina, stagger;
    public int speedGear = 1, powerGear = 1;
    public int reserveSpeed = -1, reservePower = -1, reserveTicks;
    public int autoDropFlash, gearFailShake;
    public boolean exhausted;
    public long lastStaminaSpend = -1000, lastHit = -100000, lastEngage = -100000, lastStaggerAdd = -1000;

    public final Deque<Input> inputs = new ArrayDeque<>();
    public Input buffered;
    public int keys;
    public boolean blockHeld;
    /** 피드백 3: 막기를 누른 시각(서버 틱, 핑만큼 되감음) — 막기 타이밍 패링 판정용 */
    public long blockPressTick = -100000;
    /** 피드백 3: 클라이언트가 공격 입력과 함께 보낸 몸 방향(조준·락온) */
    public double aimYaw;
    public long aimTick = -100000;
    /** 점프 보너스 마지막 적용 값 */
    public double jumpBonusApplied = -1;

    public int crossCounterTicks, crossBackTicks;
    public int parryFollowTicks;
    public UUID parryFollowTarget;
    public long comboExpireTick = -1;
    public String comboNextDef;
    public final Map<String, Integer> cooldown = new LinkedHashMap<>();
    public final Map<String, Integer> cooldownTotal = new LinkedHashMap<>();
    public long lastRollEnd = -1000, lastDashEnd = -1000, dashReady = 0;
    public boolean airborne, airShiftQueued;
    public int consecutiveDowns;
    public long lastDownTick = -1000;
    public boolean god, debugInsightMax;
    public int quickCooldown;
    public long behindGolemSince = -1;
    public int lagSimMs;
    public boolean showDamageNumbers;
    public final Map<String, Integer> skillFailFlash = new LinkedHashMap<>();
    public Vec3 lastPos;
    public int keyCardTicks;

    public Fighter(Player player, Profile profile) {
        this.id = player.getUniqueId();
        this.player = player;
        this.profile = profile;
        recompute();
        def = d.maxDef;
        stamina = d.maxStamina;
    }

    public boolean holdingSword() { return Items.isSword(player.getInventory().getItemInMainHand()); }
    public boolean emptyHand() { return player.getInventory().getItemInMainHand().getType().isAir(); }
    public boolean inCombat() { return stance != Stance.SHEATHED || (action != null && action.kind == Action.Kind.SHEATHE); }

    public void recompute() {
        int food = player.getFoodLevel();
        CombatRules.Context c = new CombatRules.Context(profile.stats, profile.job,
                stance == Stance.DRAWN || holdingSword(), profile.skill(Profile.SWORD_MASTERY),
                profile.conditionsLocked ? 20 : food, profile.conditionsLocked ? 100 : profile.thirst, profile.conditionsLocked ? 0 : profile.fatigue);
        d = CombatRules.derive(c);
    }

    public double eff(Stat s) { return d.effective.get(s); }

    /** 04번 7장 행동 속도 */
    public double actionSpeed() {
        return Tuning.get().speedGearAction[speedGear] * d.actionAgiBonus;
    }

    public double moveSpeedMult() {
        return Tuning.get().speedGearMove[speedGear] * d.moveAgiBonus;
    }

    public boolean engaged(long now) {
        return now - Math.max(lastHit, lastEngage) < Tuning.get().engagedSeconds * 20;
    }

    /** 지금 자세(뼈대) — 피격 상자·막는 면 계산용 */
    public RigPose pose() {
        MotionTrack tr = null;
        double t = 0;
        if (action != null && action.clip != null) {
            tr = MotionTrack.get(action.clip);
            t = action.loop && tr != null ? action.t % tr.totalTicks() : action.t;
        } else if (stance == Stance.DRAWN) {
            tr = MotionTrack.get("idle_chudan");
        } else if (stance == Stance.BARE) {
            tr = MotionTrack.get("bare_guard");
        }
        if (tr == null) return null;
        if (action != null && action.isAttack()) return tr.pose(t, action.curveYaw, action.curvePitch, action.wobbleYaw, action.wobblePitch);
        return tr.pose(t, 0, 0, 0, 0);
    }

    public Vec3 feet() {
        return new Vec3(player.getLocation().getX(), player.getLocation().getY(), player.getLocation().getZ());
    }

    public double yaw() {
        if (action != null && (action.isAttack() || action.kind == Action.Kind.CHOGO_STANCE)) return action.yaw;
        return player.getLocation().getYaw();
    }

    public boolean onCooldown(String skill) { return cooldown.getOrDefault(skill, 0) > 0; }
}
