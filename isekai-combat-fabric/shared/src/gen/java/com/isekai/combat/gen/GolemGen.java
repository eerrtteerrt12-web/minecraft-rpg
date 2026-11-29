package com.isekai.combat.gen;

import com.google.gson.JsonObject;
import com.isekai.combat.shared.math.Vec3;
import com.isekai.combat.shared.motion.AnimLibrary;
import com.isekai.combat.shared.motion.GeoSkeleton;
import com.isekai.combat.shared.motion.RigPose;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * B-01e 녹슨 수문장 모델(키 약 3.4블록, 구부정) + MO-30~39 모션 전부.
 * UV는 128x128 아틀라스(b01_hamlet_iron_golem.png)의 uv_regions 에 맞춘다.
 * 공격 모션의 칼날·주먹 위치는 06번 4장 궤적을 목표로 관절각을 풀어서 넣는다.
 */
final class GolemGen {
    private GolemGen() {}

    static final List<String> report = new ArrayList<>();
    static GeoSkeleton SK;

    // 아틀라스 영역 {x,y,w,h}
    static final int[] PLATE = {0, 0, 32, 32}, PLATE_B = {32, 0, 32, 32}, CORE = {64, 0, 32, 32}, HEAD_F = {96, 0, 16, 16},
            HEAD_S = {112, 0, 16, 16}, ARM = {0, 32, 32, 32}, FIST = {32, 32, 16, 16}, LEG = {48, 32, 32, 32},
            TRIM = {80, 32, 48, 8}, MOLTEN = {80, 40, 48, 24}, EYES = {0, 64, 16, 8};

    static Vec3 v(double x, double y, double z) { return new Vec3(x, y, z); }

    static JsonObject geo() {
        JsonOut.Geo g = new JsonOut.Geo("geometry.isekaicombat.hamlet_iron_golem", 128, 128);
        JsonObject root = g.bone("root", null, Vec3.ZERO, null);
        JsonObject pelvis = g.bone("pelvis", "root", v(0, 20, 0), null);
        JsonOut.Geo.cube(pelvis, v(-9.6, 16, -6.4), v(19.2, 9.6, 12.8), LEG, LEG, LEG, LEG, TRIM, LEG);
        for (int side = -1; side <= 1; side += 2) {
            String s = side > 0 ? "r" : "l";
            double x = 6 * side;
            JsonObject up = g.bone("leg_" + s, "root", v(x, 19, 0), null);
            JsonOut.Geo.cube(up, v(x - 4.8, 9, -4.8), v(9.6, 10, 9.6), LEG);
            JsonObject lo = g.bone("leg_" + s + "_lower", "leg_" + s, v(x, 9.5, 0), null);
            JsonOut.Geo.cube(lo, v(x - 4.8, 1.5, -4.8), v(9.6, 8, 9.6), LEG, PLATE, LEG, LEG, TRIM, LEG);
            JsonOut.Geo.cube(lo, v(x - 5.6, 0, -5.6), v(11.2, 2, 13.6), PLATE_B);
            JsonOut.Geo.locator(lo, "foot_" + s, v(x, 1, 2));
        }
        JsonObject torso = g.bone("torso", "pelvis", v(0, 25, 0), v(20, 0, 0));
        JsonOut.Geo.cube(torso, v(-11.2, 26, -7.2), v(22.4, 19.2, 14.4), PLATE_B, MOLTEN, PLATE_B, PLATE_B, TRIM, PLATE_B);
        JsonObject plate = g.bone("chest_plate", "torso", v(0, 25, 0), null);
        JsonOut.Geo.cube(plate, v(-10.4, 28, 7.2), v(20.8, 15, 1.6), PLATE, PLATE, TRIM, TRIM, TRIM, TRIM);
        JsonObject core = g.bone("core", "torso", v(0, 37, 6), null);
        JsonOut.Geo.cube(core, v(-4, 33, 6.4), v(8, 8, 1.0), CORE);
        JsonObject head = g.bone("head", "torso", v(0, 44, 2), v(-20, 0, 0));
        JsonOut.Geo.cube(head, v(-6.4, 44, -4), v(12.8, 12.8, 12.8), HEAD_S, HEAD_F, HEAD_S, HEAD_S, PLATE, HEAD_S);
        JsonOut.Geo.cube(head, v(-4, 49, 8.85), v(8, 2.4, 0.2), EYES);
        // 오른팔 = 칼날팔
        JsonObject ar = g.bone("arm_r", "torso", v(14, 42, 0), v(-20, 0, 0));
        JsonOut.Geo.cube(ar, v(10, 26, -4), v(8, 16, 8), ARM);
        JsonOut.Geo.cube(ar, v(9, 38, -5), v(10, 6, 10), PLATE);
        JsonObject arl = g.bone("arm_r_lower", "arm_r", v(14, 26, 0), null);
        JsonOut.Geo.cube(arl, v(10, 11.6, -4), v(8, 14.4, 8), ARM);
        JsonObject blade = g.bone("blade_r", "arm_r_lower", v(14, 12, 0), null);
        JsonOut.Geo.cube(blade, v(13.2, -10.4, -4), v(1.6, 22.4, 8), PLATE_B, PLATE_B, PLATE, PLATE, TRIM, TRIM);
        JsonOut.Geo.locator(blade, "blade_base", v(14, 12, 0));
        JsonOut.Geo.locator(blade, "blade_tip", v(14, -10.4, 0));
        // 왼팔 = 쇠주먹
        JsonObject al = g.bone("arm_l", "torso", v(-14, 42, 0), v(-20, 0, 0));
        JsonOut.Geo.cube(al, v(-18, 26, -4), v(8, 16, 8), ARM);
        JsonOut.Geo.cube(al, v(-19, 38, -5), v(10, 6, 10), PLATE);
        JsonObject all = g.bone("arm_l_lower", "arm_l", v(-14, 26, 0), null);
        JsonOut.Geo.cube(all, v(-19.6, 11, -5.6), v(11.2, 15, 11.2), ARM);
        JsonOut.Geo.cube(all, v(-20.8, 3, -6.8), v(13.6, 8, 13.6), FIST);
        JsonOut.Geo.locator(all, "fist_l", v(-14, 7, 0));
        return g.toJson();
    }

