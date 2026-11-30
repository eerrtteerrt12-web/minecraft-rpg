package com.isekai.combat.gen;

import com.google.gson.JsonObject;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.RigPose;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 플레이어 리그·견습 직검 모델·플레이어 모션 전부를 만든다(Blockbench 작업을 코드로 한 것).
 * <p>피드백 3(2026-11-29) 개정: 모든 모션이 전신(골반 root·몸통 body·다리·양팔)을 움직인다. 공격마다 체중 이동·
 * 내디딤·골반 비틀기·마무리 동작이 있고, 전투 모드 이동은 우리 걷기/달리기 주기를 쓴다. 검은 1.15블록으로 커졌다.
 * 칼끝/손잡이 목표를 정하면 팔·손목 각을 풀어서 넣는다. 게임은 만들어진 JSON만 읽는다(서버 판정 = 같은 파일).</p>
 */
final class PlayerGen {

    static GeoSkeleton RIG;
    static int ITEM, RARM, LARM;
    static Vec3 HILT_REST, TIP_REST, ITEM_PIVOT;
    /** 왼팔 어깨 축(픽셀)과 어깨 축 ~ 왼손 거리(블록). 팔은 한 덩어리라 이 거리가 늘 같다 */
    static Vec3 LARM_PIVOT;
    static double LEFT_REACH;
    /** 달리기·대시 때 고정하는 오른팔·손목 각(한 번만 풀어 매 걸음 그대로 씀) */
    static Vec3 RUN_ARM = new Vec3(-32, -18, 22), RUN_ITEM = new Vec3(25, 0, -10);
    static final List<String> report = new ArrayList<>();

    /** 검 치수(픽셀). 칼날 = 가드 위 ~ 칼끝 = 18.4px = 1.15블록 */
    static final double GUARD_TOP = 2.8, BLADE_LEN_PX = 18.4, TIP_Y = GUARD_TOP + BLADE_LEN_PX;
    static final double BLADE = BLADE_LEN_PX / 16.0;

    // ---------------- 모델 ----------------
    static JsonObject rigGeo() {
        JsonOut.Geo g = new JsonOut.Geo("geometry.isekaicombat.player_rig", 64, 64);
        int[] r = {0, 0, 8, 8};
        g.bone("root", null, Vec3.ZERO, null);
        JsonObject body = g.bone("body", "root", new Vec3(0, 12, 0), null);
        JsonOut.Geo.cube(body, new Vec3(-4, 12, -2), new Vec3(8, 12, 4), r);
        JsonObject head = g.bone("head", "body", new Vec3(0, 24, 0), null);
        JsonOut.Geo.cube(head, new Vec3(-4, 24, -4), new Vec3(8, 8, 8), r);
        JsonObject ra = g.bone("right_arm", "body", new Vec3(5, 22, 0), null);
        JsonOut.Geo.cube(ra, new Vec3(4, 10, -2), new Vec3(4, 12, 4), r);
        JsonOut.Geo.locator(ra, "right_fist", new Vec3(6, 11, 0));
        JsonObject la = g.bone("left_arm", "body", new Vec3(-5, 22, 0), null);
        JsonOut.Geo.cube(la, new Vec3(-8, 10, -2), new Vec3(4, 12, 4), r);
        JsonOut.Geo.locator(la, "left_fist", new Vec3(-6, 11, 0));
        JsonOut.Geo.locator(la, "left_hand", new Vec3(-6, 12, 0));
        JsonObject rl = g.bone("right_leg", "root", new Vec3(1.9, 12, 0), null);
        JsonOut.Geo.cube(rl, new Vec3(-0.1, 0, -2), new Vec3(4, 12, 4), r);
        JsonOut.Geo.locator(rl, "right_foot", new Vec3(1.9, 1, 0));
        JsonObject ll = g.bone("left_leg", "root", new Vec3(-1.9, 12, 0), null);
        JsonOut.Geo.cube(ll, new Vec3(-3.9, 0, -2), new Vec3(4, 12, 4), r);
        JsonOut.Geo.locator(ll, "left_foot", new Vec3(-1.9, 1, 0));
        // 오른손 아이템 뼈: 손(팔 피벗에서 10픽셀 아래). 휴지각 x=90 → 팔을 내렸을 때 칼날(+y)이 앞(+z)을 향함
        g.bone("right_item", "right_arm", new Vec3(6, 12, 0), new Vec3(90, 0, 0));
        g.bone("left_item", "left_arm", new Vec3(-6, 12, 0), new Vec3(90, 0, 0));
        return g.toJson();
    }

    /**
     * 견습 직검(피드백 3: 길고 두껍게). 원점 = 그립 중앙, 칼날 +Y.
     * 칼날 1.15블록(18.4px), 폭 1.8px(Z축), 두께 0.5px(X축), 가드 폭 6.4px(Z축), 손잡이 4.4px.
     * UV(64x64): 칼날 면 {0..8, 0..48}, 칼날 옆면 {8..12}, 가드 {16,0,24,6}, 손잡이 {16,8,8,32}, 폼멜 {28,8,8,8}.
     */
    static JsonObject swordGeo() {
        JsonOut.Geo g = new JsonOut.Geo("geometry.isekaicombat.w01_apprentice_straight_sword", 64, 64);
        int[] grip = {16, 8, 8, 32}, pommel = {28, 8, 8, 8}, guard = {16, 0, 24, 6}, guardSide = {16, 0, 4, 6};
        JsonObject root = g.bone("grip_root", null, Vec3.ZERO, null);
        JsonOut.Geo.cube(root, new Vec3(-0.65, -3.2, -0.65), new Vec3(1.3, 0.9, 1.3), pommel);          // 폼멜
        JsonOut.Geo.cube(root, new Vec3(-0.42, -2.3, -0.42), new Vec3(0.84, 4.4, 0.84), grip);          // 손잡이 0.275블록
        // 칼날 방향 교정: 넓은 폭·코등이 = Z, 얇은 두께 = X. 오른손 휴지각(x = 90°)에서 칼날(Edge)이 위아래(베는 방향)를 향한다
        JsonOut.Geo.cube(root, new Vec3(-0.55, 2.1, -3.2), new Vec3(1.1, 0.7, 6.4), guardSide, guardSide, guard, guard, guard, guard); // 가드 0.40블록
        JsonOut.Geo.cube(root, new Vec3(-0.7, 2.0, -0.9), new Vec3(1.4, 0.9, 1.8), guardSide);          // 가드 가운데 덩어리
        JsonOut.Geo.locator(root, "sword_hilt", new Vec3(0, GUARD_TOP, 0));
        JsonObject blade = g.bone("blade_body", "grip_root", new Vec3(0, GUARD_TOP, 0), null);
        double[][] tiers = {{GUARD_TOP, 14.0, 1.8}, {14.0, 18.6, 1.55}, {18.6, 20.2, 1.15}, {20.2, 20.8, 0.7}, {20.8, TIP_Y, 0.3}};
        for (double[] tier : tiers) {
            double y0 = tier[0], y1 = tier[1], w = tier[2];
            int v0 = (int) Math.round(48 - (y1 - GUARD_TOP) / BLADE_LEN_PX * 48), vh = Math.max(1, (int) Math.round((y1 - y0) / BLADE_LEN_PX * 48));
            int[] face = {0, Math.max(0, v0), 8, vh}, edge = {8, Math.max(0, v0), 4, vh};
            double th = Math.min(0.5, w * 0.45);
            JsonOut.Geo.cube(blade, new Vec3(-th / 2, y0, -w / 2), new Vec3(th, y1 - y0, w), edge, edge, face, face, edge, edge);
        }
        JsonOut.Geo.locator(blade, "sword_tip", new Vec3(0, TIP_Y, 0));
        return g.toJson();
    }

    static void init(JsonObject rigJson, JsonObject swordJson) {
        RIG = GeoSkeleton.parse(new ByteArrayInputStream(rigJson.toString().getBytes(StandardCharsets.UTF_8)));
        GeoSkeleton sword = GeoSkeleton.parse(new ByteArrayInputStream(swordJson.toString().getBytes(StandardCharsets.UTF_8)));
        ITEM = RIG.bone("right_item").index();
        RARM = RIG.bone("right_arm").index();
        LARM = RIG.bone("left_arm").index();
        ITEM_PIVOT = RIG.bone("right_item").pivotPx;
        HILT_REST = ITEM_PIVOT.add(sword.locatorPx("sword_hilt"));
        TIP_REST = ITEM_PIVOT.add(sword.locatorPx("sword_tip"));
        LARM_PIVOT = RIG.bone("left_arm").pivotPx;
        RigPose rest = eval(new Pose());
        LEFT_REACH = rest.transformPoint(LARM, LARM_PIVOT).distanceTo(rest.locator("left_hand"));
    }

    // ---------------- 자세·풀이 ----------------
    static final class Pose {
        final Map<String, Vec3> rot = new LinkedHashMap<>();
        final Map<String, Vec3> pos = new LinkedHashMap<>();
        Pose copy() { Pose p = new Pose(); p.rot.putAll(rot); p.pos.putAll(pos); return p; }
        Vec3 r(String b) { return rot.getOrDefault(b, Vec3.ZERO); }
        Vec3 p(String b) { return pos.getOrDefault(b, Vec3.ZERO); }
    }

    static RigPose eval(Pose p) {
        return RigPose.evaluate(RIG, AnimLibrary.Clip.pose("k", p.rot, p.pos), 0);
    }

    static Vec3 tipOf(RigPose rp) { return rp.transformPoint(ITEM, TIP_REST); }
    static Vec3 hiltOf(RigPose rp) { return rp.transformPoint(ITEM, HILT_REST); }

    // 기본 자세(중단): 왼발 앞, 오른발 뒤, 골반은 오른쪽으로 조금 돌아감
    static final double STANCE_L = -14, STANCE_R = 12, STANCE_HIP = 8, STANCE_TWIST = -4;

