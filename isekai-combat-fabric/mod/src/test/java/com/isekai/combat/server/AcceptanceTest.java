package com.isekai.combat.server;

import com.isekai.combat.server.combat.Action;
import com.isekai.combat.server.combat.AttackDef;
import com.isekai.combat.server.combat.Sweeper;
import com.isekai.combat.server.combat.Target;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.BladeSample;
import com.isekai.combat.shared.motion.BladeSample.BladeZone;
import com.isekai.combat.shared.motion.HurtboxRig;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.rules.CombatRules;
import com.isekai.combat.shared.rules.CombatRules.JobClass;
import com.isekai.combat.shared.rules.CombatRules.Stat;
import com.isekai.combat.shared.rules.Tuning;
import com.isekai.combat.server.platform.GameWorld;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 기획서 인수 테스트 중 숫자로 확인할 수 있는 항목. 판정은 실제 모션 파일(.geo.json 로케이터 + .animation.json 뼈대)을 읽어서 계산한다.
 */
public class AcceptanceTest {

    // ---------------- 가짜 허수아비(사람형 피격 상자) ----------------
    static final class Dummy implements Target {
        final UUID id = UUID.randomUUID();
        final Vec3 feet;
        final double yaw;
        Dummy(Vec3 feet, double yaw) { this.feet = feet; this.yaw = yaw; }
        public UUID uuid() { return id; }
        public int entityId() { return 1; }
        public String korean() { return "허수아비"; }
        public GameWorld world() { return null; }
        public Vec3 feet() { return feet; }
        public boolean alive() { return true; }
        public List<TBox> boxes(int rewind) {
            List<TBox> l = new ArrayList<>();
            for (HurtboxRig.Hurtbox b : HurtboxRig.humanoid(null, feet, yaw)) l.add(new TBox(b, null));
            return l;
        }
        public List<GolemDefs.Capsule> parryShapes(int rewind) { return List.of(); }
        public GolemDefs.Capsule blockSurface() { return null; }
        public GolemDefs.Window activeWindow() { return null; }
        public double radius() { return 1.2; }
    }

    /** 공격 하나를 처음부터 끝까지(서버와 같은 1틱 단위) 돌려 접촉 목록을 얻는다 */
    static List<Sweeper.Contact> runAttack(String defId, List<Target> targets, java.util.function.Predicate<Vec3> wall) {
        AttackDef def = AttackDef.get(defId);
        MotionTrack tr = MotionTrack.get(def.clip());
        Action a = new Action(Action.Kind.ATTACK, def.clip(), tr.totalTicks());
        a.def = def;
        a.yaw = 0;
        List<Sweeper.Contact> out = new ArrayList<>();
        double t = 0;
        double as = tr.activeStartTick(), ae = tr.activeEndTick();
        while (t < tr.totalTicks() && !a.ended) {
            double prev = t;
            t += 1;
            if (prev < ae && t > as) {
                double t0 = Math.max(as, prev), t1 = Math.min(ae, t);
                List<Sweeper.Contact> c = Sweeper.sweep(a, UUID.randomUUID(), t0, t1, prev <= as, x -> Vec3.ZERO, 0, targets, wall, 0);
                out.addAll(c);
                for (Sweeper.Contact cc : c) if (cc.type() == Sweeper.CType.WALL) a.ended = true;
            }
        }
        return out;
    }

    // ---------------- 02번 (피드백 3 개정: 1.15블록 검, 콤보 = 내려베기 → 올려베기 → 가로 마무리) ----------------
    /** 생성기(PlayerGen)의 칼끝 목표와 같은 값. 유효 구간 키 */
    static final Object[][] COMBO_CHECKPOINTS = {
            {"slash_1", new double[][]{{5, 0.45, 2.70, 0.35}, {6, 0.35, 2.20, 1.45}, {7, 0.10, 1.25, 1.95}, {8, -0.25, 0.55, 1.55}, {9, -0.45, 0.35, 0.90}}},
            {"slash_2", new double[][]{{5, -0.35, 0.95, 1.85}, {6, 0.45, 1.75, 1.75}, {7, 0.95, 2.45, 1.00}, {8, 1.00, 2.75, 0.35}}},
            {"slash_3", new double[][]{{7, 1.55, 1.40, 0.45}, {8, 1.10, 1.35, 1.55}, {9, 0.00, 1.30, 2.00}, {10, -1.15, 1.30, 1.45}, {11, -1.55, 1.35, 0.35}}},
            {"thrust", new double[][]{{4, 0.12, 1.40, 1.35}, {5, 0.06, 1.40, 1.95}, {6, 0.00, 1.40, 2.45}}},
    };