    // ---------------- 자세 ----------------
    static final class P {
        final Map<String, Vec3> rot = new LinkedHashMap<>();
        final Map<String, Vec3> pos = new LinkedHashMap<>();
        P copy() { P p = new P(); p.rot.putAll(rot); p.pos.putAll(pos); return p; }
        P r(String b, double x, double y, double z) { rot.put(b, v(x, y, z)); return this; }
        P t(String b, double x, double y, double z) { pos.put(b, v(x, y, z)); return this; }
    }

    static RigPose eval(P p) { return RigPose.evaluate(SK, AnimLibrary.Clip.pose("g", p.rot, p.pos), 0); }

    /** 팔(위·아래팔)을 풀어서 로케이터를 목표에 */
    static void ik(P p, String side, String locator, Vec3 target, Vec3 preferDir) {
        String up = "arm_" + side, lo = "arm_" + side + "_lower";
        Vec3 u0 = p.rot.getOrDefault(up, Vec3.ZERO), l0 = p.rot.getOrDefault(lo, Vec3.ZERO);
        double[] best = Minimizer.minimize(x -> {
            P q = p.copy();
            q.rot.put(up, v(x[0], x[1], x[2]));
            q.rot.put(lo, v(x[3], 0, x[4]));
            RigPose rp = eval(q);
            double c = 1000 * rp.locator(locator).distanceSq(target);
            if (preferDir != null && locator.equals("blade_tip")) {
                Vec3 d = rp.locator("blade_tip").sub(rp.locator("blade_base")).normalize();
                c += 2 * (1 - d.dot(preferDir.normalize()));
            }
            // 팔꿈치는 앞쪽으로만 접힘(사람·골렘 관절 범위)
            if (x[3] > 5) c += 0.5 * (x[3] - 5) * (x[3] - 5);
            if (x[3] < -140) c += 0.5 * (x[3] + 140) * (x[3] + 140);
            c += 1e-5 * (x[0] * x[0] + x[1] * x[1] + x[2] * x[2]);
            return c;
        }, new double[]{u0.x(), u0.y(), u0.z(), l0.x(), l0.z()}, 30, 3000, 4);
        for (int i = 0; i < 6; i++) {
            double[] s = {u0.x() + (i * 37 % 120) - 60, u0.y() + (i * 53 % 90) - 45, u0.z() + (i * 29 % 60) - 30, -40 - i * 15, 0};
            double[] r = Minimizer.minimize(x -> {
                P q = p.copy();
                q.rot.put(up, v(x[0], x[1], x[2]));
                q.rot.put(lo, v(x[3], 0, x[4]));
                RigPose rp = eval(q);
                double c = 1000 * rp.locator(locator).distanceSq(target);
                if (preferDir != null && locator.equals("blade_tip")) {
                    Vec3 d = rp.locator("blade_tip").sub(rp.locator("blade_base")).normalize();
                    c += 2 * (1 - d.dot(preferDir.normalize()));
                }
                if (x[3] > 5) c += 0.5 * (x[3] - 5) * (x[3] - 5);
                if (x[3] < -140) c += 0.5 * (x[3] + 140) * (x[3] + 140);
                c += 1e-5 * (x[0] * x[0] + x[1] * x[1] + x[2] * x[2]);
                return c;
            }, s, 30, 3000, 2);
            if (costOf(p, up, lo, locator, target, r) < costOf(p, up, lo, locator, target, best)) best = r;
        }
        p.rot.put(up, v(best[0], best[1], best[2]));
        p.rot.put(lo, v(best[3], 0, best[4]));
    }