    /** 키프레임 사양: 칼끝/손잡이 목표 + 전신(골반 비틀기·내디딤·다리·몸통) */
    static final class K {
        double tick;
        Vec3 bodyRot = new Vec3(0, STANCE_TWIST, 0), bodyPos = Vec3.ZERO;
        Vec3 tip, hilt, lFist, rFist, rFoot;
        boolean twoHand, freeBody = true;
        Vec3 leftArm = new Vec3(-25, 5, -12);
        Vec3 rightLeg = new Vec3(STANCE_R, 0, 3), leftLeg = new Vec3(STANCE_L, 0, -3);
        double hip = STANCE_HIP;      // 골반(root) 좌우 비틀기(도). + = 오른쪽 골반이 뒤로
        double rootZ = 0;             // 내디딤(픽셀, + = 앞)
        double rootY = 0;             // 추가 낮춤/올림(픽셀). 다리 벌림에 따른 자동 낮춤은 따로 더함
        Pose fixed;
        String label = "";
        String attack;
    }

    static K k(double tick) { K k = new K(); k.tick = tick; return k; }

    /** 몸통(골반 위) 기울기: lean + = 앞으로 숙임, twist + = 가슴이 오른쪽, tilt = 옆 기울기. px/py/pz = 몸통 위치(픽셀) */
    static K body(K k, double lean, double twist, double tilt, double px, double py, double pz) {
        k.bodyRot = new Vec3(lean, twist, tilt);
        k.bodyPos = new Vec3(px, py, pz);
        return k;
    }

    /** 하체: 왼다리·오른다리 앞뒤 각(− = 앞), 골반 비틀기, 내디딤 z, 추가 높이 y */
    static K legs(K k, double left, double right, double hip, double rootZ, double rootY) {
        k.leftLeg = new Vec3(left, 0, -3);
        k.rightLeg = new Vec3(right, 0, 3);
        k.hip = hip;
        k.rootZ = rootZ;
        k.rootY = rootY;
        return k;
    }

    static K arm(K k, double x, double y, double z) { k.leftArm = new Vec3(x, y, z); return k; }

    /** 다리를 벌린 만큼 골반을 낮춰 발이 땅에 붙어 있게 */
    static double autoDrop(Vec3 l, Vec3 r) {
        double a = (Math.abs(l.x()) + Math.abs(r.x())) / 2.0;
        return -12 * (1 - Math.cos(Math.toRadians(a)));
    }

    static final Random RNG = new Random(7);
    static Pose LOCO_PREV;

    /** 칼 키 하나를 푼다. prev: 이전 키의 결과(연속성) */
    static Pose solveSword(K k, Pose prev) {
        Vec3 ra0 = prev == null ? new Vec3(-60, 0, 0) : prev.r("right_arm");
        Vec3 ri0 = prev == null ? Vec3.ZERO : prev.r("right_item");
        double[] start = {ra0.x(), ra0.y(), ra0.z(), ri0.x(), ri0.y(), ri0.z(), 0, 0, 0};
        java.util.function.ToDoubleFunction<double[]> cost = x -> {
            Pose p = build(k, x);
            RigPose rp = eval(p);
            Vec3 tip = tipOf(rp), hilt = hiltOf(rp);
            double c = 4000 * tip.distanceSq(k.tip);
            if (k.hilt != null) c += 2000 * hilt.distanceSq(k.hilt);
            else {
                Vec3 sh = rp.transformPoint(RARM, RIG.bone("right_arm").pivotPx);
                Vec3 u = k.tip.sub(sh).normalize();
                Vec3 d = tip.sub(hilt).normalize();
                c += 0.8 * (1 - d.dot(u));
            }
            // 해부학적 관절 가동범위 + 칼이 몸통을 뚫지 않게
            c += jointPenalty(x);
            c += bodyClipPenalty(hilt) + bodyClipPenalty(Vec3.lerp(hilt, tip, 0.25)) + bodyClipPenalty(rp.locator("right_fist"));
            // 양손: 왼손이 손잡이(폼멜 쪽)에 닿을 수 있게 몸통 비틀기·숙임을 함께 정한다(왼팔 길이 = 어깨~왼손잡이 목표 거리)
            if (k.twoHand) {
                Vec3 lt = rp.transformPoint(ITEM, ITEM_PIVOT).sub(tip.sub(hilt).normalize().scale(0.13));
                double dl = lt.distanceTo(rp.transformPoint(LARM, LARM_PIVOT)) - LEFT_REACH;
                c += 1000 * dl * dl;
            }
            // 손목은 덜 꺾고, 이전 키와 이어지게(연속성)
            c += 5e-5 * (x[3] * x[3] + x[4] * x[4] + x[5] * x[5]);
            c += 8e-5 * (sq(x[0] - ra0.x()) + sq(x[1] - ra0.y()) + sq(x[2] - ra0.z()));
            c += 5e-5 * (sq(x[3] - ri0.x()) + sq(x[4] - ri0.y()) + sq(x[5] - ri0.z()));
            if (k.freeBody) c += 0.002 * (x[6] * x[6] + x[7] * x[7]) + 0.01 * x[8] * x[8];
            else c += 10 * (x[6] * x[6] + x[7] * x[7] + x[8] * x[8]);
            return c;
        };
        double[] best = Minimizer.minimize(cost, start, 25, 2500, 2);
        double bestV = cost.applyAsDouble(best);
        double spread = (prev == null) ? 90.0 : 45.0;
        for (int i = 0; i < 8; i++) {
            double[] s = start.clone();
            for (int j = 0; j < 6; j++) s[j] += (RNG.nextDouble() - 0.5) * spread;
            double[] r = Minimizer.minimize(cost, s, 25, 2500, 1);
            double v = cost.applyAsDouble(r);
            if (v < bestV) { bestV = v; best = r; }
        }
        Pose p = build(k, best);
        RigPose rp = eval(p);
        if (k.twoHand) solveLeftHandOnGrip(p, rp);
        return p;
    }

    /** v 가 [min, max] 를 벗어난 만큼의 제곱(소프트 페널티) */
    static double band(double v, double min, double max) {
        if (v < min) return sq(min - v);
        if (v > max) return sq(v - max);
        return 0.0;
    }

    /** 해부학적 관절 가동범위. x[0..2] = right_arm(어깨 pitch, yaw, roll), x[3..5] = right_item(손목 pitch, yaw, roll) */
    static double jointPenalty(double[] x) {
        double p = 0.0;
        p += band(x[0], -170.0, 35.0) + band(x[1], -70.0, 70.0) + band(x[2], -65.0, 80.0);
        p += band(x[3], -80.0, 80.0) + band(x[4], -75.0, 75.0) + band(x[5], -90.0, 90.0);
        return 4.0e-3 * p;
    }

    /**
     * 점이 몸통 보호 영역(|x|<0.28, 0.65<y<1.60, −0.35<z<0.26 블록) 안에 들어간 깊이의 제곱.
     * 앞쪽 경계(z 0.26)를 몸 앞면보다 넉넉히 잡아, 팔·손잡이가 몸통 중심이나 등 뒤로 파고드는 것을 강하게 밀어낸다.
     */
    static double bodyClipPenalty(Vec3 pt) {
        double dx = 0.28 - Math.abs(pt.x());
        double dy = Math.min(pt.y() - 0.65, 1.60 - pt.y());
        double dz = 0.26 - pt.z(); // z < 0.26 이고 몸통 폭(|x| < 0.28) 안이면 강하게 밀어냄
        if (dx > 0 && dy > 0 && dz > 0 && pt.z() > -0.35) {
            double pen = Math.min(dx, Math.min(dy, dz));
            return 120.0 * pen * pen;
        }
        return 0.0;
    }

    /** 하체(골반·다리)만 넣은 자세 */
    static void lower(Pose p, K k) {
        p.rot.put("root", new Vec3(0, k.hip, 0));
        p.pos.put("root", new Vec3(0, autoDrop(k.leftLeg, k.rightLeg) + k.rootY, k.rootZ));
        p.rot.put("right_leg", k.rightLeg);
        p.rot.put("left_leg", k.leftLeg);
    }

    static Pose build(K k, double[] x) {
        Pose p = new Pose();
        lower(p, k);
        p.rot.put("body", k.bodyRot.add(x[6], x[7], 0));
        p.pos.put("body", k.bodyPos.add(0, 0, x[8]));
        p.rot.put("right_arm", new Vec3(x[0], x[1], x[2]));
        p.rot.put("right_item", new Vec3(x[3], x[4], x[5]));
        p.rot.put("left_arm", k.leftArm);
        return p;
    }

    /** 양손 동작: 왼손이 손잡이 아래쪽(폼멜 쪽)에 밀착. 왼팔도 관절 가동범위 안에서, 몸통을 파고들지 않게 */
    static void solveLeftHandOnGrip(Pose p, RigPose rp) {
        Vec3 grip = rp.transformPoint(ITEM, ITEM_PIVOT);
        Vec3 dir = tipOf(rp).sub(hiltOf(rp)).normalize();
        Vec3 target = grip.sub(dir.scale(0.13));
        Vec3 la0 = new Vec3(-60, 0, 0);
        double[] best = Minimizer.minimize(x -> {
            Pose q = p.copy();
            q.rot.put("left_arm", new Vec3(x[0], x[1], x[2]));
            RigPose r = eval(q);
            Vec3 lh = r.locator("left_hand");
            double c = 1000 * lh.distanceSq(target);
            c += 1e-5 * (x[0] * x[0] + x[1] * x[1] + x[2] * x[2]);
            c += 4.0e-3 * (band(x[0], -165.0, 30.0) + band(x[1], -75.0, 75.0) + band(x[2], -75.0, 75.0));
            c += bodyClipPenalty(r.locator("left_fist"));
            return c;
        }, new double[]{la0.x(), la0.y(), la0.z()}, 30, 2000, 3);
        p.rot.put("left_arm", new Vec3(best[0], best[1], best[2]));
    }

