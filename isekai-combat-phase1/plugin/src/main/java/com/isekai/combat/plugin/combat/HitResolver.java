package com.isekai.combat.plugin.combat;

import com.isekai.combat.plugin.Net;
import com.isekai.combat.plugin.profile.Profile;
import com.isekai.combat.shared.collide.Geometry;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.BladeSample;
import com.isekai.combat.shared.motion.BladeSample.BladeZone;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.protocol.Proto;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import org.bukkit.World;

import java.util.List;
import java.util.Locale;

/**
 * 02번 7.1 접촉 뒤 처리: ① 칼날끼리(패링·받아넘기기) ② 막는 면 ③ 몸(부위·급소) ④ 피해 계산 ⑤ 방어도→체력 ⑥ 경직 ⑦ 피드백.
 */
public final class HitResolver {

    /** 플레이어 공격을 받는 쪽(허수아비·골렘) */
    public interface Receiver {
        record Outcome(String result, boolean metal, boolean dummy, boolean shellBroken) {}
        Outcome takePlayerHit(Fighter f, Action a, Target.TBox box, double damage, double staggerMult, boolean bare, Vec3 point, String breakdown);
        void pauseForHitstop(int ticks);
    }

    /** 플레이어를 공격하는 쪽 */
    public interface Striker {
        String korean();
        World world();
        Vec3 feet();
        double yaw();
        int attackGrade();
        boolean isBoss();
        /** 0 동힘, 1 우세, 2 받아넘김 */
        void onParried(Fighter by, int kind);
        String patternKorean();
    }

    private final CombatSystem cs;

    public HitResolver(CombatSystem cs) {
        this.cs = cs;
    }

    // ================================================================ 플레이어 → 대상
    public void onPlayerContact(Fighter f, Action a, Sweeper.Contact c) {
        World w = f.player.getWorld();
        switch (c.type()) {
            case WALL -> {
                // 02번 7장 4항: 벽에 걸림 → 공격 즉시 종료, 불꽃·금속음, 회복 +4틱
                MotionTrack tr = MotionTrack.get(a.clip);
                a.ended = true;
                a.t = Math.max(a.t, tr.activeEndTick());
                a.extraRecovery += Tuning.get().wallHitExtraRecoveryTicks;
                Net.fx(w, Proto.FX_WALL_SPARK, c.point(), Frame.forward(a.yaw), 1);
                Net.sound(w, c.point(), "golem_armor_scrape", 0.7f, 1.6f);
                cs.log.add(false, String.format(Locale.ROOT, "%s · %s → 벽에 걸림 (공격 중단, 회복 +%d틱)", f.player.getName(), a.def.korean(), Tuning.get().wallHitExtraRecoveryTicks));
                cs.broadcastAction(f, a, -1);
            }
            case CLASH -> clashFromSweep(f, a, c);
            case BLOCK -> {
                double dmg = rawDamage(f, a, c.zone(), null, false);
                Net.fx(w, Proto.FX_SPARK, c.point(), Frame.forward(a.yaw), 0.6);
                Net.sound(w, c.point(), "guard_block", 0.9f, 1.0f);
                hitstop(f, a, c.target(), hitstopFor(a, false));
                cs.log.add(false, String.format(Locale.ROOT, "%s · %s → %s 막는 면 [%s] 감쇄 전 피해 %.2f",
                        f.player.getName(), a.def.korean(), c.target().korean(), c.zone().koreanLabel(), dmg));
                if (cs.plugin.debug().wantsContact(f)) cs.plugin.debug().contact(f, c.point(), "막는 면 / " + c.zone().koreanLabel());
            }
            case BODY -> bodyHit(f, a, c);
        }
    }

    /** 04번 5.1 피해 = 무기 기본 × 동작 × 칼날 구역 × 힘 기어 × 힘 × 민첩 × (크로스) × (급소) × (참격 일섬) × 숙련 */
    public double rawDamage(Fighter f, Action a, BladeZone zone, HurtboxRig.Hurtbox box, boolean cross) {
        return breakdown(f, a, zone, box, cross).damage;
    }

    public static final class Breakdown {
        public double damage, zoneMult, gearMult, weakMult = 1, crossMult = 1, flashMult = 1, profMult = 1;
        public String text;
    }