    /** 옛 0.80블록 검 기준 기획서 칼끝 → 1.15블록 검(오른쪽 어깨 (0.31,1.40,0)에서 같은 방향, 거리 ×1.2, 바닥 위 0.3 이상) */
    static Vec3 scaled(double x, double y, double z) {
        Vec3 sh = new Vec3(0.31, 1.40, 0.0);
        Vec3 t = sh.add(new Vec3(x, y, z).sub(sh).scale(1.20));
        return new Vec3(t.x(), Math.max(0.30, t.y()), t.z());
    }

    @Test
    void motionFile_bladeLengthAndSlash1Checkpoints() {
        assertEquals(1.15, MotionTrack.assets().bladeLengthBlocks(), 1e-6, "sword_hilt~sword_tip = 칼날 1.15블록(피드백 3)");
        MotionTrack s1 = MotionTrack.get("slash_1");
        for (double[] c : (double[][]) COMBO_CHECKPOINTS[0][1]) {
            BladeSample b = s1.sampleAtAnimationTick(c[0], 0, 0, 0, 0);
            double e = b.tipPos().distanceTo(new Vec3(c[1], c[2], c[3]));
            assertTrue(e <= 0.08, "베기 1타 틱 " + c[0] + " 칼끝 오차 " + e);
            assertEquals(1.15, b.bladeLength(), 1e-6);
        }
        assertEquals(5, s1.activeStartTick(), 1e-9);
        assertEquals(9, s1.activeEndTick(), 1e-9);
        assertEquals(17, s1.totalTicks(), 1e-9);
    }

    @Test
    void motionFile_allCheckpoints() {
        for (Object[] row : COMBO_CHECKPOINTS) {
            MotionTrack tr = MotionTrack.get((String) row[0]);
            for (double[] c : (double[][]) row[1]) {
                double e = tr.sampleAtAnimationTick(c[0], 0, 0, 0, 0).tipPos().distanceTo(new Vec3(c[1], c[2], c[3]));
                assertTrue(e <= 0.08, row[0] + " 틱 " + c[0] + " 칼끝 오차 " + e);
            }
        }
        Object[][] chogo = {
                {"chogosok_straight", new double[][]{{2, 1.00, 1.30, 0.40}, {3, 0.60, 1.30, 1.60}, {4, -0.60, 1.30, 1.70}, {5, -1.00, 1.30, 0.50}}},
                {"chogosok_curve_l", new double[][]{{2, 1.00, 1.30, 0.40}, {3, 0.40, 1.35, 1.70}, {4, -0.90, 1.40, 2.30}, {5, -1.30, 1.30, 1.00}}},
                {"chogosok_curve_r", new double[][]{{2, 1.00, 1.30, 0.40}, {3, 1.40, 1.35, 1.40}, {4, 0.60, 1.40, 2.30}, {5, -0.80, 1.30, 1.60}}},
        };
        for (Object[] row : chogo) {
            MotionTrack tr = MotionTrack.get((String) row[0]);
            for (double[] c : (double[][]) row[1]) {
                double e = tr.sampleAtAnimationTick(c[0], 0, 0, 0, 0).tipPos().distanceTo(scaled(c[1], c[2], c[3]));
                assertTrue(e <= 0.08, row[0] + " 틱 " + c[0] + " 칼끝 오차 " + e);
            }
        }
    }