    /** 맨손: 주먹·발 목표로 팔·다리 풀이 */
    static Pose solveBare(K k, Pose prev) {
        Pose p = new Pose();
        lower(p, k);
        p.rot.put("body", k.bodyRot);
        p.pos.put("body", k.bodyPos);
        double[] bodyAdj = {0, 0, 0};
        String attackLoc = attackLocOf(k);
        Vec3 attackTarget = attackLoc == null ? null : attackLoc.equals("right_foot") ? k.rFoot : attackLoc.equals("right_fist") ? k.rFist : k.lFist;
        final boolean moveRoot = "right_foot".equals(attackLoc);
        final Vec3 tgt = attackTarget;
        final String loc = attackLoc;
        final Vec3 baseRoot = p.p("root");
        if (tgt != null && k.freeBody) {
            bodyAdj = Minimizer.minimize(x -> {
                Pose q = p.copy();
                q.rot.put("body", k.bodyRot.add(x[0], x[1], 0));
                if (moveRoot) q.pos.put("root", baseRoot.add(0, 0, x[2])); else q.pos.put("body", k.bodyPos.add(0, 0, x[2]));
                solveLimbs(q, k, prev);
                RigPose r = eval(q);
                return 1000 * r.locator(loc).distanceSq(tgt) + 0.002 * (x[0] * x[0] + x[1] * x[1]) + (moveRoot ? 0.0005 : 0.02) * x[2] * x[2];
            }, new double[]{0, 0, 0}, 10, 300, 1);
        }
        p.rot.put("body", k.bodyRot.add(bodyAdj[0], bodyAdj[1], 0));
        if (moveRoot) { p.pos.put("body", k.bodyPos); p.pos.put("root", baseRoot.add(0, 0, bodyAdj[2])); }
        else p.pos.put("body", k.bodyPos.add(0, 0, bodyAdj[2]));
        solveLimbs(p, k, prev);
        return p;
    }

    static void solveLimbs(Pose p, K k, Pose prev) {
        if (k.rFist != null) p.rot.put("right_arm", solveLimb(p, "right_arm", "right_fist", k.rFist, prev));
        if (k.lFist != null) p.rot.put("left_arm", solveLimb(p, "left_arm", "left_fist", k.lFist, prev));
        if (k.rFoot != null) p.rot.put("right_leg", solveLimb(p, "right_leg", "right_foot", k.rFoot, prev));
    }

    static Vec3 solveLimb(Pose p, String bone, String loc, Vec3 target, Pose prev) {
        Vec3 s = prev != null && prev.rot.containsKey(bone) ? prev.r(bone) : new Vec3(-60, 0, 0);
        double[] best = Minimizer.minimize(x -> {
            Pose q = p.copy();
            q.rot.put(bone, new Vec3(x[0], x[1], x[2]));
            RigPose r = eval(q);
            return 1000 * r.locator(loc).distanceSq(target) + 1e-4 * x[1] * x[1] + 1e-5 * (sq(x[0] - s.x()) + sq(x[2] - s.z()));
        }, new double[]{s.x(), s.y(), s.z()}, 25, 600, 1);
        return new Vec3(best[0], best[1], best[2]);
    }

    static double sq(double v) { return v * v; }

    static boolean sameTargets(K a, K b) {
        return a.tip != null && b.tip != null && a.tip.distanceTo(b.tip) < 1e-9
                && (a.hilt == null ? b.hilt == null : b.hilt != null && a.hilt.distanceTo(b.hilt) < 1e-9)
                && a.bodyRot.distanceTo(b.bodyRot) < 1e-9 && a.bodyPos.distanceTo(b.bodyPos) < 1e-9 && a.twoHand == b.twoHand
                && a.hip == b.hip && a.rootZ == b.rootZ && a.rootY == b.rootY
                && a.leftLeg.distanceTo(b.leftLeg) < 1e-9 && a.rightLeg.distanceTo(b.rightLeg) < 1e-9;
    }

    static String attackLocOf(K k) {
        if (k.attack != null) return k.attack;
        if (k.rFoot != null) return "right_foot";
        if (k.rFist != null && k.lFist == null) return "right_fist";
        if (k.lFist != null && k.rFist == null) return "left_fist";
        return null;
    }

    // ---------------- 클립 작성 ----------------
    static final Map<String, Map<Double, Pose>> solved = new LinkedHashMap<>();

    static void writePose(JsonOut.ClipOut c, double tick, Pose p) {
        for (Map.Entry<String, Vec3> e : p.rot.entrySet()) c.rot(e.getKey(), tick, e.getValue());
        for (Map.Entry<String, Vec3> e : p.pos.entrySet()) c.pos(e.getKey(), tick, e.getValue());
    }

    /** 같은 뼈 목록을 모든 키에 채움(빠진 뼈는 0) */
    static void normalize(List<Pose> poses) {
        java.util.Set<String> rb = new java.util.LinkedHashSet<>(), pb = new java.util.LinkedHashSet<>();
        for (Pose p : poses) { rb.addAll(p.rot.keySet()); pb.addAll(p.pos.keySet()); }
        for (Pose p : poses) {
            for (String b : rb) p.rot.putIfAbsent(b, Vec3.ZERO);
            for (String b : pb) p.pos.putIfAbsent(b, Vec3.ZERO);
        }
    }

    static Map<Double, Pose> sword(JsonOut.Anim anim, String name, double total, boolean loop, Pose startPose, Pose endPose, K... keys) {
        JsonOut.ClipOut c = anim.clip(name, total, loop);
        Map<Double, Pose> out = new java.util.TreeMap<>();
        List<Pose> all = new ArrayList<>();
        Pose prev = startPose;
        K lastK = null;
        if (startPose != null) { out.put(0.0, startPose.copy()); }
        for (K k : keys) {
            Pose p;
            if (k.fixed != null) p = k.fixed.copy();
            else if (k.tip != null && lastK != null && prev != null && sameTargets(k, lastK)) p = prev.copy(); // 유지 구간: 같은 자세
            else if (k.tip != null) p = solveSword(k, prev);
            else p = solveBare(k, prev);
            out.put(k.tick, p);
            prev = p;
            lastK = k;
            if (k.tip != null) {
                RigPose rp = eval(p);
                double err = tipOf(rp).distanceTo(k.tip);
                double herr = k.hilt == null ? 0 : hiltOf(rp).distanceTo(k.hilt);
                report.add(String.format(java.util.Locale.ROOT, "%-24s 틱 %5.1f 칼끝 오차 %.3f%s %s", name, k.tick, err,
                        k.hilt == null ? "" : String.format(java.util.Locale.ROOT, " / 손잡이 오차 %.3f", herr), k.label));
            }
            String loc = attackLocOf(k);
            if (k.tip == null && k.fixed == null && loc != null) {
                Vec3 bt = loc.equals("right_foot") ? k.rFoot : loc.equals("right_fist") ? k.rFist : k.lFist;
                RigPose rp = eval(p);
                report.add(String.format(java.util.Locale.ROOT, "%-24s 틱 %5.1f %s 오차 %.3f", name, k.tick, loc, rp.locator(loc).distanceTo(bt)));
            }
        }
        if (endPose != null) out.put(total, endPose.copy());
        all.addAll(out.values());
        normalize(all);
        unwrapPoses(all);
        for (Map.Entry<Double, Pose> e : out.entrySet()) writePose(c, e.getKey(), e.getValue());
        solved.put(name, out);
        return out;
    }

    /** 각도를 (−180, 180] 범위로 */
    static double wrapDeg(double d) {
        d = d % 360.0;
        if (d > 180.0) d -= 360.0;
        if (d < -180.0) d += 360.0;
        return d;
    }

    /** 시간 순서대로 각 뼈의 오일러 각이 직전 키와 180도 넘게 벌어지지 않게 최단 경로로 언래핑(역회전 방지) */
    static void unwrapPoses(List<Pose> poses) {
        if (poses.size() < 2) return;
        Pose prev = poses.get(0);
        for (int i = 1; i < poses.size(); i++) {
            Pose curr = poses.get(i);
            for (String b : curr.rot.keySet()) {
                Vec3 pr = prev.r(b);
                Vec3 cr = curr.r(b);
                curr.rot.put(b, new Vec3(
                        pr.x() + wrapDeg(cr.x() - pr.x()),
                        pr.y() + wrapDeg(cr.y() - pr.y()),
                        pr.z() + wrapDeg(cr.z() - pr.z())
                ));
            }
            prev = curr;
        }
    }

    /** 생성한 클립의 t 시각 자세(콤보 연결용) */
    static Pose sampleSolved(String clip, double t) {
        Map<Double, Pose> m = solved.get(clip);
        List<Double> ticks = new ArrayList<>(m.keySet());
        Pose out = new Pose();
        Pose any = m.values().iterator().next();
        for (String b : any.rot.keySet()) {
            List<AnimLibrary.Key> keys = new ArrayList<>();
            for (double tk : ticks) keys.add(new AnimLibrary.Key(tk, m.get(tk).r(b), false));
            out.rot.put(b, new AnimLibrary.Channel(keys).sample(t));
        }
        for (String b : any.pos.keySet()) {
            List<AnimLibrary.Key> keys = new ArrayList<>();
            for (double tk : ticks) keys.add(new AnimLibrary.Key(tk, m.get(tk).p(b), false));
            out.pos.put(b, new AnimLibrary.Channel(keys).sample(t));
        }
        return out;
    }

    static Vec3 v(double x, double y, double z) { return new Vec3(x, y, z); }

    static K tip(K k, double x, double y, double z) { k.tip = v(x, y, z); return k; }
    static K hilt(K k, double x, double y, double z) { k.hilt = v(x, y, z); return k; }

    /** 손잡이 + 칼 방향으로 칼끝(검 길이 그대로) */
    static K hiltDir(K k, double hx, double hy, double hz, double dx, double dy, double dz) {
        Vec3 h = v(hx, hy, hz), d = v(dx, dy, dz).normalize();
        k.hilt = h;
        k.tip = h.add(d.scale(BLADE));
        return k;
    }