    public Breakdown breakdown(Fighter f, Action a, BladeZone zone, HurtboxRig.Hurtbox box, boolean cross) {
        Tuning t = Tuning.get();
        Breakdown b = new Breakdown();
        boolean bare = a.def.bare();
        double base = bare ? t.barehandBaseDamage : t.swordBaseDamage;
        b.zoneMult = bare ? 1.0 : a.def.thrustTipOnly() ? zone.thrustDamageMult() : zone.slashDamageMult();
        b.gearMult = t.powerGearMult[f.powerGear];
        double str = CombatRules.strMult(f.eff(Stat.STR)), agi = CombatRules.agiMult(f.eff(Stat.AGI));
        if (cross) b.crossMult = t.crossCounterMult;
        if (box != null && box.weak()) b.weakMult = CombatRules.weakMult(f.eff(Stat.DEX));
        if (box != null && !bare && f.profile.job == JobClass.APPRENTICE_SWORDSMAN
                && (box.region() == HurtboxRig.Region.TORSO || box.region() == HurtboxRig.Region.HEAD || box.region() == HurtboxRig.Region.CORE)) {
            b.flashMult = t.slashFlashMult;
        }
        String prof = a.def.skillId() == null ? Profile.SWORDSMANSHIP : a.def.skillId();
        b.profMult = 1 + CombatRules.proficiencyBonus(CombatRules.proficiencyStage(f.profile.prof(prof)));
        b.damage = CombatRules.damage(base, a.def.motionMult(), b.zoneMult, b.gearMult, f.eff(Stat.STR), f.eff(Stat.AGI),
                b.crossMult, b.weakMult, b.flashMult, b.profMult);
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%s %.2f배 · 힘 기어 %d단 ×%.2f", bare ? "맨손" : zone.koreanLabel(), b.zoneMult, f.powerGear, b.gearMult));
        if (b.weakMult != 1) sb.append(String.format(Locale.ROOT, " · 급소 ×%.2f", b.weakMult));
        if (b.crossMult != 1) sb.append(String.format(Locale.ROOT, " · 크로스 ×%.2f", b.crossMult));
        if (b.flashMult != 1) sb.append(" · 참격 일섬 ×1.10");
        if (b.profMult != 1) sb.append(String.format(Locale.ROOT, " · 숙련 ×%.2f", b.profMult));
        b.text = sb.toString();
        return b;
    }

    private void bodyHit(Fighter f, Action a, Sweeper.Contact c) {
        Target tg = c.target();
        if (!(tg instanceof Receiver rec)) return;
        boolean cross = a.startedInCrossWindow;
        HurtboxRig.Hurtbox box = c.box().box();
        Breakdown b = breakdown(f, a, c.zone(), box, cross);
        double staggerMult = cross ? 2.0 : 1.0;
        if (f.parryFollowTicks > 0 && tg.uuid().equals(f.parryFollowTarget)) staggerMult *= 1 + Tuning.get().parryFollowupStaggerBonus;
        a.anyHit = true;
        Receiver.Outcome out = rec.takePlayerHit(f, a, c.box(), b.damage, staggerMult, a.def.bare(), c.point(), b.text);
        int hs = hitstopFor(a, cross);
        hitstop(f, a, tg, hs);
        World w = f.player.getWorld();
        Vec3 dir = Frame.forward(a.yaw);
        boolean heavy = a.def.heavy() || cross || hs >= 5;
        // 피드백 3 타격감: 맞은 지점 섬광 + 불꽃/피, 소리 겹치기(베는 소리 + 묵직한 타격음, 무거우면 한 겹 더)
        Net.fx(w, Proto.FX_HIT_FLASH, c.point(), dir, heavy ? 1.5 : 1.0);
        if (out.metal()) {
            Net.fx(w, Proto.FX_SPARK, c.point(), dir, heavy ? 1.6 : 1);
            Net.sound(w, c.point(), "golem_armor_scrape", 1f, 1f);
            Net.sound(w, c.point(), "parry_strong", 0.55f, 1.35f);
            if (heavy) Net.sound(w, c.point(), "guard_break", 0.7f, 1.2f);
        } else {
            Net.fx(w, Proto.FX_BLOOD, c.point(), dir, heavy ? 1.5 : 1);
            Net.sound(w, c.point(), "flesh_cut", 1f, 1f);
            Net.sound(w, c.point(), "parry_glance", 0.45f, 0.65f);
            if (heavy) Net.sound(w, c.point(), "golem_armor_break", 0.55f, 1.4f);
        }
        if (heavy) Net.sound(w, c.point(), "ground_shockwave", 0.35f, 1.7f);
        // 맞은 대상 밀림(허수아비. 골렘은 화면에서 움찔만)
        if (a.def.pushOnHit() <= 0) cs.plugin.dummies().push(tg, dir.scale(heavy ? Tuning.get().hitKnockHeavy : Tuning.get().hitKnockLight));
        if (cross) {
            Net.fx(w, Proto.FX_CROSS, c.point(), dir, 1);
            Net.sound(w, c.point(), "cross_counter", 1f, 1f);
        }
        if (a.def.pushOnHit() > 0) cs.plugin.dummies().push(tg, Frame.forward(a.yaw).scale(a.def.pushOnHit()));
        // 숙련(04번 9.1): 적 +1, 허수아비 +0.25(150에서 멈춤)
        String prof = a.def.skillId() == null ? Profile.SWORDSMANSHIP : a.def.skillId();
        double cur = f.profile.prof(prof);
        if (out.dummy()) {
            if (cur < Tuning.get().dummyProficiencyCap) f.profile.proficiency.put(prof, Math.min(Tuning.get().dummyProficiencyCap, cur + Tuning.get().dummyProficiency));
        } else {
            f.profile.proficiency.put(prof, cur + 1);
        }
        String region = box.koreanLabel();
        cs.log.add(false, String.format(Locale.ROOT, "%s · %s → %s [%s | %s] = 피해 %.2f → %s",
                f.player.getName(), a.def.korean(), tg.korean(), region, b.text, b.damage, out.result()));
        cs.plugin.debug().contact(f, c.point(), String.format(Locale.ROOT, "%s / %s / %.2f배", region,
                a.def.bare() ? "맨손" : c.zone().koreanLabel(), b.zoneMult));
        if (f.showDamageNumbers) {
            int color = cross ? 2 : box.weak() ? 1 : 0;
            Net.send(f.player, new Proto.Writer(Proto.S2C_DAMAGE_NUMBER).v(c.point()).f(b.damage).b(color));
        }
        f.lastEngage = cs.tick;
    }