    /** 피드백 3 항목 2: 세 번의 베기가 서로 다른 궤적·자세(내려베기 / 올려베기 / 가로) + 하체가 함께 움직임 */
    @Test
    void feedback3_comboSwingsAreDistinctAndFullBody() {
        MotionTrack s1 = MotionTrack.get("slash_1"), s2 = MotionTrack.get("slash_2"), s3 = MotionTrack.get("slash_3");
        Vec3 a0 = s1.sampleAtAnimationTick(s1.activeStartTick(), 0, 0, 0, 0).tipPos(), a1 = s1.sampleAtAnimationTick(s1.activeEndTick(), 0, 0, 0, 0).tipPos();
        Vec3 b0 = s2.sampleAtAnimationTick(s2.activeStartTick(), 0, 0, 0, 0).tipPos(), b1 = s2.sampleAtAnimationTick(s2.activeEndTick(), 0, 0, 0, 0).tipPos();
        Vec3 c0 = s3.sampleAtAnimationTick(s3.activeStartTick(), 0, 0, 0, 0).tipPos(), c1 = s3.sampleAtAnimationTick(s3.activeEndTick(), 0, 0, 0, 0).tipPos();
        assertTrue(a1.y() < a0.y() - 1.5, "1타는 위에서 아래로: " + a0 + " → " + a1);
        assertTrue(b1.y() > b0.y() + 1.5 && b1.x() > b0.x() + 1.0, "2타는 아래 왼쪽 → 위 오른쪽: " + b0 + " → " + b1);
        assertTrue(Math.abs(c1.y() - c0.y()) < 0.3 && c1.x() < c0.x() - 2.5, "3타는 수평으로 오른쪽 → 왼쪽: " + c0 + " → " + c1);
        // 하체: 공격 중 골반이 앞으로 내디디고(root z), 1타와 2타의 다리 자세가 다름(2타는 오른발이 앞으로)
        RigPose p1 = s1.pose(8, 0, 0, 0, 0), p2 = s2.pose(8, 0, 0, 0, 0), idle = MotionTrack.get("idle_chudan").pose(0, 0, 0, 0, 0);
        assertTrue(p1.translation("root").z() > idle.translation("root").z() + 0.2, "1타 내디딤");
        Vec3 rf1 = p1.locator("right_foot"), rf2 = p2.locator("right_foot");
        assertTrue(rf2.z() > rf1.z() + 0.3, "2타는 오른발이 앞으로 나옴: 1타 " + rf1 + " / 2타 " + rf2);
        // 모든 공격 모션은 다리 키를 가짐(바닐라 다리 흔들기 없음)
        for (String id : new String[]{"slash_1", "slash_2", "slash_3", "thrust", "draw", "sheathe", "walk_stance", "run_stance", "idle_chudan"}) {
            assertNotNull(MotionTrack.get(id).clip().track("right_leg"), id + " 오른다리 키");
            assertNotNull(MotionTrack.get(id).clip().track("root"), id + " 골반 키");
        }
    }

    @Test
    void test02_3_thrustMissFarHitNearWithTip() {
        MotionTrack th = MotionTrack.get("thrust");
        double mz = 0;
        for (double t = th.activeStartTick(); t <= th.activeEndTick(); t += 0.05) mz = Math.max(mz, th.sampleAtAnimationTick(t, 0, 0, 0, 0).tipPos().z());
        assertTrue(mz > 2.3 && mz < 2.7, "찌르기 칼끝 최대 도달 " + mz);
        // 허수아비가 나를 바라봄(yaw 180), 발 중심 수평 거리
        List<Sweeper.Contact> far = runAttack("thrust", List.of(new Dummy(new Vec3(0, 0, mz + 0.6), 180)), null);
        assertEquals(0, far.size(), "칼끝 + 0.6블록 정면 찌르기는 빗나감");
        List<Sweeper.Contact> near = runAttack("thrust", List.of(new Dummy(new Vec3(0, 0, mz - 0.05), 180)), null);
        assertEquals(1, near.size(), "칼끝 거리 정면 찌르기는 정확히 1건");
        assertEquals(BladeZone.TIP, near.get(0).zone(), "접촉 구역 = 칼끝");
        assertEquals(1.00, near.get(0).zone().thrustDamageMult(), 1e-9);
    }