    static double costOf(P p, String up, String lo, String loc, Vec3 tgt, double[] x) {
        P q = p.copy();
        q.rot.put(up, v(x[0], x[1], x[2]));
        q.rot.put(lo, v(x[3], 0, x[4]));
        return eval(q).locator(loc).distanceSq(tgt) + (x[3] > 5 ? 1 : 0);
    }

    static void check(String clip, double tick, P p, String loc, Vec3 tgt) {
        double e = eval(p).locator(loc).distanceTo(tgt);
        report.add(String.format(java.util.Locale.ROOT, "%-22s 틱 %5.1f %-10s 목표 %s 오차 %.3f", clip, tick, loc, tgt, e));
    }

    static final List<String> BONES = List.of("pelvis", "torso", "head", "chest_plate", "arm_r", "arm_r_lower", "arm_l", "arm_l_lower",
            "leg_r", "leg_r_lower", "leg_l", "leg_l_lower");

    static void put(JsonOut.ClipOut c, double tick, P p) {
        for (String b : BONES) {
            c.rot(b, tick, p.rot.getOrDefault(b, Vec3.ZERO));
        }
        c.pos("pelvis", tick, p.pos.getOrDefault("pelvis", Vec3.ZERO));
        c.pos("root", tick, p.pos.getOrDefault("root", Vec3.ZERO));
    }

    static Vec3 arc(double angDeg, double radius, double height) {
        double a = Math.toRadians(angDeg);
        return v(Math.sin(a) * radius, height, Math.cos(a) * radius);
    }

