package com.isekai.combat.shared.collide;

import com.isekai.combat.shared.math.Mat3;
import com.isekai.combat.shared.math.Vec3;

/** 판정용 기하 계산(정확 해): 선분-선분, 점-회전상자, 선분-회전상자 최근접 거리. */
public final class Geometry {
    private Geometry() {}

    /** 회전 상자(OBB). axes 의 열 = 상자 지역 x/y/z 축(월드, 단위벡터) */
    public record Obb(Vec3 center, Mat3 axes, Vec3 half) {
        public Vec3 toLocal(Vec3 w) {
            Vec3 d = w.sub(center);
            return new Vec3(d.dot(axes.col(0)), d.dot(axes.col(1)), d.dot(axes.col(2)));
        }

        public Vec3 toWorld(Vec3 l) {
            return center.add(axes.col(0).scale(l.x())).add(axes.col(1).scale(l.y())).add(axes.col(2).scale(l.z()));
        }

        public Vec3 closestPoint(Vec3 w) {
            Vec3 l = toLocal(w);
            Vec3 c = new Vec3(clamp(l.x(), half.x()), clamp(l.y(), half.y()), clamp(l.z(), half.z()));
            return toWorld(c);
        }

        public double distance(Vec3 w) {
            return w.distanceTo(closestPoint(w));
        }

        public Vec3[] corners() {
            Vec3[] out = new Vec3[8];
            int i = 0;
            for (int sx = -1; sx <= 1; sx += 2)
                for (int sy = -1; sy <= 1; sy += 2)
                    for (int sz = -1; sz <= 1; sz += 2)
                        out[i++] = toWorld(new Vec3(sx * half.x(), sy * half.y(), sz * half.z()));
            return out;
        }

        private static double clamp(double v, double h) { return Math.max(-h, Math.min(h, v)); }
    }

    public record SegHit(double distance, double u, Vec3 pointOnSeg, Vec3 pointOnOther) {}

    /** 선분 a0-a1 과 b0-b1 의 최근접 거리(정확 해) */
    public static SegHit segmentSegment(Vec3 a0, Vec3 a1, Vec3 b0, Vec3 b1) {
        Vec3 d1 = a1.sub(a0), d2 = b1.sub(b0), r = a0.sub(b0);
        double a = d1.dot(d1), e = d2.dot(d2), f = d2.dot(r);
        double s, t;
        if (a <= 1e-12 && e <= 1e-12) {
            s = 0; t = 0;
        } else if (a <= 1e-12) {
            s = 0; t = clamp01(f / e);
        } else {
            double c = d1.dot(r);
            if (e <= 1e-12) {
                t = 0; s = clamp01(-c / a);
            } else {
                double b = d1.dot(d2);
                double denom = a * e - b * b;
                s = denom > 1e-12 ? clamp01((b * f - c * e) / denom) : 0;
                t = (b * s + f) / e;
                if (t < 0) { t = 0; s = clamp01(-c / a); }
                else if (t > 1) { t = 1; s = clamp01((b - c) / a); }
            }
        }
        Vec3 p1 = a0.add(d1.scale(s)), p2 = b0.add(d2.scale(t));
        return new SegHit(p1.distanceTo(p2), s, p1, p2);
    }

    /**
     * 선분-회전상자 접촉. radius 안으로 들어온 구간 중 가장 깊은 점을 고른다(같으면 칼끝 쪽).
     * 거리 함수가 선분 위에서 볼록하므로 촘촘한 표본 + 황금분할 다듬기로 정확히 찾는다.
     */
    public static SegHit segmentObb(Vec3 a0, Vec3 a1, Obb box, double radius) {
        int n = 40;
        double bestD = Double.MAX_VALUE, bestU = 1;
        for (int i = n; i >= 0; i--) {
            double u = i / (double) n;
            double d = box.distance(Vec3.lerp(a0, a1, u));
            if (d < bestD - 1e-9) { bestD = d; bestU = u; }
        }
        double lo = Math.max(0, bestU - 1.0 / n), hi = Math.min(1, bestU + 1.0 / n);
        double gr = (Math.sqrt(5) - 1) / 2;
        for (int k = 0; k < 30; k++) {
            double m1 = hi - gr * (hi - lo), m2 = lo + gr * (hi - lo);
            if (box.distance(Vec3.lerp(a0, a1, m1)) < box.distance(Vec3.lerp(a0, a1, m2))) hi = m2; else lo = m1;
        }
        double u = (lo + hi) / 2;
        double d = box.distance(Vec3.lerp(a0, a1, u));
        if (d > bestD) { d = bestD; u = bestU; }
        Vec3 p = Vec3.lerp(a0, a1, u);
        // 깊이 들어온 경우(거리 0인 구간이 넓음) 칼끝 쪽 끝을 접촉점으로: 찌르기에서 칼끝 판정을 정확히
        if (d <= 1e-9) {
            double tipMost = u;
            for (int i = n; i >= 0; i--) {
                double uu = i / (double) n;
                if (box.distance(Vec3.lerp(a0, a1, uu)) <= 1e-9) { tipMost = uu; break; }
            }
            u = Math.max(u, tipMost);
            p = Vec3.lerp(a0, a1, u);
        }
        return new SegHit(d - radius, u, p, box.closestPoint(p));
    }

    private static double clamp01(double v) { return Math.max(0, Math.min(1, v)); }
}