    @Test
    void test02_8_oneSwingOneRecord() {
        for (String id : new String[]{"slash_1", "slash_2", "slash_3", "thrust"}) {
            List<Sweeper.Contact> c = runAttack(id, List.of(new Dummy(new Vec3(0, 0, 1.3), 180)), null);
            assertEquals(1, c.size(), id + ": 한 번 휘두르면 기록 1건");
            assertEquals(Sweeper.CType.BODY, c.get(0).type());
        }
    }

    /** 작은 상자 하나짜리 대상(칼날 가운데·가드 근처만 닿는 위치에 둠) */
    static final class Probe implements Target {
        final UUID id = UUID.randomUUID();
        final Vec3 c;
        final double half;
        Probe(Vec3 c, double half) { this.c = c; this.half = half; }
        public UUID uuid() { return id; }
        public int entityId() { return 2; }
        public String korean() { return "탐침"; }
        public GameWorld world() { return null; }
        public Vec3 feet() { return new Vec3(c.x(), 0, c.z()); }
        public boolean alive() { return true; }
        public List<TBox> boxes(int rewind) {
            var obb = new com.isekai.combat.shared.collide.Geometry.Obb(c, com.isekai.combat.shared.math.Mat3.IDENTITY, new Vec3(half, half, half));
            return List.of(new TBox(new HurtboxRig.Hurtbox("PROBE", "탐침", HurtboxRig.Region.TORSO, obb, 1.0, false), null));
        }
        public List<GolemDefs.Capsule> parryShapes(int rewind) { return List.of(); }
        public GolemDefs.Capsule blockSurface() { return null; }
        public GolemDefs.Window activeWindow() { return null; }
        public double radius() { return 3.0; }
    }

    /**
     * 피드백 3 항목 4: 칼끝만 판정이 있는 게 아니라 가드~칼끝 전체가 두꺼운 캡슐로 쓸고 지나간다.
     * 칼날 가운데(30%)·가드 근처(8%)에만 닿는 작은 상자도 맞는다. 칼끝은 그 상자 근처를 지나가지 않는다.
     */
    @Test
    void feedback3_midBladeAndNearGuardHit() {
        assertEquals(0.15, Tuning.get().bladeCapsuleRadius, 1e-9, "캡슐 반지름 0.15");
        assertEquals(0.08, Tuning.get().sweepMaxSubstepDistance, 1e-9, "세분 0.08블록");
        for (String id : new String[]{"slash_1", "slash_3"}) {
            AttackDef def = AttackDef.get(id);
            MotionTrack tr = MotionTrack.get(def.clip());
            Action probeAct = new Action(Action.Kind.ATTACK, def.clip(), tr.totalTicks());
            probeAct.def = def;
            double tm = (tr.activeStartTick() + tr.activeEndTick()) / 2;
            Sweeper.Weapon w = Sweeper.weaponAt(probeAct, tm, Vec3.ZERO, 0);
            for (double u : new double[]{0.30, 0.08}) {
                Vec3 p = Vec3.lerp(w.a(), w.b(), u);
                // 칼끝이 유효 구간 동안 이 상자에 0.4블록보다 가까이 오지 않음을 확인(= 칼끝 판정만으로는 못 맞힘)
                double minTip = 9;
                for (double t = tr.activeStartTick(); t <= tr.activeEndTick(); t += 0.05) minTip = Math.min(minTip, Sweeper.weaponAt(probeAct, t, Vec3.ZERO, 0).b().distanceTo(p));
                assertTrue(minTip > 0.4, id + " u=" + u + " 칼끝 최소 거리 " + minTip);
                List<Sweeper.Contact> c = runAttack(id, List.of(new Probe(p, 0.05)), null);
                assertEquals(1, c.size(), id + " 칼날 " + (int) (u * 100) + "% 지점만 닿는 대상도 맞음");
                BladeZone z = c.get(0).zone();
                assertTrue(z == BladeZone.BASE || z == BladeZone.MIDDLE, id + " 접촉 구역 = 밑동/중간: " + z + " u=" + c.get(0).u());
            }
        }
    }
    @Test
    void test02_4_targetBehindNotHit() {
        assertEquals(0, runAttack("slash_1", List.of(new Dummy(new Vec3(0, 0, -1.4), 0)), null).size());
    }