    static void generate(Path assets) {
        JsonObject g = geo();
        SK = GeoSkeleton.parse(new ByteArrayInputStream(g.toString().getBytes(StandardCharsets.UTF_8)));
        JsonOut.write(assets.resolve("geckolib/models/entity/hamlet_iron_golem.geo.json"), g);
        JsonOut.Anim a = new JsonOut.Anim();

        // 기본 자세: 칼날팔은 팔꿈치를 굽혀 칼날이 앞쪽 아래, 주먹팔은 늘어뜨림
        P IDLE = new P().r("arm_r", -25, 0, 8).r("arm_r_lower", -70, 0, 0).r("arm_l", -8, 0, -6).r("arm_l_lower", -10, 0, 0);
        P IDLE2 = IDLE.copy().r("torso", 2, 0, 0).r("head", -2, 0, 0).t("pelvis", 0, -0.3, 0);
        JsonOut.ClipOut idle = a.clip("golem_idle", 40, true);
        put(idle, 0, IDLE); put(idle, 20, IDLE2); put(idle, 40, IDLE);

        // MO-37 걷기(20 반복)
        JsonOut.ClipOut walk = a.clip("golem_walk", 20, true);
        P w0 = IDLE.copy().r("leg_r", -25, 0, 0).r("leg_l", 25, 0, 0).r("leg_l_lower", 20, 0, 0).r("arm_l", 12, 0, -6).t("pelvis", 0, 0, 0);
        P w1 = IDLE.copy().t("pelvis", 0, 0.8, 0).r("leg_r", -5, 0, 0).r("leg_l", 5, 0, 0);
        P w2 = IDLE.copy().r("leg_r", 25, 0, 0).r("leg_r_lower", 20, 0, 0).r("leg_l", -25, 0, 0).r("arm_l", -25, 0, -6);
        put(walk, 0, w0); put(walk, 5, w1); put(walk, 10, w2); put(walk, 15, w1); put(walk, 20, w0);

        // MO-30 양팔 내려찍기 18 / 3 / 26 = 47
        {
            JsonOut.ClipOut c = a.clip("golem_front_smash", 47, false);
            put(c, 0, IDLE);
            double[][] tgt = {{10, 0.35, 3.7, 0.3, -12}, {18, 0.35, 4.0, 0.7, -14}, {19, 0.40, 3.0, 2.0, 5}, {20, 0.45, 1.5, 2.3, 38}, {21, 0.45, 0.50, 2.0, 52}};
            P last = IDLE;
            for (double[] t : tgt) {
                P p = last.copy().r("torso", t[4], 0, 0).r("head", -t[4] * 0.5, 0, 0);
                Vec3 lt = v(-t[1], t[2], t[3]);
                Vec3 rt = v(t[1], t[2] + (t[0] == 21 ? 0.15 : 0), t[3] - (t[0] == 21 ? 0.2 : 0));
                ik(p, "l", "fist_l", lt, null);
                ik(p, "r", "blade_base", rt, null);
                check("golem_front_smash", t[0], p, "fist_l", lt);
                check("golem_front_smash", t[0], p, "blade_base", rt);
                put(c, t[0], p);
                last = p;
            }
            put(c, 33, last.copy().r("torso", 25, 0, 0));
            put(c, 47, IDLE);
            c.marker(18, "active_start"); c.marker(21, "active_end");
        }

        // MO-31 칼날 베기 12 / 4 / 18 = 34: 높이 1.3 앞쪽 150° 수평, 칼끝 반지름 3.3
        P[] slashActive = new P[5];
        {
            JsonOut.ClipOut c = a.clip("golem_blade_slash", 34, false);
            put(c, 0, IDLE);
            P wind = IDLE.copy().r("torso", 15, 30, 0);
            Vec3 wt = arc(125, 2.4, 2.0);
            ik(wind, "r", "blade_tip", wt, null);
            put(c, 7, wind);
            double[] angs = {75, 37.5, 0, -37.5, -75};
            double[] tw = {35, 18, 0, -20, -40};
            P last = wind;
            for (int i = 0; i < 5; i++) {
                P p = last.copy().r("torso", 28, tw[i], 0);
                Vec3 t = arc(angs[i], 3.3, 1.3);
                Vec3 tangent = arc(angs[i] + 90, 1, 0);
                ik(p, "r", "blade_tip", t, t.withY(0).normalize().add(0, -0.1, 0));
                check("golem_blade_slash", 12 + i, p, "blade_tip", t);
                put(c, 12 + i, p);
                slashActive[i] = p;
                last = p;
            }
            P rec = last.copy().r("torso", 15, -20, 0);
            ik(rec, "r", "blade_tip", arc(-95, 2.4, 0.9), null);
            put(c, 23, rec);
            put(c, 34, IDLE);
            c.marker(12, "active_start"); c.marker(16, "active_end");
        }

        // MO-32 대각 내려베기 16 / 4 / 22 = 42: 오른쪽 위(높이 3.8)에서 왼쪽 아래 바닥으로, 앞 3.5
        {
            JsonOut.ClipOut c = a.clip("golem_heavy_cleave", 42, false);
            put(c, 0, IDLE);
            P wind = IDLE.copy().r("torso", 5, 25, 0);
            ik(wind, "r", "blade_tip", v(1.0, 4.2, -0.6), null);
            put(c, 9, wind);
            double[][] t = {{16, 1.2, 3.8, 1.2, 22}, {17, 0.9, 3.1, 2.5, 12}, {18, 0.0, 2.0, 3.3, 0}, {19, -0.9, 0.9, 3.2, -12}, {20, -1.4, 0.15, 2.6, -22}};
            P last = wind;
            for (double[] k : t) {
                P p = last.copy().r("torso", 10 + (k[0] - 16) * 6, k[4], 0);
                Vec3 tt = v(k[1], k[2], k[3]);
                ik(p, "r", "blade_tip", tt, null);
                check("golem_heavy_cleave", k[0], p, "blade_tip", tt);
                put(c, k[0], p);
                last = p;
            }
            put(c, 30, last.copy());
            put(c, 42, IDLE);
            c.marker(16, "active_start"); c.marker(20, "active_end");
        }

        // MO-33 짓밟기 충격파 20 / 8 / 20 = 48 (고리는 코드가 06번 수치로 퍼뜨림)
        {
            JsonOut.ClipOut c = a.clip("golem_shockwave", 48, false);
            put(c, 0, IDLE);
            P lift = IDLE.copy().r("leg_r", -75, 0, 0).r("leg_r_lower", 70, 0, 0).r("torso", 12, 0, 0).r("arm_l", -20, 0, -35).r("arm_r", -40, 0, 30).t("pelvis", 0, 1, 0);
            put(c, 14, lift);
            P lift2 = lift.copy().r("leg_r", -85, 0, 0);
            put(c, 18, lift2);
            P stomp = IDLE.copy().r("leg_r", -10, 0, 0).r("torso", 30, 0, 0).t("pelvis", 0, -2.5, 0).r("arm_l", -30, 0, -20);
            put(c, 20, stomp);
            put(c, 28, stomp);
            put(c, 48, IDLE);
            c.marker(20, "active_start"); c.marker(28, "active_end");
        }

        // MO-34 어깨 돌진 14 / 12 / 30 = 56 (직선 9블록은 서버가 실제로 이동)
        {
            JsonOut.ClipOut c = a.clip("golem_charge", 56, false);
            put(c, 0, IDLE);
            P crouch = IDLE.copy().r("torso", 45, 0, 0).r("arm_r", 30, 0, 20).r("arm_l", 30, 0, -20).t("pelvis", 0, -2, 0).r("leg_r", -20, 0, 0).r("leg_r_lower", 30, 0, 0);
            put(c, 6, crouch);
            put(c, 10, crouch.copy().r("leg_r", 15, 0, 0).r("leg_r_lower", 10, 0, 0));
            put(c, 14, crouch);
            for (int i = 0; i <= 12; i += 3) {
                P run = crouch.copy().r("torso", 50, 0, 0).r("leg_r", (i / 3 % 2 == 0) ? -35 : 30, 0, 0).r("leg_l", (i / 3 % 2 == 0) ? 30 : -35, 0, 0);
                put(c, 14 + i, run);
            }
            put(c, 40, crouch.copy().r("torso", 25, 0, 0));
            put(c, 56, IDLE);
            c.marker(14, "active_start"); c.marker(26, "active_end");
        }

        // MO-35 칼날·주먹 연계: 칼날 8 / 4 → 주먹 10 / 3 / 28 = 53
        {
            JsonOut.ClipOut c = a.clip("golem_dual_overlap", 53, false);
            put(c, 0, IDLE);
            P wind = IDLE.copy().r("torso", 15, 30, 0);
            ik(wind, "r", "blade_tip", arc(125, 2.4, 2.0), null);
            put(c, 5, wind);
            for (int i = 0; i < 5; i++) put(c, 8 + i, slashActive[i]);
            P fistUp = slashActive[4].copy().r("torso", 0, -10, 0);
            ik(fistUp, "l", "fist_l", v(-0.4, 3.8, 0.4), null);
            put(c, 18, fistUp);
            P fistTop = fistUp.copy();
            ik(fistTop, "l", "fist_l", v(-0.4, 3.9, 0.7), null);
            put(c, 22, fistTop);
            double[][] f = {{23, -0.4, 2.8, 1.9, 10}, {24, -0.4, 1.4, 2.2, 38}, {25, -0.4, 0.45, 2.0, 52}};
            P last = fistTop;
            for (double[] k : f) {
                P p = last.copy().r("torso", k[4], -5, 0);
                Vec3 tt = v(k[1], k[2], k[3]);
                ik(p, "l", "fist_l", tt, null);
                check("golem_dual_overlap", k[0], p, "fist_l", tt);
                put(c, k[0], p);
                last = p;
            }
            put(c, 38, last.copy().r("torso", 20, 0, 0));
            put(c, 53, IDLE);
            c.marker(8, "active_start"); c.marker(12, "active_end");
            c.marker(22, "active2_start"); c.marker(25, "active2_end");
        }

        // MO-36 뒤 짓밟기 10 / 3 / 16 = 29: 뒤쪽 반지름 2.5 반원
        {
            JsonOut.ClipOut c = a.clip("golem_rear_stomp", 29, false);
            put(c, 0, IDLE);
            P lift = IDLE.copy().r("leg_l", 55, 0, 0).r("leg_l_lower", 40, 0, 0).r("torso", 30, 0, 0).t("pelvis", 0, 1, 0);
            put(c, 8, lift);
            P stomp = IDLE.copy().r("leg_l", 25, 0, 0).r("torso", 28, 0, 0).t("pelvis", 0, -1.5, 0);
            put(c, 10, stomp);
            put(c, 13, stomp);
            put(c, 29, IDLE);
            c.marker(10, "active_start"); c.marker(13, "active_end");
        }

        // MO-38 등장 60 / 포효 40 / 과열 40 / 사망 50
        P KNEEL = IDLE.copy().t("pelvis", 0, -8, 0).r("leg_r", -85, 0, 0).r("leg_r_lower", 95, 0, 0).r("leg_l", -20, 0, 0).r("leg_l_lower", 100, 0, 0)
                .r("torso", 40, 0, 0).r("head", 25, 0, 0).r("arm_r", -10, 0, 10).r("arm_l", 0, 0, -10);
        {
            JsonOut.ClipOut c = a.clip("golem_intro", 60, false);
            put(c, 0, KNEEL); put(c, 20, KNEEL.copy().r("torso", 38, 0, 2)); put(c, 26, KNEEL.copy().r("torso", 38, 0, -2));
            put(c, 32, KNEEL.copy().r("head", -10, 0, 0)); put(c, 48, IDLE.copy().t("pelvis", 0, -2, 0)); put(c, 60, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_roar", 40, false);
            P roar = IDLE.copy().r("torso", -10, 0, 0).r("head", -30, 0, 0).r("arm_r", -60, 0, 65).r("arm_l", -60, 0, -65).r("arm_r_lower", -20, 0, 0);
            put(c, 0, IDLE); put(c, 10, roar); put(c, 30, roar.copy().r("head", -35, 0, 0)); put(c, 40, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_overheat", 40, false);
            put(c, 0, IDLE);
            for (int i = 4; i <= 32; i += 4) put(c, i, IDLE.copy().r("torso", 38, 0, (i / 4 % 2 == 0) ? 3 : -3).r("arm_l", 5, 0, -15).r("arm_r", -10, 0, 15));
            put(c, 40, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_death", 50, false);
            put(c, 0, IDLE); put(c, 20, KNEEL);
            put(c, 40, KNEEL.copy().r("torso", 80, 0, 5).t("pelvis", 0, -10, 6).r("arm_r", 20, 0, 30).r("arm_l", 20, 0, -30));
            put(c, 50, KNEEL.copy().r("torso", 95, 0, 5).t("pelvis", 0, -11, 8).r("arm_r", 25, 0, 30).r("arm_l", 25, 0, -30));
        }
        // MO-39 외피 파괴 휘청 20 / 받아넘김 자세 열림 8 / 튕김 10 / 돌진 벽 박힘 40 / 무릎 꿇음 60 / 옆걸음 6
        {
            JsonOut.ClipOut c = a.clip("golem_shell_stagger", 20, false);
            P s = IDLE.copy().r("torso", 0, 15, -8).r("arm_l", -60, 0, 20).r("arm_r", -60, 0, -10);
            put(c, 0, IDLE); put(c, 5, s); put(c, 15, s); put(c, 20, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_deflected", 8, false);
            P s = IDLE.copy().r("torso", 10, 30, 0).r("arm_r", -40, 40, 80).r("arm_r_lower", -20, 0, 0);
            put(c, 0, s); put(c, 8, s.copy().r("torso", 12, 28, 0));
        }
        {
            JsonOut.ClipOut c = a.clip("golem_parried", 10, false);
            P s = IDLE.copy().r("torso", 0, 12, 0).r("arm_r", -50, 20, 50);
            put(c, 0, s); put(c, 10, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_stun", 40, false);
            P s = IDLE.copy().r("torso", 62, 0, 0).r("head", 20, 0, 0).r("arm_r", 10, 0, 25).r("arm_l", 10, 0, -25).t("pelvis", 0, -1, 0);
            put(c, 0, s); put(c, 20, s.copy().r("torso", 60, 0, 3)); put(c, 34, s); put(c, 40, IDLE);
        }
        {
            JsonOut.ClipOut c = a.clip("golem_kneel", 60, false);
            put(c, 0, IDLE); put(c, 8, KNEEL); put(c, 52, KNEEL); put(c, 60, IDLE);
        }
        for (int side = -1; side <= 1; side += 2) {
            JsonOut.ClipOut c = a.clip(side < 0 ? "golem_sidestep_l" : "golem_sidestep_r", 6, false);
            P s = IDLE.copy().r("torso", 20, 0, side * -12).r("leg_r", 0, 0, side * 15).r("leg_l", 0, 0, side * 15);
            put(c, 0, IDLE); put(c, 3, s); put(c, 6, IDLE);
        }
        JsonOut.write(assets.resolve("geckolib/animations/entity/hamlet_iron_golem.animation.json"), a.toJson());
    }
}