    /** 피드백 3: 히트스톱 길이 = 동작 무게(배율)에 비례 3~6틱. 1.0배 4틱, 1.25배 5틱, 1.6배 이상·크로스 6틱 */
    public static int hitstopFor(Action a, boolean cross) {
        Tuning t = Tuning.get();
        if (cross) return t.hitstopMax;
        double m = a.def.motionMult();
        int v = (int) Math.round(t.hitstopLight + (m - 1.0) * 3.4);
        if (a.def.heavy()) v = Math.max(v, t.hitstopHeavy);
        return Math.max(t.hitstopMin, Math.min(t.hitstopMax, v));
    }

    private void hitstop(Fighter f, Action a, Target tg, int ticks) {
        a.hitstop = Math.max(a.hitstop, ticks);
        Net.near(f.player.getWorld(), f.feet(), new Proto.Writer(Proto.S2C_HITSTOP).i(f.player.getEntityId()).b(ticks));
        if (tg instanceof Receiver r) r.pauseForHitstop(ticks);
        if (tg != null) Net.near(f.player.getWorld(), f.feet(), new Proto.Writer(Proto.S2C_HITSTOP).i(tg.entityId()).b(ticks));
    }

    // ================================================================ 칼날 접촉 (03번 4장)
    private void clashFromSweep(Fighter f, Action a, Sweeper.Contact c) {
        Target tg = c.target();
        GolemDefs.Window win = tg.activeWindow();
        if (!(tg instanceof Striker st) || win == null) return;
        double sinceActive = c.animT() - MotionTrack.get(a.clip).activeStartTick();
        resolveClash(f, a, st, win, c.zone(), sinceActive, c.point(), tg);
    }