    @Test
    void test02_5_wallStopsBlade() {
        // 앞 z 0.85~1.05 에 벽, 벽 너머 1.4 허수아비
        List<Sweeper.Contact> c = runAttack("slash_1", List.of(new Dummy(new Vec3(0, 0, 1.4), 180)), p -> p.z() >= 0.85 && p.z() <= 1.05);
        assertFalse(c.isEmpty());
        assertEquals(Sweeper.CType.WALL, c.get(0).type(), "칼이 벽에 먼저 걸림");
        assertTrue(c.stream().noneMatch(x -> x.type() == Sweeper.CType.BODY), "벽 너머 허수아비는 맞지 않음");
    }

    @Test
    void test02_6_curveBendsTipUpward() {
        MotionTrack s1 = MotionTrack.get("slash_1");
        double straight = s1.sampleAtAnimationTick(9, 0, 0, 0, 0).tipPos().y();
        double bent10 = s1.sampleAtAnimationTick(9, 0, CombatRules.curveMaxDeg(10), 0, 0).tipPos().y();
        double bent40 = s1.sampleAtAnimationTick(9, 0, CombatRules.curveMaxDeg(40), 0, 0).tipPos().y();
        assertTrue(bent10 > straight, "위로 휘면 칼끝이 올라감");
        assertTrue(bent40 > bent10 + 0.3, "통제력 40은 크게 휜다");
        assertEquals(10.0, CombatRules.curveMaxDeg(10), 1e-9);
        assertEquals(45.0, CombatRules.curveMaxDeg(40), 1e-9);
    }

    @Test
    void test02_7_wobble() {
        assertTrue(CombatRules.wobbleDeg(50, 10, CombatRules.round1(0.7 * 10 + 0.15 * 50 + 0.15 * 10)) > 0, "힘 50 손재주 10이면 흔들림");
        assertTrue(CombatRules.wobbleDeg(50, 10, 0.7 * 50 + 0.15 * 50 + 0.15 * 10) <= 3.0 + 1e-9, "손재주 50이면 흔들림이 28°→3°로 거의 사라짐(02번 5.1 공식 그대로)");
        double[] a = CombatRules.wobbleVector(101, 20), b = CombatRules.wobbleVector(102, 20);
        assertNotEquals(a[0], b[0], "공격마다 다른 방향");
        assertArrayEquals(a, CombatRules.wobbleVector(101, 20), "같은 공격 ID는 서버·클라이언트가 같은 값");
    }

    @Test
    void test02_11_barehandStraight2() {
        assertEquals(2.0, CombatRules.damage(Tuning.get().barehandBaseDamage, 1.0, 1.0, 1.0, 10, 10, 1, 1, 1, 1), 1e-9);
    }

    // ---------------- 04번 ----------------
    static CombatRules.Derived derive(JobClass job, boolean sword, int mastery, Map<Stat, Integer> st) {
        return CombatRules.derive(new CombatRules.Context(st, job, sword, mastery, 20, 100, 0));
    }

    static Map<Stat, Integer> all(int v) {
        Map<Stat, Integer> m = new EnumMap<>(Stat.class);
        for (Stat s : Stat.values()) m.put(s, v);
        return m;
    }

