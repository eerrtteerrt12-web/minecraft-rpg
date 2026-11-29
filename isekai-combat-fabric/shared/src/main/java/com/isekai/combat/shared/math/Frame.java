package com.isekai.combat.shared.math;

/**
 * 개체 기준 좌표(00번 4장: +x 오른쪽, +y 위, +z 앞) ↔ 월드 좌표 변환.
 * 마인크래프트 yaw: 0° = 남쪽(+Z)을 바라봄, 이때 오른쪽은 서쪽(−X).
 */
public final class Frame {
    private Frame() {}

    public static Vec3 forward(double yawDeg) {
        double r = Math.toRadians(yawDeg);
        return new Vec3(-Math.sin(r), 0, Math.cos(r));
    }

    public static Vec3 right(double yawDeg) {
        double r = Math.toRadians(yawDeg);
        return new Vec3(-Math.cos(r), 0, -Math.sin(r));
    }

    public static Vec3 toWorld(Vec3 origin, double yawDeg, Vec3 local) {
        return origin.add(toWorldDir(yawDeg, local));
    }

    public static Vec3 toWorldDir(double yawDeg, Vec3 local) {
        double r = Math.toRadians(yawDeg);
        double fx = -Math.sin(r), fz = Math.cos(r);
        double rx = -Math.cos(r), rz = -Math.sin(r);
        return new Vec3(local.x() * rx + local.z() * fx, local.y(), local.x() * rz + local.z() * fz);
    }

    public static Vec3 toLocal(Vec3 origin, double yawDeg, Vec3 world) {
        Vec3 d = world.sub(origin);
        double r = Math.toRadians(yawDeg);
        double fx = -Math.sin(r), fz = Math.cos(r);
        double rx = -Math.cos(r), rz = -Math.sin(r);
        return new Vec3(d.x() * rx + d.z() * rz, d.y(), d.x() * fx + d.z() * fz);
    }

    /** 개체 기준 회전 행렬을 월드 회전으로(열 = 월드 축) */
    public static Mat3 toWorldRot(double yawDeg, Mat3 local) {
        Vec3 c0 = toWorldDir(yawDeg, local.col(0));
        Vec3 c1 = toWorldDir(yawDeg, local.col(1));
        Vec3 c2 = toWorldDir(yawDeg, local.col(2));
        return Mat3.fromCols(c0, c1, c2);
    }

    /** 월드에서 목표 지점을 바라보는 yaw(도) */
    public static double yawTowards(Vec3 from, Vec3 to) {
        double dx = to.x() - from.x(), dz = to.z() - from.z();
        return Math.toDegrees(Math.atan2(-dx, dz));
    }

    public static double wrapDeg(double d) {
        d = d % 360.0;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