    /**
     * 내 공격 칼날 ↔ 상대 무기. 반환: true면 상대 공격이 끝남(상대 쪽 판정 중지)
     */
    public boolean resolveClash(Fighter f, Action a, Striker st, GolemDefs.Window win, BladeZone zone, double sinceActive, Vec3 point, Target asTarget) {
        Tuning t = Tuning.get();
        World w = f.player.getWorld();
        if (a.def.bare()) {
            // 02번 4.7: 맨손은 패링 불가. 주먹이 칼날·주먹과 먼저 닿으면 그 팔에 맞은 것으로 처리
            a.ended = true;
            bodyDamageFromEnemy(f, st, win, win.damage(), 0.70, "팔(맨손으로 무기를 쳐냄)", point, false);
            return false;
        }
        double p = CombatRules.parryPower(a.def.motionMult(), f.powerGear, f.eff(Stat.STR), zone.parryContactCoef());
        double r = p / win.q();
        boolean back = (f.keys & Proto.KEY_BACK) != 0;
        String strength = zone == BladeZone.MIDDLE ? "parry_strong" : zone == BladeZone.TIP ? "parry_glance" : "parry_normal";
        String detail = String.format(Locale.ROOT, "P %.2f / Q %.2f = r %.2f (%s)", p, win.q(), r, zone.koreanLabel());
        if (r < t.parryEqualLow && back && win.deflectable()) {
            boolean timing = sinceActive < t.deflectWindowTicks;
            boolean zoneOk = zone != BladeZone.TIP;
            if (timing && zoneOk) {
                // 받아넘기기 성공
                Action d = new Action(Action.Kind.DEFLECT, "deflect", 4);
                cs.setAction(f, d);
                f.crossCounterTicks = t.crossCounterWindowTicks;
                f.crossBackTicks = 0;
                st.onParried(f, 2);
                Net.fx(w, Proto.FX_PARRY, point, Vec3.UP, 0.7);
                Net.sound(w, point, "parry_normal", 1f, 1.2f);
                Net.toast(f.player, "받아넘김", 2);
                cs.log.add(false, String.format(Locale.ROOT, "%s · %s ↔ %s %s → 받아넘기기 성공 (%s, 유효 %d틱째)",
                        f.player.getName(), a.def.korean(), st.korean(), st.patternKorean(), detail, (int) sinceActive + 1));
                return true;
            }
        }
        if (r >= t.parryEqualLow && r <= t.parryEqualHigh) {
            a.ended = true;
            Action s = new Action(Action.Kind.PARRY_STUN, "parry_stun", 6);
            cs.setAction(f, s);
            st.onParried(f, 0);
            Net.fx(w, Proto.FX_PARRY, point, Vec3.UP, 1.2);
            Net.sound(w, point, strength, 1f, 1f);
            Net.toast(f.player, "동힘", 2);
            f.parryFollowTicks = t.parryFollowupTicks;
            f.parryFollowTarget = asTarget == null ? null : asTarget.uuid();
            cs.log.add(false, String.format(Locale.ROOT, "%s · %s ↔ %s %s → 동힘 패링 (%s)", f.player.getName(), a.def.korean(), st.korean(), st.patternKorean(), detail));
            return true;
        }
        if (r > t.parryEqualHigh) {
            st.onParried(f, 1);
            Net.fx(w, Proto.FX_PARRY, point, Vec3.UP, 1.0);
            Net.sound(w, point, strength, 1f, 0.9f);
            Net.toast(f.player, "우세", 2);
            f.parryFollowTicks = t.parryFollowupTicks;
            f.parryFollowTarget = asTarget == null ? null : asTarget.uuid();
            cs.log.add(false, String.format(Locale.ROOT, "%s · %s ↔ %s %s → 우세 패링, 칼은 계속 진행 (%s)", f.player.getName(), a.def.korean(), st.korean(), st.patternKorean(), detail));
            return true;
        }
        // 열세(받아넘기기 실패 포함): 내 공격 종료, 피해 ×0.55, 1.6블록 밀림
        a.ended = true;
        cs.setAction(f, new Action(Action.Kind.RECOIL, "recoil", 10));
        Net.sound(w, point, strength, 1f, 0.8f);
        Net.toast(f.player, "밀림", 2);
        push(f, st.feet(), t.parryInferiorPush);
        cs.log.add(false, String.format(Locale.ROOT, "%s · %s ↔ %s %s → 열세(밀림) %s (%s)", f.player.getName(), a.def.korean(), st.korean(), st.patternKorean(),
                back ? "받아넘기기 실패" : "", detail));
        bodyDamageFromEnemy(f, st, win, win.damage() * t.parryInferiorDamageMult, 1.0, "칼으로 받음(열세)", point, false);
        return false;
    }

    // ================================================================ 상대 → 플레이어
    public enum StrikeResult { NONE, CLASH_ENDED, BLOCKED, HIT, DODGED }