    @Test
    void test04_92_comparisonTable() {
        CombatRules.Derived none = derive(JobClass.NONE, true, 0, all(10));
        CombatRules.Derived sw = derive(JobClass.APPRENTICE_SWORDSMAN, true, 1, all(10));
        assertEquals(10.0, none.control, 1e-9);
        assertEquals(14.5, sw.control, 1e-9);
        assertEquals(10.0, CombatRules.curveMaxDeg(none.controlRaw), 1e-9);
        assertEquals(16.7, CombatRules.round1(CombatRules.curveMaxDeg(sw.controlRaw)), 1e-9);
        assertEquals(13, sw.effective.get(Stat.STR), 1e-9);
        assertEquals(20.0, none.maxHp, 1e-9);
        assertEquals(20.8, sw.maxHp, 1e-9);
        assertEquals(50, none.maxDef, 1e-9);
        assertEquals(80, sw.maxDef, 1e-9);
        assertEquals(100, none.maxStamina, 1e-9);
        assertEquals(108, sw.maxStamina, 1e-9);
        assertEquals(100, none.staggerLimit, 1e-9);
        assertEquals(108, sw.staggerLimit, 1e-9);
        // 1타 몸통(타격 중심): 6.00 → 7.19, 팔 6.54
        double bodyNone = CombatRules.damage(6, 1, 1, 1, 10, 10, 1, 1, 1, 1);
        double bodySw = CombatRules.damage(6, 1, 1, 1, 13, 10, 1, 1, Tuning.get().slashFlashMult, 1);
        double armSw = CombatRules.damage(6, 1, 1, 1, 13, 10, 1, 1, 1, 1);
        assertEquals(6.00, Math.round(bodyNone * 100) / 100.0, 1e-9);
        assertEquals(7.19, Math.round(bodySw * 100) / 100.0, 1e-9);
        assertEquals(6.54, Math.round(armSw * 100) / 100.0, 1e-9);
        // 무직이 같은 검을 들어도 검류 숙련 보정 없음
        assertEquals(0, none.masteryControl, 1e-9);
    }

    @Test
    void test04_12_1_damageByGearAndStr() {
        assertEquals(6.0, CombatRules.damage(6, 1, 1, Tuning.get().powerGearMult[1], 10, 10, 1, 1, 1, 1), 1e-9);
        assertEquals(9.0, CombatRules.damage(6, 1, 1, Tuning.get().powerGearMult[3], 10, 10, 1, 1, 1, 1), 1e-9);
        assertEquals(7.8, CombatRules.damage(6, 1, 1, Tuning.get().powerGearMult[1], 20, 10, 1, 1, 1, 1), 1e-9);
    }

    @Test
    void test04_12_2_gearCaps() {
        assertEquals(1, CombatRules.gearCap(8));
        assertEquals(1, CombatRules.gearCap(13));
        assertEquals(2, CombatRules.gearCap(14));
        assertEquals(3, CombatRules.gearCap(22));
        assertEquals(0, CombatRules.gearCap(7));
    }

    @Test
    void test04_12_5_vit60() {
        Map<Stat, Integer> m = all(10);
        m.put(Stat.VIT, 60);
        CombatRules.Derived d = derive(JobClass.NONE, false, 0, m);
        assertEquals(40, d.maxHp, 1e-9, "최대 체력 40에서 멈춤(인간의 몸)");
        assertEquals(300, d.maxStamina, 1e-9);
    }

    @Test
    void test04_12_6_defenseThenHp() {
        double[] r = CombatRules.applyPlayerDamage(10, 1.0, 50, 20);
        assertEquals(40, r[0], 1e-9);
        assertEquals(20, r[1], 1e-9);
        r = CombatRules.applyPlayerDamage(10, 1.0, 4, 20);
        assertEquals(0, r[0], 1e-9);
        assertEquals(14, r[1], 1e-9);
    }

    @Test
    void test04_8_insightAndReveal() {
        assertEquals(0, CombatRules.insightTier(11));
        assertEquals(1, CombatRules.insightTier(12));
        assertEquals(2, CombatRules.insightTier(15));
        assertEquals(3, CombatRules.insightTier(18));
        assertEquals(4, CombatRules.insightTier(25));
        Map<Stat, Integer> m = all(10);
        assertEquals(8, derive(JobClass.NONE, false, 0, m).revealDelayTicks, 1e-9);
        m.put(Stat.AGI, 30);
        assertEquals(0, derive(JobClass.NONE, false, 0, m).revealDelayTicks, 1e-9);
    }

    @Test
    void test04_9_levels() {
        assertEquals(115, CombatRules.xpToNext(1));
        assertEquals(1, CombatRules.skillLevelCost(2));
        assertEquals(2, CombatRules.skillLevelCost(4));
        assertEquals(1, CombatRules.proficiencyStage(0));
        assertEquals(3, CombatRules.proficiencyStage(150));
        assertEquals(7, CombatRules.proficiencyStage(3500));
    }