    /** 옛 0.80블록 검 기준 칼끝 좌표 → 1.15블록 검 기준(오른쪽 어깨에서 같은 방향, 거리 비례). 바닥 아래로는 안 감 */
    static final Vec3 SHOULDER = v(0.31, 1.40, 0.0);
    static final double REACH_SCALE = 1.20;
    static K tipS(K k, double x, double y, double z) {
        Vec3 t = SHOULDER.add(v(x, y, z).sub(SHOULDER).scale(REACH_SCALE));
        k.tip = v(t.x(), Math.max(0.30, t.y()), t.z());
        return k;
    }

    /** 공통 하체 자세 묶음 */
    static Pose withLower(Pose p, double left, double right, double hip, double rootZ, double rootY) {
        Pose q = p.copy();
        K k = legs(new K(), left, right, hip, rootZ, rootY);
        lower(q, k);
        return q;
    }

    // ---------------- 모든 플레이어 모션 ----------------
    static JsonObject animations() {
        JsonOut.Anim a = new JsonOut.Anim();

        // ===== 중단 자세(02번 2.1): 왼발 앞 스탠스, 2초 주기 호흡(골반 오르내림 + 칼끝 ±0.02)
        // 손잡이는 몸 정면 약간 오른쪽 앞, 칼끝은 앞쪽 위로 조준점을 겨눔. 왼손은 손잡이 아래를 받침(양손)
        K idle0 = hiltDir(k(0), 0.16, 1.02, 0.48, -0.02, 0.38, 0.92);
        idle0.twoHand = true;
        idle0.label = "중단 자세";
        Pose IDLE = solveSword(idle0, null);
        K idle1 = hiltDir(k(20), 0.16, 1.04, 0.48, -0.02, 0.40, 0.92);
        idle1.twoHand = true;
        idle1.rootY = 0.35;
        idle1.bodyRot = v(-1.5, STANCE_TWIST, 0);
        Pose IDLE_UP = solveSword(idle1, IDLE);
        LOCO_PREV = IDLE;
        sword(a, "idle_chudan", 40, true, null, null, fixed(0, IDLE), fixed(20, IDLE_UP), fixed(40, IDLE));
        report.add(String.format(java.util.Locale.ROOT, "idle_chudan 칼끝 %s 손잡이 %s", tipOf(eval(IDLE)), hiltOf(eval(IDLE))));

        // ===== 걷기(20틱 = 두 걸음): 다리 ±24°, 골반 비틀기 ±6°, 가슴 반대로 ±8°, 오르내림, 왼팔 흔들기, 칼끝은 조금씩 흔들림
        Pose W0 = walkKey(0, 24, -24, -6, 8, -0.3, -28, 0.00);
        Pose W1 = walkKey(5, 4, -4, 0, 0, 0.55, -18, 0.03);
        Pose W2 = walkKey(10, -24, 24, 6, -8, -0.3, -8, 0.00);
        Pose W3 = walkKey(15, -4, 4, 0, 0, 0.55, -18, 0.03);
        sword(a, "walk_stance", 20, true, null, null, fixed(0, W0), fixed(5, W1), fixed(10, W2), fixed(15, W3), fixed(20, W0));
        // ===== 달리기(12틱): 다리 ±42°, 상체 16° 숙임, 골반 ±10°, 검은 오른쪽 허리~어깨 옆에 단단히 고정(나폴거리지 않게)
        // 오른손은 오른쪽 허리 옆, 칼날은 허리~어깨 옆으로 세워 칼끝이 어깨 뒤 위(바닥·몸통에 닿지 않게). 한 번만 풀어 모든 걸음에 고정
        K rg = legs(hiltDir(k(0), 0.40, 0.95, 0.22, 0.08, 0.85, -0.52), 6, -6, 0, 0, 1.0);
        rg.bodyRot = v(16, 0, 0);
        rg.leftArm = v(-10, 0, -12);
        rg.freeBody = false;
        rg.label = "달리기 파지(고정)";
        Pose rgp = solveSword(rg, IDLE);
        RUN_ARM = rgp.r("right_arm");
        RUN_ITEM = rgp.r("right_item");
        report.add(String.format(java.util.Locale.ROOT, "run_stance 고정 파지 오른팔 %s 손목 %s 칼끝 %s", RUN_ARM, RUN_ITEM, tipOf(eval(rgp))));
        Pose R0 = runKey(0, 42, -42, -10, 12, -0.6, -45);
        Pose R1 = runKey(3, 6, -6, 0, 0, 1.0, -10);
        Pose R2 = runKey(6, -42, 42, 10, -12, -0.6, 25);
        Pose R3 = runKey(9, -6, 6, 0, 0, 1.0, -10);
        sword(a, "run_stance", 12, true, null, null, fixed(0, R0), fixed(3, R1), fixed(6, R2), fixed(9, R3), fixed(12, R0));
        Pose RUN = R1;
        Pose WALK = W1;

        // ===== MO-01 발도 10틱: 몸을 왼쪽으로 틀어 왼쪽 허리 손잡이를 잡음 → 칼집 방향으로 뽑아 → 크게 돌려 중단(발은 제자리 → 스탠스로)
        K d0 = legs(body(hiltDir(k(0), -0.20, 0.92, 0.22, 0, -0.5, -0.866), 10, -28, 0, 0, 0, 0), -4, 4, -10, 0, -0.6);
        arm(d0, -15, 0, 15);
        K d3 = legs(body(hiltDir(k(3), -0.02, 1.20, 0.42, -0.25, 0.25, -0.93), 6, -18, 0, 0, 0, 0), -6, 6, -6, 0, -0.4);
        arm(d3, -10, 0, 12);
        K d6 = legs(body(tip(k(6), 0.70, 2.25, 0.75), -2, 12, 0, 0, 0, 0), -12, 10, 4, 0, 0);
        K d8 = legs(body(tip(k(8), 0.35, 1.95, 1.25), 0, 4, 0, 0, 0, 0), STANCE_L, STANCE_R, STANCE_HIP, 0, 0);
        sword(a, "draw", 10, false, null, IDLE, d0, d3, d6, d8);
        // ===== MO-02 납도 12틱(역순)
        K s0 = legs(body(tip(k(3), 0.70, 2.25, 0.75), -2, 12, 0, 0, 0, 0), -12, 10, 4, 0, 0);
        K s1 = legs(body(hiltDir(k(7), -0.02, 1.20, 0.42, -0.25, 0.25, -0.93), 6, -18, 0, 0, 0, 0), -6, 6, -6, 0, -0.4);
        arm(s1, -10, 0, 12);
        K s2 = legs(body(hiltDir(k(12), -0.20, 0.92, 0.22, 0, -0.5, -0.866), 10, -28, 0, 0, 0, 0), -4, 4, -10, 0, -0.6);
        arm(s2, -15, 0, 15);
        sword(a, "sheathe", 12, false, IDLE, null, s0, s1, s2);

        // ===== MO-06 베기 1타: 위에서 아래로 내려베기(머리 위로 치켜듦 → 앞발 내디디며 체중을 실어 대각선 아래로)
        // 준비 5 / 유효 4 / 회복 8 = 17
        // 양손으로 머리 위에서 조준점을 향해 폭발적으로 내리벤 뒤 멈춤. 손잡이는 항상 몸 앞(z 0.38~0.82)이라 팔이 몸통을 뚫지 않음.
        // 손잡이~칼끝 거리 = 칼날 길이(1.15)가 되도록 유효 구간 키(a3, a6, a7, a7_ft)의 손잡이를 칼 방향 그대로 보정(칼끝 체크포인트 0.08 이내).
        // 회복 키 a8 도 같은 이유로 손잡이를 허리 앞(-0.08, 1.22, 0.45)에 두고 칼끝을 같은 방향 1.15블록에 둠(손이 몸통을 파고들지 않게)
        K a1 = legs(body(hilt(tip(k(2), 0.45, 2.50, 0.05), 0.25, 1.55, 0.42), -4, 20, 0, 0, 0, -0.4), -18, 14, 12, -1.0, 0); a1.twoHand = true;
        K a2 = legs(body(hilt(tip(k(4), 0.25, 2.62, -0.45), 0.22, 1.78, 0.38), -8, 26, 0, 0, 0, -0.6), -18, 16, 15, -1.5, 0); a2.twoHand = true; a2.label = "1타 치켜듦";
        K a3 = legs(body(hilt(tip(k(5), 0.45, 2.70, 0.35), 0.19, 1.59, 0.50), -4, 22, 0, 0, 0, -0.3), -20, 16, 12, -0.5, 0); a3.twoHand = true;
        K a4 = legs(body(hilt(tip(k(6), 0.35, 2.20, 1.45), 0.16, 1.48, 0.62), 6, 8, 0, 0, 0, 0.4), -26, 20, 5, 1.5, -0.2); a4.twoHand = true;
        K a5 = legs(body(hilt(tip(k(7), 0.10, 1.25, 1.95), 0.04, 1.15, 0.82), 18, -8, 0, 0, 0, 1.0), -32, 26, -5, 4.0, -0.5); a5.twoHand = true;
        K a6 = legs(body(hilt(tip(k(8), -0.25, 0.55, 1.55), -0.05, 0.99, 0.51), 24, -18, 0, 0, 0, 1.1), -34, 28, -10, 5.5, -0.7); a6.twoHand = true;
        K a7 = legs(body(hilt(tip(k(9), -0.45, 0.35, 0.90), -0.14, 1.35, 0.42), 26, -22, 0, 0, 0, 1.1), -34, 28, -12, 5.5, -0.7); a7.twoHand = true;
        K a7_ft = legs(body(hilt(tip(k(10.5), -0.48, 0.32, 0.82), -0.15, 1.34, 0.40), 27, -24, 0, 0, 0, 1.15), -34, 28, -13, 5.6, -0.75); a7_ft.twoHand = true;
        K a8 = legs(body(hilt(tip(k(13), -0.43, 0.34, 1.10), -0.08, 1.22, 0.45), 18, -16, 0, 0, 0, 0.8), -30, 24, -8, 5.0, -0.4); a8.twoHand = true;
        sword(a, "slash_1", 17, false, IDLE, IDLE, a1, a2, a3, a4, a5, a6, a7, a7_ft, a8);
        clipMarkers(a, "slash_1", 5, 9, 11, 9);

        // ===== MO-07 베기 2타: 아래 왼쪽에서 가운데를 지나 위 오른쪽으로 올려베기(손목을 뒤집고, 웅크렸다 일어서며 오른발을 내디딤)
        // 1타 회복 2틱째(틱 11) 자세에서 시작. 준비 4 / 유효 4 / 회복 8 = 16
        Pose s2start = sampleSolved("slash_1", 11);
        // 틱 2: 손목·어깨를 돌려 반대쪽 칼날이 위 대각선을 향하게 감아쥠(한손) → 틱 3~4: 양손으로 단단히 쥐고 몸을 일으키며 오른발 내디딤 → 올려베기
        // 유효 구간 키 b5, b6(+ b6_ft)는 손잡이~칼끝 = 칼날 길이(1.15)가 되도록 손잡이를 칼 방향 그대로 보정
        K b0 = legs(body(hilt(tip(k(2), -0.75, 0.38, 0.45), -0.22, 0.86, 0.52), 24, -32, -6, 0, 0, 0.8), -32, 26, -13, 4.8, -1.2);
        b0.twoHand = false; // 손목과 어깨를 돌려 칼날 방향을 위로 뒤집는 순간
        arm(b0, -35, 20, -10);
        K b1 = legs(body(hilt(tip(k(3), -0.95, 0.40, 0.25), -0.30, 0.85, 0.55), 22, -36, -8, 0, 0, 0.6), -30, 26, -14, 4.5, -1.5);
        b1.twoHand = true; // 양손 파지 완료 후 대기 자세
        b1.label = "2타 낮은 왼쪽(손목 뒤집고 양손 파지)";
        K b2 = legs(body(hilt(tip(k(4), -0.95, 0.50, 1.05), -0.28, 0.82, 0.62), 18, -28, -5, 0, 0, 0.6), -26, 18, -10, 5.0, -1.3); b2.twoHand = true;
        K b3 = legs(body(hilt(tip(k(5), -0.35, 0.95, 1.85), -0.10, 1.00, 0.78), 10, -10, 0, 0, 0, 0.8), -16, 4, -2, 5.6, -0.8); b3.twoHand = true;
        K b4 = legs(body(hilt(tip(k(6), 0.45, 1.75, 1.75), 0.14, 1.28, 0.76), 0, 10, 4, 0, 0, 0.8), -4, -10, 5, 6.2, -0.2); b4.twoHand = true;
        K b5 = legs(body(hilt(tip(k(7), 0.95, 2.45, 1.00), 0.32, 1.57, 0.62), -6, 24, 6, 0, 0, 0.6), 8, -20, 10, 6.6, 0.3); b5.twoHand = true;
        K b6 = legs(body(hilt(tip(k(8), 1.00, 2.75, 0.35), 0.38, 1.78, 0.44), -10, 32, 6, 0, 0, 0.5), 14, -24, 14, 6.6, 0.5); b6.twoHand = true;
        K b6_ft = legs(body(hilt(tip(k(9.5), 0.98, 2.78, 0.28), 0.39, 1.80, 0.40), -11, 34, 6, 0, 0, 0.55), 15, -24, 15, 6.5, 0.5); b6_ft.twoHand = true;
        K b7 = legs(body(hilt(tip(k(12), 0.75, 2.25, 0.45), 0.25, 1.48, 0.45), -6, 24, 3, 0, 0, 0.4), 10, -18, 10, 5.0, 0.2); b7.twoHand = true;
        sword(a, "slash_2", 16, false, s2start, IDLE, b0, b1, b2, b3, b4, b5, b6, b6_ft, b7);
        clipMarkers(a, "slash_2", 4, 8, 11, 8);

        // ===== MO-08 베기 3타(마무리): 오른쪽 뒤로 크게 감았다가 왼발을 내디디며 가슴 높이 수평으로 크게 휩쓸기
        // 2타 회복 3틱째(틱 11)에서 시작. 준비 7 / 유효 4 / 회복 11 = 22
        Pose s3start = sampleSolved("slash_2", 11);
        // 처음부터 끝까지 양손. 오른쪽 뒤로 허리를 깊게 감았다가 골반·허리 회전으로 조준점 정면을 가로로 묵직하게 휩쓸기
        K c1 = legs(body(hilt(tip(k(3), 1.05, 1.75, -0.35), 0.48, 1.35, 0.35), 0, 45, 0, 0, 0, 0), 12, -18, 20, 3.0, -0.5); c1.twoHand = true;
        K c2 = legs(body(hilt(tip(k(6), 1.10, 1.50, -0.85), 0.52, 1.30, 0.22), -3, 55, 0, 0, 0, -0.4), 10, -16, 25, 3.0, -0.8); c2.twoHand = true; c2.label = "3타 양손 깊게 감기";
        K c3 = legs(body(hilt(tip(k(7), 1.55, 1.40, 0.45), 0.48, 1.32, 0.48), 2, 46, 0, 0, 0, 0), 6, -10, 22, 3.5, -0.9); c3.twoHand = true;
        K c4 = legs(body(hilt(tip(k(8), 1.10, 1.35, 1.55), 0.32, 1.28, 0.72), 8, 22, 0, 0, 0, 0.5), -8, 2, 10, 5.0, -1.1); c4.twoHand = true;
        K c5 = legs(body(hilt(tip(k(9), 0.00, 1.30, 2.00), 0.00, 1.25, 0.85), 12, -4, 0, 0, 0, 1.0), -22, 18, -6, 7.0, -1.4); c5.twoHand = true;
        K c6 = legs(body(hilt(tip(k(10), -1.15, 1.30, 1.45), -0.30, 1.25, 0.72), 12, -32, 0, 0, 0, 1.0), -30, 26, -20, 8.0, -1.5); c6.twoHand = true;
        K c7 = legs(body(hilt(tip(k(11), -1.55, 1.35, 0.35), -0.45, 1.28, 0.45), 10, -52, 0, 0, 0, 0.8), -32, 28, -26, 8.0, -1.5); c7.twoHand = true;
        K c7_ft = legs(body(hilt(tip(k(13.0), -1.58, 1.28, 0.22), -0.46, 1.26, 0.42), 11, -56, 0, 0, 0, 0.75), -31, 27, -28, 7.8, -1.4); c7_ft.twoHand = true;
        K c8 = legs(body(hilt(tip(k(16), -1.25, 1.12, 0.50), -0.35, 1.15, 0.45), 10, -40, 0, 0, 0, 0.6), -28, 24, -18, 7.0, -1.0); c8.twoHand = true;
        sword(a, "slash_3", 22, false, s3start, IDLE, c1, c2, c3, c4, c5, c6, c7, c7_ft, c8);
        clipMarkers(a, "slash_3", 7, 11, -1, 17);
        a.clipsOut.get("slash_3").marker(0, "heavy");

        // ===== MO-09 찌르기: 오른 허리로 칼을 당겼다가(골반 오른쪽으로 감기) 왼발을 크게 내디디며 런지. 준비 4 / 유효 3 / 회복 9 = 16
        K t1 = legs(body(hilt(tip(k(3), 0.20, 1.38, 0.95), 0.32, 1.15, -0.18), -2, 30, 0, 0, 0, -0.6), -14, 16, 15, -1.5, 0);
        arm(t1, -40, 0, -10);
        K t2 = legs(body(tip(k(4), 0.12, 1.40, 1.35), 6, 10, 0, 0, 0, 0.4), -24, 24, 5, 2.0, -0.4);
        arm(t2, -10, 0, -15);
        K t3 = legs(body(tip(k(5), 0.06, 1.40, 1.95), 14, -10, 0, 0, 0, 1.0), -36, 32, -5, 6.0, -0.8);
        arm(t3, 15, 0, -20);
        K t4 = legs(body(tip(k(6), 0.00, 1.40, 2.45), 18, -20, 0, 0, 0, 1.2), -40, 34, -10, 8.0, -1.0);
        arm(t4, 25, 0, -25);
        K t5 = legs(body(tip(k(7), 0.00, 1.40, 2.45), 18, -20, 0, 0, 0, 1.2), -40, 34, -10, 8.0, -1.0);
        arm(t5, 25, 0, -25);
        sword(a, "thrust", 16, false, IDLE, IDLE, t1, t2, t3, t4, t5);
        clipMarkers(a, "thrust", 4, 7, -1, 7);

        // ===== MO-10 구르기 베기: 낮게 웅크린 채 수평 / 3·3·8
        K[] rsk = {
                body(tipS(k(2), -0.95, 0.70, 0.90), 25, -40, 0, 0, -1, 0), body(tipS(k(3), -0.90, 0.60, 1.30), 25, -30, 0, 0, -1, 0),
                body(tipS(k(4), -0.30, 0.60, 1.30), 25, -10, 0, 0, -1, 0), body(tipS(k(5), 0.30, 0.60, 1.30), 25, 10, 0, 0, -1, 0),
                body(tipS(k(6), 0.90, 0.60, 1.30), 25, 30, 0, 0, -1, 0)};
        double[] rsHip = {-15, -10, -3, 5, 12};
        for (int i = 0; i < rsk.length; i++) legs(rsk[i], -40, 30, rsHip[i], 1 + i * 0.6, -2.0);
        sword(a, "roll_slash", 14, false, null, IDLE, rsk);
        clipMarkers(a, "roll_slash", 3, 6, -1, 6);

        // ===== MO-11 달리기 베기: 1타 경로를 달리며(몸 전진은 실제 이동) 4·4·10. 양손 + 몸 앞으로 뻗은 손잡이로 호쾌하게
        double[][] rsl = {{3, 0.55, 2.15, -0.25, 0, 35}, {4, 0.90, 2.00, 0.60, 4, 25}, {5, 0.60, 1.65, 1.45, 8, 8}, {6, -0.10, 1.10, 1.65, 10, -12}, {7, -0.80, 0.70, 1.10, 12, -28}, {8, -1.00, 0.50, 0.40, 12, -35}};
        List<K> rslK = new ArrayList<>();
        for (int i = 0; i < rsl.length; i++) {
            double[] r = rsl[i];
            K kk = body(tipS(k(r[0]), r[1], r[2], r[3]), 10 + r[4], r[5], 0, 0, 0, 0);
            kk.twoHand = true;
            double f = i / (double) (rsl.length - 1);
            hilt(kk, 0.25 - 0.50 * f, 1.45 - 0.35 * f, 0.55 + 0.25 * Math.sin(Math.PI * f));
            legs(kk, -30 + 10 * f, 34 - 8 * f, 10 - 22 * f, 2 * f, -1.0);
            rslK.add(kk);
        }
        sword(a, "run_slash", 18, false, RUN, IDLE, rslK.toArray(new K[0]));
        clipMarkers(a, "run_slash", 4, 8, -1, 8);

        // ===== MO-12 대시 베기: 오른쪽 → 왼쪽 수평 / 3·4·10. 안으로 말리지 않게 양손 + 앞으로 깊게 뻗은 손잡이(z 0.45~0.85)
        // {틱, 칼끝 x, y, z, 가슴 비틀기, 손잡이 x, y, z}
        double[][] dsl = {
                {2, 1.15, 1.45, 0.45, 42, 0.45, 1.28, 0.45},
                {3, 1.10, 1.38, 1.55, 28, 0.35, 1.25, 0.68},
                {4, 0.35, 1.32, 1.95, 6, 0.10, 1.22, 0.85},
                {5, -0.45, 1.28, 1.90, -16, -0.15, 1.20, 0.82},
                {6, -1.15, 1.25, 1.45, -34, -0.35, 1.18, 0.65},
                {7, -1.35, 1.22, 0.75, -45, -0.42, 1.16, 0.48}
        };
        List<K> dslK = new ArrayList<>();
        for (int i = 0; i < dsl.length; i++) {
            double[] r = dsl[i];
            K kk = body(hilt(tip(k(r[0]), r[1], r[2], r[3]), r[5], r[6], r[7]), 16, r[4], 0, 0, 0, 0.6);
            kk.twoHand = true;
            double f = i / (double) (dsl.length - 1);
            legs(kk, -36, 32, 20 - 40 * f, 2.5 + 3.0 * f, -1.5);
            dslK.add(kk);
        }
        sword(a, "dash_slash", 17, false, RUN, IDLE, dslK.toArray(new K[0]));
        clipMarkers(a, "dash_slash", 3, 7, -1, 7);

        // ===== MO-13 점프 내려베기: 양손으로 머리 위에서 내려찍음 4·4·12
        // 틱 3~4.5 머리 위에서 묵직하게 힘을 모음 → 틱 5~8 지면까지 깊게 내리찍고 무릎을 굽혀 받음. 손잡이는 항상 몸 앞
        // {틱, 칼끝 x, y, z(옛 검 기준), 상체 숙임, 몸통 높이(px)}
        double[][] js = {{3, 0.10, 2.60, -0.50, -10, 0}, {4, 0.08, 2.65, -0.35, -10, 0}, {4.5, 0.05, 2.65, 0.10, -8, 0},
                {5, 0.00, 2.10, 1.40, 4, 0}, {6, 0.00, 1.10, 1.80, 18, -1}, {7, 0.00, 0.30, 1.40, 30, -2.5}, {8, 0.00, 0.12, 1.15, 34, -2.5}};
        List<K> jsK = new ArrayList<>();
        for (int i = 0; i < js.length; i++) {
            double[] r = js[i];
            K kk = body(tipS(k(r[0]), r[1], r[2], r[3]), r[4], 5 - i, 0, 0, r[5], 0);
            kk.twoHand = true;
            double f = i / (double) (js.length - 1);
            hilt(kk, 0.0, 1.75 - 0.75 * f, 0.45 + 0.30 * Math.sin(Math.PI * f));
            legs(kk, -50 + 20 * f, -20 + 45 * f, 0, 1.5 * f, -1.6 * f);
            jsK.add(kk);
        }
        sword(a, "jump_slash", 20, false, IDLE, IDLE, jsK.toArray(new K[0]));
        clipMarkers(a, "jump_slash", 4, 8, -1, 20);
        a.clipsOut.get("jump_slash").marker(0, "heavy");

        // ===== MO-14 한손 막기 (03번 3.1): 손잡이 (+0.25, 1.15, 0.45), 칼 방향 = 옛 칼끝 (−0.25, 1.95, 0.55) 방향, 위·아래 ±0.4
        for (String[] h : new String[][]{{"mid", "0"}, {"high", "0.4"}, {"low", "-0.4"}}) {
            double dy = Double.parseDouble(h[1]);
            K bk = legs(hiltDir(k(0), 0.25, 1.15 + dy, 0.45, -0.50, 0.80, 0.10), -18, 18, 10, -0.5, -0.4);
            bk.bodyRot = v(4, 0, 0);
            Pose bp = solveSword(bk, IDLE);
            sword(a, "block_one_" + h[0], 3, false, IDLE, null, fixed(3, bp));
        }
        // MO-15 전신 막기: 손잡이 (+0.45, 1.25, 0.40), 칼 수평 왼쪽. 위 = 머리 위, 아래 = 허리
        for (String[] h : new String[][]{{"mid", "0"}, {"high", "0.75"}, {"low", "-0.38"}}) {
            double dy = Double.parseDouble(h[1]);
            K fk = legs(hiltDir(k(3), 0.45, 1.25 + dy, 0.40, -0.85, 0.05, 0.10), -24, 22, 6, -0.8, -0.8);
            fk.bodyRot = v(6, -6, 0);
            fk.twoHand = true;
            Pose bp = solveSword(fk, IDLE);
            sword(a, "block_full_" + h[0], 3, false, IDLE, null, fixed(3, bp));
        }

        // ===== MO-16 막기 밀림 / 가드 붕괴(뒤로 밀리며 뒷발로 버팀)
        Pose pushed = withLower(IDLE, -6, 22, 6, -2.5, -0.5); pushed.rot.put("body", v(-12, STANCE_TWIST, 0));
        sword(a, "guard_push", 8, false, IDLE, IDLE, fixed(3, pushed));
        Pose broken = withLower(IDLE, 8, 26, 0, -3, -1); broken.rot.put("right_arm", v(-170, 20, 30)); broken.rot.put("body", v(-25, 10, 0));
        sword(a, "guard_break", 16, false, IDLE, null, fixed(4, broken), fixed(16, broken));

        // ===== MO-17 받아넘기기 4틱: 칼로 상대 무기를 바깥으로 흘리며 골반을 돌림
        K dfk = legs(tipS(k(0), -0.60, 1.60, 1.10), -18, 16, -12, 0.5, -0.4);
        dfk.bodyRot = v(4, -20, 0);
        Pose defl = solveSword(dfk, IDLE);
        sword(a, "deflect", 4, false, IDLE, IDLE, fixed(2, defl));
        // ===== MO-18 동힘 휘청(2+4) / 밀림(10)
        Pose stag = withLower(IDLE, -8, 18, 2, -1.5, -0.4); stag.rot.put("body", v(-8, -8, 0));
        sword(a, "parry_stun", 6, false, IDLE, IDLE, fixed(2, stag));
        Pose recoil = withLower(IDLE, 0, 26, -6, -3, -0.8); recoil.rot.put("body", v(-15, 12, 0)); recoil.rot.put("right_arm", v(-130, 25, 35));
        sword(a, "recoil", 10, false, IDLE, IDLE, fixed(3, recoil));

        // ===== MO-19 대시(8): 웅크려 뒷발로 땅을 박참(0) → 상체를 숙이고 뒷다리를 길게 뻗어 추진(2~5) → 앞발로 착지하며 브레이크(8)
        // 검은 오른쪽 허리 뒤에 단단히 고정(몸통 관통 방지) / 대시→점프 연결(2)
        // 검 자세는 칼끝이 오른쪽 허리 뒤 아래로 가게 풀어서 고정(바닥·몸통을 뚫지 않게)
        Pose dashPush = dashHold(-28, 18, -6, -0.5, -2.2, v(28, -8, 0), v(30, 0, -15));
        Pose dashGlide = dashHold(-42, 44, 4, 2.5, -1.8, v(24, 6, 0), v(-45, 0, -15));

        Pose dashEnd = withLower(WALK, -24, 22, 6, 1.0, -1.2);
        dashEnd.rot.put("body", v(12, 4, 0));
        dashEnd.rot.put("right_arm", IDLE.r("right_arm"));
        dashEnd.rot.put("right_item", IDLE.r("right_item"));
        sword(a, "dash", 8, false, null, null, fixed(0, dashPush), fixed(2, dashGlide), fixed(5, dashGlide), fixed(8, dashEnd));
        sword(a, "dash_jump", 2, false, dashGlide, null, fixed(2, withLower(dashGlide, -40, -10, 0, 0, 0)));
        // ===== MO-20 구르기 6 + 일어남 6 (몸이 한 바퀴, 다리를 접고 굴러 한쪽 무릎으로 일어남)
        Pose rollA = IDLE.copy(); rollA.rot.put("body", v(10, 0, 0)); rollA.pos.put("root", v(0, -2, 0)); rollA.rot.put("right_leg", v(-60, 0, 0)); rollA.rot.put("left_leg", v(-60, 0, 0));
        Pose rollB = rollA.copy(); rollB.rot.put("body", v(120, 0, 0)); rollB.pos.put("body", v(0, -5, 0));
        Pose rollC = rollA.copy(); rollC.rot.put("body", v(240, 0, 0)); rollC.pos.put("body", v(0, -5, 0));
        Pose rollD = rollA.copy(); rollD.rot.put("body", v(360, 0, 0)); rollD.pos.put("body", v(0, -2, 0));
        Pose rise = withLower(IDLE, -40, 30, 0, 0, -2.5); rise.rot.put("body", v(375, 0, 0));
        sword(a, "roll", 12, false, null, null, fixed(0, rollA), fixed(2, rollB), fixed(4, rollC), fixed(6, rollD), fixed(9, rise), fixed(12, withLower(IDLE, STANCE_L, STANCE_R, STANCE_HIP, 0, 0)));

        // ===== MO-21 피격 경직(가벼움 6 / 무거움 10) / 임계 경직 25 — 뒤로 휘청이며 뒷발로 버팀
        Pose hitL = withLower(IDLE, -6, 18, 0, -1, -0.3); hitL.rot.put("body", v(-10, 6, 0));
        sword(a, "hit_light", 6, false, IDLE, IDLE, fixed(2, hitL));
        Pose hitH = withLower(IDLE, 0, 28, -6, -2.5, -0.8); hitH.rot.put("body", v(-20, 10, 0)); hitH.pos.put("body", v(0, 0, -1));
        sword(a, "hit_heavy", 10, false, IDLE, IDLE, fixed(3, hitH));
        Pose crit = withLower(IDLE, -30, 30, 0, 0, -2.5); crit.rot.put("body", v(25, 0, 0)); crit.rot.put("right_arm", v(-10, 0, 10)); crit.pos.put("body", v(0, -1.0, 0));
        sword(a, "stagger_critical", 25, false, IDLE, IDLE, fixed(4, crit), fixed(21, crit));

        // ===== MO-22 쓰러짐 → 그로기(누움) → 일어남 → 자세 회복
        Pose down = IDLE.copy(); down.rot.put("body", v(-90, 0, 0)); down.pos.put("body", v(0, -10, -6)); down.rot.put("right_leg", v(-90, 0, 0)); down.rot.put("left_leg", v(-90, 0, 0)); down.rot.put("right_arm", v(-170, 0, 20)); down.pos.put("root", v(0, 0, 0)); down.rot.put("root", Vec3.ZERO);
        sword(a, "knockdown_fall", 6, false, IDLE, null, fixed(6, down));
        sword(a, "knockdown_lie", 20, true, null, null, fixed(0, down), fixed(20, down));
        Pose kneel = withLower(IDLE, -80, 10, 0, 0, -5); kneel.rot.put("body", v(30, 0, 0));
        sword(a, "knockdown_getup", 14, false, down, IDLE, fixed(7, kneel));

        // ===== MO-23 초고속 베기: 자세(칼을 왼쪽 허리로 수평, 깊게 낮춤) + 직선/좌곡선/우곡선 2+3+12
        K cs = legs(body(hiltDir(k(0), 0.10, 1.10, 0.20, -0.85, -0.10, 0.30), 12, -30, 0, 0, -1.5, 0), -30, 26, -12, 0, -1.5);
        Pose STANCE = solveSword(cs, IDLE);
        sword(a, "chogosok_stance", 4, false, IDLE, null, fixed(4, STANCE));
        sword(a, "chogosok_hold", 20, true, null, null, fixed(0, STANCE), fixed(20, STANCE));
        double[][][] forms = {
                {{1.00, 1.30, 0.40}, {0.60, 1.30, 1.60}, {-0.60, 1.30, 1.70}, {-1.00, 1.30, 0.50}},
                {{1.00, 1.30, 0.40}, {0.40, 1.35, 1.70}, {-0.90, 1.40, 2.30}, {-1.30, 1.30, 1.00}},
                {{1.00, 1.30, 0.40}, {1.40, 1.35, 1.40}, {0.60, 1.40, 2.30}, {-0.80, 1.30, 1.60}}};
        String[] formNames = {"chogosok_straight", "chogosok_curve_l", "chogosok_curve_r"};
        for (int f = 0; f < 3; f++) {
            double[][] cp = forms[f];
            double[] tw = {45, 15, -15, -45};
            K[] ks = new K[5];
            ks[0] = legs(body(tipS(k(1), 1.00, 1.35, -0.10), 15, 55, 0, 0, -1.5, 0), -30, 26, 20, 0, -1.5);
            for (int i = 0; i < 4; i++) {
                ks[i + 1] = legs(body(tipS(k(2 + i), cp[i][0], cp[i][1], cp[i][2]), 15, tw[i], 0, 0, -1.5, 0), -34, 30, 14 - i * 12, 2 + i, -1.8);
                ks[i + 1].label = formNames[f] + " " + i;
            }
            sword(a, formNames[f], 17, false, STANCE, IDLE, ks);
            clipMarkers(a, formNames[f], 2, 5, -1, 11);
            a.clipsOut.get(formNames[f]).marker(0, "heavy");
        }

        // ===== MO-24 전진 찌르기 6+3+(10 명중 / 16 빗나감). 칼끝은 몸 기준 2.4, 실제 0.9 내디딤과 합쳐 3.3
        K ft0 = legs(body(hilt(tipS(k(5), 0.25, 1.40, 0.60), 0.30, 1.20, -0.20), -5, 30, 0, 0, -1, -1.5), -16, 18, 15, -1.5, -0.4);
        K ft1 = legs(body(tipS(k(6), 0.15, 1.40, 1.10), 4, 12, 0, 0, -1, 0), -26, 26, 5, 1.5, -0.6);
        K ft2 = legs(body(tipS(k(7), 0.05, 1.40, 1.60), 10, -8, 0, 0, -1, 1.6), -36, 32, -5, 4.0, -0.9);
        K ft3 = legs(body(tipS(k(8), 0.00, 1.40, 2.00), 16, -22, 0, 0, -1, 3.2), -42, 36, -10, 6.0, -1.2);
        K ft4 = legs(body(tipS(k(9), 0.00, 1.40, 2.00), 16, -22, 0, 0, -1, 3.2), -42, 36, -10, 6.0, -1.2);
        sword(a, "forward_thrust", 19, false, IDLE, IDLE, ft0, ft1, ft2, ft3, ft4);
        clipMarkers(a, "forward_thrust", 6, 9, -1, 19);
        Pose lean = sampleSolved("forward_thrust", 9).copy();
        Pose lean2 = lean.copy(); lean2.rot.put("body", lean.r("body").add(8, 0, 0));
        sword(a, "forward_thrust_miss", 25, false, IDLE, IDLE, ft0, ft1, ft2, ft3, ft4, fixed(15, lean2));
        clipMarkers(a, "forward_thrust_miss", 6, 9, -1, 25);

        // ===== MO-25 검끝 회수(3) + 준비 가드(반복)
        Pose READY = solveSword(legs(hiltDir(k(0), 0.12, 1.12, 0.40, -0.10, 0.37, 0.92), -16, 14, 8, 0, -0.2), IDLE);
        sword(a, "tip_recovery", 3, false, null, READY, fixed(0, IDLE));
        sword(a, "ready_guard", 20, true, null, null, fixed(0, READY), fixed(20, READY));

        // ---------------- 맨손 (02번 4.7) ----------------
        K g0 = legs(k(0), -12, 12, 10, 0, -0.3); g0.lFist = v(-0.20, 1.45, 0.30); g0.rFist = v(0.20, 1.40, 0.20); g0.freeBody = false;
        g0.label = "맨손 가드";
        g0.bodyRot = v(0, -6, 0);
        Pose GUARD = solveBare(g0, null);
        Pose GUARD_UP = GUARD.copy(); GUARD_UP.pos.put("root", GUARD.p("root").add(0, 0.35, 0));
        sword(a, "bare_guard", 40, true, null, null, fixed(0, GUARD), fixed(20, GUARD_UP), fixed(40, GUARD));
        // 맨손 걷기·달리기(다리 주기 + 가드 팔)
        sword(a, "bare_walk", 20, true, null, null, fixed(0, bareLoco(GUARD, W0)), fixed(5, bareLoco(GUARD, W1)), fixed(10, bareLoco(GUARD, W2)), fixed(15, bareLoco(GUARD, W3)), fixed(20, bareLoco(GUARD, W0)));
        sword(a, "bare_run", 12, true, null, null, fixed(0, bareLoco(GUARD, R0)), fixed(3, bareLoco(GUARD, R1)), fixed(6, bareLoco(GUARD, R2)), fixed(9, bareLoco(GUARD, R3)), fixed(12, bareLoco(GUARD, R0)));
        Pose relaxed = withLower(new Pose(), 0, 0, 0, 0, 0); relaxed.rot.put("body", Vec3.ZERO); relaxed.pos.put("body", Vec3.ZERO);
        relaxed.rot.put("right_arm", v(-5, 0, 5)); relaxed.rot.put("left_arm", v(-5, 0, -5));
        sword(a, "bare_raise", 6, false, relaxed, GUARD);
        // 잽 2/2/5
        K jb0 = legs(body(k(1), 0, -10, 0, 0, 0, 0), -14, 12, 8, 0.5, -0.3); jb0.lFist = v(-0.18, 1.48, 0.55); jb0.rFist = g0.rFist; jb0.attack = "left_fist";
        K jb1 = legs(body(k(2), 0, -12, 0, 0, 0, 0), -16, 12, 6, 1.0, -0.3); jb1.lFist = v(-0.18, 1.48, 0.55); jb1.rFist = g0.rFist; jb1.attack = "left_fist";
        K jb2 = legs(body(k(4), 5, -20, 0, 0, 0, 2), -20, 14, 2, 2.0, -0.4); jb2.lFist = v(-0.12, 1.50, 0.95); jb2.rFist = g0.rFist; jb2.attack = "left_fist";
        sword(a, "bare_jab", 9, false, GUARD, GUARD, jb0, jb1, jb2);
        clipMarkers(a, "bare_jab", 2, 4, 5, 4);
        a.clipsOut.get("bare_jab").marker(0, "hit:left_fist");
        // 스트레이트 3/2/6 (골반·어깨 회전, 뒷발 돌림)
        K st00 = legs(body(k(1), 0, 10, 0, 0, 0, 0), -12, 12, 14, 0, -0.3);
        K st0 = legs(body(k(3), 0, 15, 0, 0, 0, 0), -12, 14, 16, 0, -0.3); st0.rFist = v(0.15, 1.48, 0.50); st0.lFist = g0.lFist; st0.attack = "right_fist";
        K st1 = legs(body(k(5), 8, -25, 0, 0, 0, 2.5), -20, 20, -10, 2.5, -0.6); st1.rFist = v(0.05, 1.50, 1.05); st1.lFist = g0.lFist; st1.attack = "right_fist";
        sword(a, "bare_straight", 11, false, GUARD, GUARD, st00, st0, st1);
        clipMarkers(a, "bare_straight", 3, 5, 7, 5);
        a.clipsOut.get("bare_straight").marker(0, "hit:right_fist");
        // 훅 4/3/10 수평 호(골반이 크게 돔)
        K hk0 = legs(body(k(4), 0, -25, 0, 0, 0, 0), -12, 12, -10, 0, -0.4); hk0.lFist = v(-0.55, 1.45, 0.40); hk0.rFist = g0.rFist; hk0.attack = "left_fist";
        K hk1 = legs(body(k(5), 0, -5, 0, 0, 0, 1), -14, 12, 2, 0.5, -0.5); hk1.lFist = v(-0.30, 1.48, 0.85); hk1.rFist = g0.rFist; hk1.attack = "left_fist";
        K hk2 = legs(body(k(7), 0, 25, 0, 0, 0, 1.5), -14, 14, 18, 1.0, -0.5); hk2.lFist = v(0.15, 1.48, 0.90); hk2.rFist = g0.rFist; hk2.attack = "left_fist";
        sword(a, "bare_hook", 17, false, GUARD, GUARD, hk0, hk1, hk2);
        clipMarkers(a, "bare_hook", 4, 7, 9, 7);
        a.clipsOut.get("bare_hook").marker(0, "hit:left_fist");
        // 앞차기 5/3/10 (디딤발 왼발, 상체 뒤로)
        K kk0 = legs(body(k(5), -8, 0, 0, 0, 0, 0), -2, 0, 0, 0, 0); kk0.rFoot = v(0.15, 0.30, 0.20); kk0.lFist = g0.lFist; kk0.rFist = g0.rFist;
        K kk1 = legs(body(k(6), -14, 0, 0, 0, 0, 3), 4, 0, 0, 0, 0); kk1.rFoot = v(0.12, 0.65, 0.70); kk1.lFist = g0.lFist; kk1.rFist = g0.rFist;
        K kk2 = legs(body(k(8), -18, 0, 0, 0, 0, 7), 8, 0, 0, 0, 0); kk2.rFoot = v(0.08, 0.95, 1.15); kk2.lFist = g0.lFist; kk2.rFist = g0.rFist;
        Pose guardLegs = GUARD.copy(); guardLegs.rot.put("right_leg", Vec3.ZERO);
        sword(a, "bare_kick", 18, false, guardLegs, guardLegs, kk0, kk1, kk2);
        clipMarkers(a, "bare_kick", 5, 8, -1, 8);
        a.clipsOut.get("bare_kick").marker(0, "hit:right_foot");
        // 팔 막기 (진입 2틱)
        Pose armBlock = withLower(GUARD, -16, 16, 6, -0.5, -0.6); armBlock.rot.put("right_arm", v(-100, -35, 0)); armBlock.rot.put("left_arm", v(-100, 35, 0));
        sword(a, "bare_block", 2, false, GUARD, null, fixed(2, armBlock));
        // 이동 뒤 맨손 공격 4종: 낮은 훅 / 달리며 스트레이트 / 어깨 밀치기 / 내려찍는 주먹 (3/2/8)
        K lh0 = legs(body(k(3), 20, -25, 0, 0, -1, 0), -30, 24, -10, 0, -1.5); lh0.lFist = v(-0.50, 0.90, 0.50); lh0.rFist = g0.rFist; lh0.attack = "left_fist";
        K lh1 = legs(body(k(5), 20, 20, 0, 0, -1, 1), -30, 24, 12, 1.5, -1.5); lh1.lFist = v(0.10, 0.95, 0.90); lh1.rFist = g0.rFist; lh1.attack = "left_fist";
        sword(a, "bare_low_hook", 13, false, GUARD, GUARD, lh0, lh1);
        clipMarkers(a, "bare_low_hook", 3, 5, -1, 5);
        a.clipsOut.get("bare_low_hook").marker(0, "hit:left_fist");
        K rs0b = legs(body(k(3), 5, 15, 0, 0, 0, 0), -26, 30, 14, 1, -0.8); rs0b.rFist = v(0.15, 1.45, 0.50); rs0b.lFist = g0.lFist; rs0b.attack = "right_fist";
        K rs1b = legs(body(k(5), 12, -25, 0, 0, 0, 3), -34, 34, -12, 3, -1.0); rs1b.rFist = v(0.05, 1.45, 1.10); rs1b.lFist = g0.lFist; rs1b.attack = "right_fist";
        sword(a, "bare_run_straight", 13, false, GUARD, GUARD, rs0b, rs1b);
        clipMarkers(a, "bare_run_straight", 3, 5, -1, 5);
        a.clipsOut.get("bare_run_straight").marker(0, "hit:right_fist");
        Pose bash = withLower(GUARD, -30, 28, -20, 3, -1.2); bash.rot.put("body", v(15, -50, 0)); bash.pos.put("body", v(0, 0, 3));
        sword(a, "bare_shoulder", 13, false, GUARD, GUARD, fixed(3, GUARD), fixed(5, bash));
        clipMarkers(a, "bare_shoulder", 3, 5, -1, 5);
        a.clipsOut.get("bare_shoulder").marker(0, "hit:body");
        K hm0 = legs(body(k(3), -10, 0, 0, 0, 0, 0), -20, 10, 0, 0, 0); hm0.rFist = v(0.20, 2.10, 0.30); hm0.lFist = g0.lFist; hm0.attack = "right_fist";
        K hm1 = legs(body(k(5), 25, 0, 0, 0, -1, 2), -30, 26, 0, 1.5, -1.5); hm1.rFist = v(0.05, 0.70, 0.85); hm1.lFist = g0.lFist; hm1.attack = "right_fist";
        sword(a, "bare_hammer", 15, false, GUARD, GUARD, hm0, hm1);
        clipMarkers(a, "bare_hammer", 3, 5, -1, 15);
        a.clipsOut.get("bare_hammer").marker(0, "hit:right_fist");
        a.clipsOut.get("bare_hammer").marker(0, "heavy");
        return a.toJson();
    }

