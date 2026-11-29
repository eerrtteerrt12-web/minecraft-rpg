package com.isekai.combat.server.combat;

import com.isekai.combat.shared.collide.Geometry;
import com.isekai.combat.shared.golem.GolemDefs;
import com.isekai.combat.shared.math.Frame;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.BladeSample;
import com.isekai.combat.shared.motion.BladeSample.BladeZone;
import com.isekai.combat.shared.motion.MotionTrack;
import com.isekai.combat.shared.motion.RigPose;
import com.isekai.combat.shared.rules.Tuning;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.DoubleFunction;
import java.util.function.Predicate;

/**
 * 02번 7장 세분 샘플링 판정: 이번 틱 시작~끝을 칼끝 이동거리 ÷ 0.12블록(올림, 최소 2)으로 나눠
 * 모션 파일에서 칼날을 다시 계산하고, 먼저 닿은 것부터 처리한다. 같은 샘플이면 상대 칼날 > 막는 면 > 몸.
 */
public final class Sweeper {
    private Sweeper() {}

    public enum CType { WALL, CLASH, BLOCK, BODY }

    public record Contact(CType type, Target target, Target.TBox box, GolemDefs.Capsule shape, BladeZone zone, double u, Vec3 point, double animT) {}

    /** 무기 한 순간(월드): 선분 a-b, 반지름 */
    public record Weapon(Vec3 a, Vec3 b, double r) {}

    public static Weapon weaponAt(Action act, double t, Vec3 feet, double yaw) {
        MotionTrack tr = MotionTrack.get(act.clip);
        RigPose pose = tr.pose(t, act.curveYaw, act.curvePitch, act.wobbleYaw, act.wobblePitch);
        if (act.def.shape() == AttackDef.Shape.BLADE) {
            BladeSample s = tr.bladeFromPose(pose, t);
            return new Weapon(Frame.toWorld(feet, yaw, s.hiltPos()), Frame.toWorld(feet, yaw, s.tipPos()), Tuning.get().bladeCapsuleRadius);
        }
        Vec3 p;
        if ("shoulder".equals(act.def.hitLocator())) {
            p = pose.transformPoint(pose.skeleton().bone("body").index(), new Vec3(5, 20, 3));
        } else {
            p = pose.locator(act.def.hitLocator());
        }
        Vec3 w = Frame.toWorld(feet, yaw, p);
        return new Weapon(w, w, Tuning.get().fistRadius);
    }

    public static List<Contact> sweep(Action act, UUID self, double t0, double t1, boolean includeStart,
                                      DoubleFunction<Vec3> feetAt, double yaw, List<Target> targets,
                                      Predicate<Vec3> solid, int rewind) {
        List<Contact> out = new ArrayList<>();
        Weapon w0 = weaponAt(act, t0, feetAt.apply(t0), yaw);
        Weapon w1 = weaponAt(act, t1, feetAt.apply(t1), yaw);
        double dist = w0.b().distanceTo(w1.b());
        int n = Math.max(2, (int) Math.ceil(dist / Tuning.get().sweepMaxSubstepDistance));
        boolean blade = act.def.shape() == AttackDef.Shape.BLADE;
        // 대상별 상자는 틱마다 한 번(되감은 자세)
        List<List<Target.TBox>> boxes = new ArrayList<>();
        List<List<GolemDefs.Capsule>> parry = new ArrayList<>();
        for (Target tg : targets) {
            boxes.add(tg.alive() ? tg.boxes(rewind) : List.of());
            parry.add(tg.alive() ? tg.parryShapes(rewind) : List.of());
        }
        for (int i = includeStart ? 0 : 1; i <= n; i++) {
            double t = t0 + (t1 - t0) * i / n;
            Weapon w = i == 0 ? w0 : i == n ? w1 : weaponAt(act, t, feetAt.apply(t), yaw);
            // 1) 벽(단단한 블록)에 먼저 닿음
            if (solid != null && blade) {
                for (int k = 1; k <= 8; k++) {
                    double u = k / 8.0;
                    Vec3 p = Vec3.lerp(w.a(), w.b(), u);
                    if (solid.test(p)) {
                        out.add(new Contact(CType.WALL, null, null, null, BladeZone.fromRatio(u), u, p, t));
                        return out;
                    }
                }
            }
            for (int ti = 0; ti < targets.size(); ti++) {
                Target tg = targets.get(ti);
                if (!tg.alive() || tg.uuid().equals(self) || act.hitTargets.contains(tg.uuid())) continue;
                if (tg.feet().distanceTo(w.b()) > tg.radius() + 2.5) continue;
                // 2) 상대 칼날·패링 가능 부위
                boolean clashed = false;
                for (GolemDefs.Capsule c : parry.get(ti)) {
                    Geometry.SegHit h = Geometry.segmentSegment(w.a(), w.b(), c.a(), c.b());
                    if (h.distance() <= w.r() + c.r()) {
                        out.add(new Contact(CType.CLASH, tg, null, c, BladeZone.fromRatio(h.u()), h.u(), Vec3.lerp(h.pointOnSeg(), h.pointOnOther(), 0.5), t));
                        clashed = true;
                        break;
                    }
                }
                if (clashed) continue;
                // 3) 막는 면
                GolemDefs.Capsule bs = tg.blockSurface();
                if (bs != null) {
                    Geometry.SegHit h = Geometry.segmentSegment(w.a(), w.b(), bs.a(), bs.b());
                    if (h.distance() <= w.r() + bs.r()) {
                        out.add(new Contact(CType.BLOCK, tg, null, bs, BladeZone.fromRatio(h.u()), h.u(), h.pointOnSeg(), t));
                        act.hitTargets.add(tg.uuid());
                        continue;
                    }
                }
                // 4) 몸(회전 상자). 급소가 목록 앞이라 같은 샘플이면 급소 우선
                for (Target.TBox b : boxes.get(ti)) {
                    Geometry.SegHit h = Geometry.segmentObb(w.a(), w.b(), b.box().obb(), w.r());
                    if (h.distance() <= 0) {
                        out.add(new Contact(CType.BODY, tg, b, null, BladeZone.fromRatio(h.u()), h.u(), h.pointOnSeg(), t));
                        act.hitTargets.add(tg.uuid());
                        break;
                    }
                }
            }
        }
        return out;
    }
}