    // ---------------- 03번 ----------------
    @Test
    void test03_blockAndParryFormulas() {
        assertEquals(0.50, CombatRules.blockReduction(false, 10, false), 1e-9);
        assertEquals(0.75, CombatRules.blockReduction(false, 40, false), 1e-9);
        assertEquals(0.80, CombatRules.blockReduction(true, 10, false), 1e-9);
        assertEquals(0.60, CombatRules.blockReduction(false, 10, true), 1e-9, "밑동 +10%p");
        assertEquals(1, CombatRules.requiredGear(1.0), "칼날 베기 Q 1.0 → 1단");
        assertEquals(3, CombatRules.requiredGear(1.5), "대각 내려베기 Q 1.5 → 3단");
        assertEquals(2, CombatRules.requiredGear(1.2), "연계 칼날 Q 1.2 → 2단");
        assertEquals(-1, CombatRules.requiredGear(2.0), "내려찍기 Q 2.0 → 1타로는 3단도 부족");
        // 3타(1.6) 2단(1.25) 칼날 중간 = 2.0 → 내려찍기 동힘
        assertEquals(2.0, CombatRules.parryPower(1.6, 2, 10, 1.0), 1e-9);
        assertEquals(10, CombatRules.chogosokWindowTicks(16));
        assertEquals(20, CombatRules.chogosokWindowTicks(36));
        assertEquals(2, CombatRules.curveWindowTicks(10));
        assertEquals(4, CombatRules.curveWindowTicks(30));
    }

    @Test
    void test03_forwardThrustReach() {
        // 칼끝 최대 도달 = 몸 기준 2.4(1.15블록 검) + 내디딤 0.9 = 3.3 (피드백 3: 검이 길어져 2.9 → 3.3)
        MotionTrack ft = MotionTrack.get("forward_thrust");
        double z = ft.sampleAtAnimationTick(ft.activeEndTick(), 0, 0, 0, 0).tipPos().z();
        assertEquals(3.3, z + AttackDef.get("forward_thrust").lungeDistance(), 0.08);
    }

    // ---------------- 피드백 3: 히트스톱·점프·패링 창 ----------------
    @Test
    void feedback3_hitstopScalesWithWeight() {
        Action a = new Action(Action.Kind.ATTACK, "slash_1", 17);
        a.def = AttackDef.get("slash_1");
        assertEquals(4, com.isekai.combat.server.combat.HitResolver.hitstopFor(a, false), "1타 4틱");
        a.def = AttackDef.get("slash_3");
        assertEquals(6, com.isekai.combat.server.combat.HitResolver.hitstopFor(a, false), "3타(무거움) 6틱");
        a.def = AttackDef.get("bare_jab");
        assertEquals(3, com.isekai.combat.server.combat.HitResolver.hitstopFor(a, false), "잽 3틱");
        assertEquals(6, com.isekai.combat.server.combat.HitResolver.hitstopFor(a, true), "크로스 카운터 6틱");
    }

    @Test
    void feedback3_jumpBonusSmallAndCapped() {
        assertEquals(0.0, com.isekai.combat.server.combat.CombatSystem.jumpHeightBonus(0, 10), 1e-9);
        assertEquals(0.05, com.isekai.combat.server.combat.CombatSystem.jumpHeightBonus(1, 10), 1e-9);
        assertEquals(0.15, com.isekai.combat.server.combat.CombatSystem.jumpHeightBonus(3, 10), 1e-9);
        assertEquals(0.25, com.isekai.combat.server.combat.CombatSystem.jumpHeightBonus(3, 60), 1e-9, "최대 +25%");
    }

    @Test
    void feedback3_parryWindowLoosened() {
        Tuning t = Tuning.get();
        assertTrue(t.guardParryWindowTicks >= 8 && t.guardParryWindowTicks <= 10, "막기 타이밍 패링 창 8~10틱");
        assertTrue(t.guardParryLagCompMaxTicks >= 3, "핑 보정");
        assertEquals(0.75, t.parryEqualLow, 1e-9, "칼 맞부딪힘 동힘 범위 아래쪽 0.90 → 0.75");
    }