    /**
     * 적 공격 부피(이번 샘플)와 플레이어 한 명. 순서: 내 칼날(공격 중) / 준비 가드 칼날 → 막는 면 → 몸.
     */
    public StrikeResult strike(Striker st, GolemDefs.Window win, Fighter f, List<GolemDefs.Capsule> shapes, boolean areaHit) {
        // 무적(god)이어도 막기·패링 판정은 함(피해만 applyToPlayer 에서 0). 훈련장에서 패링 연습이 되게(피드백 3)
        if (f.player.isDead()) return StrikeResult.NONE;
        Action a = f.action;
        if (a != null && a.kind == Action.Kind.KNOCKDOWN && a.invulnerableRise && a.stage <= 3) return StrikeResult.NONE;
        RigPose pose = f.pose();
        Vec3 feet = f.feet();
        double yaw = f.yaw();
        if (areaHit) {
            if (cs.rollInvulnerable(f)) { nearMiss(f, st); return StrikeResult.DODGED; }
            if (win.blockable() && a != null && a.kind == Action.Kind.BLOCK && facing(f, st.feet())) {
                block(f, st, win, feet.add(0, 0.5, 0), false);
                return StrikeResult.BLOCKED;
            }
            List<HurtboxRig.Hurtbox> boxes = HurtboxRig.humanoid(pose, feet, yaw);
            HurtboxRig.Hurtbox leg = boxes.stream().filter(b -> b.region() == HurtboxRig.Region.LEG).findFirst().orElse(boxes.get(0));
            bodyDamageFromEnemy(f, st, win, win.damage(), leg.partCoef(), leg.koreanLabel(), feet, true);
            return StrikeResult.HIT;
        }
        // 0) 피드백 3: 막기 타이밍 패링 — 막기를 누른 지 guardParryWindowTicks(10틱=0.5초) 안에 적 공격이 닿으면 완벽 패링
        if (win.parryable() && guardParryTiming(f) && facing(f, st.feet(), 0.0)) {
            Vec3 at = weaponReaches(f, pose, feet, yaw, shapes);
            if (at != null) { guardParry(f, st, win, at); return StrikeResult.CLASH_ENDED; }
        }
        // 1) 칼날끼리
        if (win.parryable() && a != null) {
            Sweeper.Weapon mine = null;
            boolean readyGuard = a.kind == Action.Kind.READY_GUARD;
            double sinceActive = 99;
            if (a.isAttack() && !a.ended) {
                MotionTrack tr = MotionTrack.get(a.clip);
                if (a.t >= tr.activeStartTick() && a.t <= tr.activeEndTick() + 0.5) {
                    mine = Sweeper.weaponAt(a, a.t, cs.attackFeet(f, a, a.t), a.yaw);
                    sinceActive = a.t - tr.activeStartTick();
                }
            } else if (readyGuard && pose != null) {
                BladeSample b = MotionTrack.get("ready_guard").bladeFromPose(pose, 0);
                mine = new Sweeper.Weapon(Frame.toWorld(feet, yaw, b.hiltPos()), Frame.toWorld(feet, yaw, b.tipPos()), Tuning.get().bladeCapsuleRadius);
            }
            if (mine != null) {
                for (GolemDefs.Capsule c : shapes) {
                    if (!c.weapon()) continue;
                    Geometry.SegHit h = Geometry.segmentSegment(mine.a(), mine.b(), c.a(), c.b());
                    if (h.distance() <= mine.r() + c.r()) {
                        BladeZone zone = BladeZone.fromRatio(h.u());
                        Vec3 pt = Vec3.lerp(h.pointOnSeg(), h.pointOnOther(), 0.5);
                        if (readyGuard) return readyGuardParry(f, st, win, zone, pt) ? StrikeResult.CLASH_ENDED : StrikeResult.HIT;
                        boolean ended = resolveClash(f, a, st, win, zone, sinceActive, pt, null);
                        return ended ? StrikeResult.CLASH_ENDED : StrikeResult.HIT;
                    }
                }
            }
        }
        // 2) 막는 면
        if (a != null && a.kind == Action.Kind.BLOCK && win.blockable() && pose != null) {
            boolean full = a.fullBlock;
            if (f.stance == Fighter.Stance.BARE) {
                for (HurtboxRig.Hurtbox hb : HurtboxRig.humanoid(pose, feet, yaw)) {
                    if (hb.region() != HurtboxRig.Region.ARM || !hb.id().contains("LOWER")) continue;
                    for (GolemDefs.Capsule c : shapes) {
                        if (Geometry.segmentObb(c.a(), c.b(), hb.obb(), c.r()).distance() <= 0) {
                            block(f, st, win, hb.obb().center(), c.weapon() && "칼날".equals(c.label()));
                            return StrikeResult.BLOCKED;
                        }
                    }
                }
            } else {
                BladeSample b = MotionTrack.get(a.clip).bladeFromPose(pose, 0);
                Vec3 h0 = Frame.toWorld(feet, yaw, b.hiltPos()), t0 = Frame.toWorld(feet, yaw, b.tipPos());
                double rad = full ? Tuning.get().fullBladeRadius : Tuning.get().oneHandBladeRadius;
                Vec3 dir = t0.sub(h0).normalize();
                Vec3 guardAxis = Frame.toWorldDir(yaw, new Vec3(1, 0, 0)).cross(dir).normalize();
                Vec3 g0 = h0.add(guardAxis.scale(0.12)), g1 = h0.sub(guardAxis.scale(0.12));
                for (GolemDefs.Capsule c : shapes) {
                    Geometry.SegHit hb = Geometry.segmentSegment(h0, t0, c.a(), c.b());
                    Geometry.SegHit hg = Geometry.segmentSegment(g0, g1, c.a(), c.b());
                    if (hb.distance() <= rad + c.r() || hg.distance() <= 0.03 + c.r()) {
                        boolean baseZone = hg.distance() <= 0.03 + c.r() || BladeZone.fromRatio(hb.u()) == BladeZone.BASE;
                        block(f, st, win, hb.pointOnSeg(), baseZone);
                        return StrikeResult.BLOCKED;
                    }
                }
            }
        }
        // 3) 몸
        List<HurtboxRig.Hurtbox> boxes = HurtboxRig.humanoid(pose, feet, yaw);
        for (HurtboxRig.Hurtbox hb : boxes) {
            for (GolemDefs.Capsule c : shapes) {
                Geometry.SegHit h = Geometry.segmentObb(c.a(), c.b(), hb.obb(), c.r());
                if (h.distance() <= 0) {
                    if (cs.rollInvulnerable(f)) { nearMiss(f, st); return StrikeResult.DODGED; }
                    bodyDamageFromEnemy(f, st, win, win.damage(), hb.partCoef(), hb.koreanLabel(), h.pointOnOther(), true);
                    return StrikeResult.HIT;
                }
            }
        }
        return StrikeResult.NONE;
    }