    /** 걷기 키 하나: 다리(왼/오), 골반 비틀기, 가슴 비틀기, 오르내림(px), 왼팔 앞뒤, 칼끝 흔들림 */
    static Pose walkKey(double tick, double left, double right, double hip, double twist, double bob, double leftArmX, double tipBob) {
        K kk = legs(hiltDir(k(tick), 0.15, 1.00 + tipBob * 0.5, 0.40, -0.04, 0.30 + tipBob, 0.95), left, right, hip, 0, bob);
        kk.bodyRot = v(6, twist, 0);
        kk.leftArm = v(leftArmX, 0, -10);
        kk.freeBody = false;
        Pose p = solveSword(kk, LOCO_PREV);
        LOCO_PREV = p;
        return p;
    }

    /**
     * 달리기 키 하나: 상체 숙임. 매 걸음 칼을 새로 풀어 손목이 흔들리지 않게, 오른팔·손목을 단단한 파지 각도(RUN_ARM/RUN_ITEM)로 고정해
     * 검을 오른쪽 허리~어깨 옆에 묵직하고 절도 있게 든다(가슴 비틀기만 어깨에 조금 실림)
     */
    static Pose runKey(double tick, double left, double right, double hip, double twist, double bob, double leftArmX) {
        Pose p = new Pose();
        K kk = legs(k(tick), left, right, hip, 0, bob);
        lower(p, kk);
        p.rot.put("body", v(16, twist, 0));
        p.pos.put("body", Vec3.ZERO);
        p.rot.put("left_arm", v(leftArmX, 0, -12));
        p.rot.put("right_arm", v(RUN_ARM.x() + twist * 0.25, RUN_ARM.y(), RUN_ARM.z()));
        p.rot.put("right_item", RUN_ITEM);
        return p;
    }