    // ---------------- 06번 골렘 ----------------
    @Test
    void test06_golemModelAndAttackVolumes() {
        RigPose idle = GolemDefs.pose("golem_idle", 0);
        double top = 0;
        for (var b : GolemDefs.skeleton().bones()) {
            for (var c : b.cubes) {
                Vec3 o = c.originPx(), s = c.sizePx();
                for (int k = 0; k < 8; k++) {
                    Vec3 p = new Vec3(o.x() + ((k & 1) == 0 ? 0 : s.x()), o.y() + ((k & 2) == 0 ? 0 : s.y()), o.z() + ((k & 4) == 0 ? 0 : s.z()));
                    top = Math.max(top, idle.transformPoint(b.index(), p).y());
                }
            }
        }
        assertEquals(3.4, top, 0.15, "골렘 키 약 3.4블록");
        // 칼날 베기: 유효 구간 칼끝 높이 1.3, 반지름 3.3
        RigPose mid = GolemDefs.pose("golem_blade_slash", 14);
        Vec3 tip = mid.locator("blade_tip");
        assertEquals(1.3, tip.y(), 0.1);
        assertEquals(3.3, Math.hypot(tip.x(), tip.z()), 0.1);
        // 내려찍기: 유효 끝에 주먹이 바닥 근처, 앞 0.5~3.2 안
        RigPose smash = GolemDefs.pose("golem_front_smash", 21);
        Vec3 fist = smash.locator("fist_l");
        assertTrue(fist.y() < 0.8 && fist.z() > 0.5 && fist.z() < 3.2, "주먹 " + fist);
        // 패턴 7종, 틱 수가 06번 표와 같음
        assertEquals(7, GolemDefs.PATTERNS.size());
        assertEquals(47, GolemDefs.clip("golem_front_smash").lengthTicks, 1e-9);
        assertEquals(18, GolemDefs.clip("golem_front_smash").activeStart(), 1e-9);
        assertEquals(34, GolemDefs.clip("golem_blade_slash").lengthTicks, 1e-9);
        assertEquals(42, GolemDefs.clip("golem_heavy_cleave").lengthTicks, 1e-9);
        assertEquals(48, GolemDefs.clip("golem_shockwave").lengthTicks, 1e-9);
        assertEquals(56, GolemDefs.clip("golem_charge").lengthTicks, 1e-9);
        assertEquals(53, GolemDefs.clip("golem_dual_overlap").lengthTicks, 1e-9);
        assertEquals(29, GolemDefs.clip("golem_rear_stomp").lengthTicks, 1e-9);
    }

    @Test
    void test06_3_shellDamageByGear() {
        Tuning t = Tuning.get();
        double g0 = t.golemShellBaseMult + t.golemShellPerGear * 0, g3 = t.golemShellBaseMult + t.golemShellPerGear * 3;
        // 피해 자체도 힘 기어 배율이 곱해지므로 0단(0.75×0.55) vs 3단(1.5×1.0)
        double d0 = 6 * t.powerGearMult[0] * g0, d3 = 6 * t.powerGearMult[3] * g3;
        assertEquals(0.55, g0, 1e-9);
        assertEquals(1.00, g3, 1e-9);
        assertTrue(d0 / d3 < 0.55, "0단 외피 감소량은 3단의 절반 이하");
    }

    @Test
    void test06_ringAndRear() {
        Vec3 c = Vec3.ZERO;
        assertTrue(GolemDefs.inRing(c, 4, new Vec3(4, 0, 0)));
        assertFalse(GolemDefs.inRing(c, 4, new Vec3(4, 0.8, 0)), "높이 0.6을 넘게 점프하면 피함");
        assertTrue(GolemDefs.inRear(c, 0, Frame.toWorld(c, 0, new Vec3(0, 0, -2))));
        assertFalse(GolemDefs.inRear(c, 0, Frame.toWorld(c, 0, new Vec3(0, 0, 2))));
    }
}