    private boolean facing(Fighter f, Vec3 from) { return facing(f, from, 0.5); }

    private boolean facing(Fighter f, Vec3 from, double minDot) {
        Vec3 d = from.sub(f.feet()).withY(0).normalize();
        return d.dot(Frame.forward(f.player.getLocation().getYaw())) > minDot;
    }

    /** 막기를 막 눌렀나(핑 보정 포함) + 지금 막을 수 있는 상태인가 */
    boolean guardParryTiming(Fighter f) {
        if (f.stance == Fighter.Stance.SHEATHED || !f.blockHeld) return false;
        long since = cs.tick - f.blockPressTick;
        if (since < 0 || since > Tuning.get().guardParryWindowTicks) return false;
        Action a = f.action;
        return a == null || a.kind == Action.Kind.BLOCK || cs.canInterruptForDefense(f);
    }

    /** 적 공격 부피가 내 몸 또는 막는 칼(넉넉히)에 닿는 지점. 안 닿으면 null */
    private Vec3 weaponReaches(Fighter f, RigPose pose, Vec3 feet, double yaw, List<GolemDefs.Capsule> shapes) {
        for (HurtboxRig.Hurtbox hb : HurtboxRig.humanoid(pose, feet, yaw)) {
            for (GolemDefs.Capsule c : shapes) {
                Geometry.SegHit h = Geometry.segmentObb(c.a(), c.b(), hb.obb(), c.r() + 0.15);
                if (h.distance() <= 0) return h.pointOnOther();
            }
        }
        return null;
    }

    /** 완벽 패링: 피해 없음, 상대 공격 끝 + 휘청(누른 지 4틱 안이면 우세), 양쪽 짧은 히트스톱 */
    private void guardParry(Fighter f, Striker st, GolemDefs.Window win, Vec3 at) {
        Tuning t = Tuning.get();
        long since = cs.tick - f.blockPressTick;
        boolean precise = since <= 4;
        st.onParried(f, precise ? 1 : 0);
        World w = f.player.getWorld();
        Net.fx(w, Proto.FX_PARRY, at, Vec3.UP, 1.4);
        Net.fx(w, Proto.FX_HIT_FLASH, at, Vec3.UP, 1.2);
        Net.sound(w, at, "parry_strong", 1f, 1.0f);
        Net.sound(w, at, "parry_normal", 0.7f, 1.3f);
        Net.toast(f.player, precise ? "패링! (정확)" : "패링!", 2);
        f.parryFollowTicks = t.parryFollowupTicks;
        f.parryFollowTarget = null;
        if (f.stance == Fighter.Stance.DRAWN) f.crossCounterTicks = Math.max(f.crossCounterTicks, t.crossCounterWindowTicks);
        f.lastEngage = cs.tick;
        Net.near(w, f.feet(), new Proto.Writer(Proto.S2C_HITSTOP).i(f.player.getEntityId()).b(4));
        cs.log.add(true, String.format(Locale.ROOT, "%s · %s → %s 막기 타이밍 패링 성공 (막기 누른 뒤 %d틱 / 창 %d틱%s)",
                st.korean(), st.patternKorean(), f.player.getName(), since, t.guardParryWindowTicks, precise ? ", 정확 → 우세" : ""));
    }