    /** 대시 자세 하나: 하체·몸통·왼팔은 주어진 값, 검은 오른쪽 허리 뒤(칼끝이 뒤 아래)로 단단히 고정 */
    static Pose dashHold(double left, double right, double hip, double rootZ, double rootY, Vec3 bodyRot, Vec3 leftArm) {
        K kk = legs(hiltDir(k(0), 0.40, 0.82, 0.12, 0.15, -0.30, -0.94), left, right, hip, rootZ, rootY);
        kk.bodyRot = bodyRot;
        kk.leftArm = leftArm;
        kk.freeBody = false;
        return solveSword(kk, null);
    }

    /** 맨손 가드 팔 + 걷기/달리기 하체·몸통 */
    static Pose bareLoco(Pose guard, Pose loco) {
        Pose p = loco.copy();
        p.rot.put("right_arm", guard.r("right_arm"));
        p.rot.put("left_arm", guard.r("left_arm"));
        p.rot.put("right_item", guard.r("right_item"));
        return p;
    }

    static K fixed(double tick, Pose p) {
        K k = new K();
        k.tick = tick;
        k.fixed = p;
        return k;
    }

    /** active_start/active_end/combo_next/cancel_from 표식 */
    static void clipMarkers(JsonOut.Anim a, String clip, double as, double ae, double combo, double cancel) {
        JsonOut.ClipOut c = a.clipsOut.get(clip);
        c.marker(as, "active_start");
        c.marker(ae, "active_end");
        if (combo >= 0) c.marker(combo, "combo_next");
        if (cancel >= 0) c.marker(cancel, "cancel_from");
    }
}