    /** 03번 9장 준비 가드: 칼날에 닿으면 자동 패링. P = 베기 1타 기준 × (1 + (통제력−10)×0.01) */
    private boolean readyGuardParry(Fighter f, Striker st, GolemDefs.Window win, BladeZone zone, Vec3 pt) {
        Tuning t = Tuning.get();
        double p = CombatRules.parryPower(1.0, f.powerGear, f.eff(Stat.STR), zone.parryContactCoef()) * (1 + (f.d.controlRaw - 10) * 0.01);
        double r = p / win.q();
        World w = f.player.getWorld();
        String detail = String.format(Locale.ROOT, "준비 가드 P %.2f / Q %.2f = r %.2f", p, win.q(), r);
        if (r >= t.parryEqualLow) {
            boolean dom = r > t.parryEqualHigh;
            st.onParried(f, dom ? 1 : 0);
            if (!dom) cs.setAction(f, new Action(Action.Kind.PARRY_STUN, "parry_stun", 6));
            Net.fx(w, Proto.FX_PARRY, pt, Vec3.UP, 1);
            Net.sound(w, pt, "parry_strong", 1f, 1f);
            Net.toast(f.player, dom ? "우세" : "동힘", 2);
            cs.log.add(false, String.format(Locale.ROOT, "%s · 검끝 회수 준비 가드 ↔ %s %s → %s (%s)", f.player.getName(), st.korean(), st.patternKorean(), dom ? "우세 패링" : "동힘 패링", detail));
            return true;
        }
        cs.setAction(f, new Action(Action.Kind.RECOIL, "recoil", 10));
        push(f, st.feet(), t.parryInferiorPush);
        Net.toast(f.player, "밀림", 2);
        cs.log.add(false, String.format(Locale.ROOT, "%s · 준비 가드 ↔ %s → 열세 (%s)", f.player.getName(), st.patternKorean(), detail));
        bodyDamageFromEnemy(f, st, win, win.damage() * t.parryInferiorDamageMult, 1.0, "칼으로 받음(열세)", pt, false);
        return false;
    }

    /** 03번 3.2~3.3 막기 */
    private void block(Fighter f, Striker st, GolemDefs.Window win, Vec3 point, boolean baseZoneOrBlade) {
        Tuning t = Tuning.get();
        Action a = f.action;
        boolean bare = f.stance == Fighter.Stance.BARE;
        boolean full = a != null && a.fullBlock && !bare;
        double raw = win.damage();
        double str = f.eff(Stat.STR);
        double red, cost, stagger;
        if (bare) {
            red = CombatRules.armBlockReduction(str, baseZoneOrBlade);
            cost = raw * t.armBlockCostMult;
            stagger = raw * t.armBlockStaggerMult;
        } else {
            red = CombatRules.blockReduction(full, str, baseZoneOrBlade);
            cost = CombatRules.blockStaminaCost(full, raw, str);
            stagger = full ? 0 : raw * t.oneHandStaggerMult;
        }
        World w = f.player.getWorld();
        boolean broken = f.stamina < cost;
        double dmg;
        if (broken) {
            double ratio = cost <= 0 ? 0 : f.stamina / cost;
            dmg = raw * (1 - red * ratio);
            f.stamina = 0;
            cs.spendStamina(f, 0);
            Net.sound(w, point, "guard_break", 1f, 1f);
            Net.fx(w, Proto.FX_SPARK, point, Vec3.UP, 1.5);
            cs.log.add(true, String.format(Locale.ROOT, "%s · %s → %s 막기 붕괴! 감쇄 %.0f%%×%.2f, 피해 %.2f", st.korean(), st.patternKorean(), f.player.getName(), red * 100, ratio, dmg));
            applyToPlayer(f, dmg, 1.0, 0, true, point, st);
            push(f, st.feet(), 2.0);
            cs.setAction(f, new Action(Action.Kind.GUARD_BREAK, "guard_break", 6));
            return;
        }
        f.stamina -= cost;
        f.lastStaminaSpend = cs.tick;
        dmg = raw * (1 - red);
        Net.sound(w, point, "guard_block", 1f, 1f);
        Net.fx(w, Proto.FX_SPARK, point, Vec3.UP, 0.8);
        double power = CombatRules.blockPower(str, f.powerGear, full);
        double pushDist = 0;
        if (win.impulse() > power) {
            pushDist = Math.min(t.blockPushMax, (win.impulse() - power) * t.blockPushPerImpulse);
            push(f, st.feet(), pushDist);
            Action gp = new Action(Action.Kind.GUARD_PUSH, a == null ? "guard_push" : a.clip, 8);
            gp.fullBlock = full;
            cs.setAction(f, gp);
        }
        cs.log.add(true, String.format(Locale.ROOT, "%s · %s → %s %s [감쇄 %.0f%%, 스태미나 −%.1f, 막는 힘 %.1f / 충격량 %.0f → 밀림 %.2f] 피해 %.2f",
                st.korean(), st.patternKorean(), f.player.getName(), bare ? "팔 막기" : full ? "전신 막기" : "한손 막기", red * 100, cost, power, win.impulse(), pushDist, dmg));
        applyToPlayer(f, dmg, 1.0, stagger, false, point, st);
    }

    private void nearMiss(Fighter f, Striker st) {
        // 03번 2.2 아슬아슬 회피 → 크로스 카운터 창 + 칼끝 금빛 섬광
        if (f.crossCounterTicks <= 0) {
            f.crossCounterTicks = Tuning.get().crossCounterWindowTicks;
            f.crossBackTicks = 0;
            Net.fx(f.player.getWorld(), Proto.FX_GOLD_FLASH, f.feet().add(0, 1.2, 0), Vec3.UP, 1);
            Net.sound(f.player.getWorld(), f.feet(), "parry_glance", 0.7f, 1.6f);
            cs.log.add(true, String.format(Locale.ROOT, "%s · %s → %s 아슬아슬 회피 (크로스 카운터 창 %d틱)", st.korean(), st.patternKorean(), f.player.getName(), Tuning.get().crossCounterWindowTicks));
        }
    }

    public void bodyDamageFromEnemy(Fighter f, Striker st, GolemDefs.Window win, double dmg, double partCoef, String part, Vec3 point, boolean reactions) {
        double stagger = dmg * (win.heavy() ? Tuning.get().staggerHeavyMult : Tuning.get().staggerLightMult);
        double defBefore = f.def, hpBefore = f.player.getHealth();
        applyToPlayer(f, dmg, partCoef, stagger, reactions && win.knockdown(), point, st);
        cs.log.add(true, String.format(Locale.ROOT, "%s · %s → %s [%s ×%.2f] 피해 %.2f = 방어도 %.1f→%.1f / 체력 %.1f→%.1f",
                st.korean(), st.patternKorean(), f.player.getName(), part, partCoef, dmg, defBefore, f.def, hpBefore, Math.max(0, f.player.getHealth())));
        Net.fx(f.player.getWorld(), Proto.FX_BLOOD, point, Vec3.UP, 1);
        Net.sound(f.player.getWorld(), point, "flesh_cut", 1f, 0.8f);
        if (reactions && !win.knockdown() && f.action != null && f.action.kind != Action.Kind.CRIT_STAGGER && f.action.kind != Action.Kind.KNOCKDOWN) {
            boolean heavy = win.heavy();
            cs.setAction(f, new Action(Action.Kind.HIT, heavy ? "hit_heavy" : "hit_light", heavy ? 10 : 6));
            f.reserveSpeed = f.reservePower = -1;
        } else if (reactions && !win.knockdown() && f.action == null) {
            boolean heavy = win.heavy();
            cs.setAction(f, new Action(Action.Kind.HIT, heavy ? "hit_heavy" : "hit_light", heavy ? 10 : 6));
        }
    }

    /** 04번 5.2 방어도 → 체력, 6장 경직·쓰러짐 */
    public void applyToPlayer(Fighter f, double dmg, double partCoef, double stagger, boolean knockdown, Vec3 point, Striker st) {
        if (f.god) return;
        double[] r = CombatRules.applyPlayerDamage(dmg, partCoef, f.def, f.player.getHealth());
        f.def = r[0];
        f.lastHit = cs.tick;
        double hp = r[1];
        Net.send(f.player, new Proto.Writer(Proto.S2C_HIT_FEEDBACK).f(Math.min(1.0, dmg / 15.0)));
        if (hp <= 0) {
            f.player.setHealth(0);
            return;
        }
        f.player.setHealth(Math.min(f.d.maxHp, hp));
        if (f.action != null && f.action.kind == Action.Kind.SHEATHE) {
            // 01번 2장: 해제 중 맞으면 해제 취소
            cs.setAction(f, null);
        }
        if (knockdown) {
            cs.startKnockdown(f, false);
            return;
        }
        if (stagger > 0) {
            f.stagger += stagger;
            f.lastStaggerAdd = cs.tick;
            if (f.stagger >= f.d.staggerLimit) {
                f.stagger = f.d.staggerLimit;
                f.reserveSpeed = f.reservePower = -1;
                cs.setAction(f, new Action(Action.Kind.CRIT_STAGGER, "stagger_critical", Tuning.get().criticalStaggerTicks));
            }
        }
    }

    public void push(Fighter f, Vec3 from, double dist) {
        Vec3 d = f.feet().sub(from).withY(0).normalize();
        if (d.lengthSq() < 1e-6) d = Frame.forward(f.player.getLocation().getYaw()).scale(-1);
        int ticks = 4;
        Net.send(f.player, new Proto.Writer(Proto.S2C_MOVE).b(Proto.MOVE_PUSH).f(d.x() * dist).f(d.z() * dist).b(ticks).b(0));
    }
}
