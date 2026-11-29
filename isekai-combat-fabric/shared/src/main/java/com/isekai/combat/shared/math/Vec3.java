package com.isekai.combat.shared.math;

/** 불변 3차원 벡터. 단위는 문맥에 따름(대개 블록). */
public record Vec3(double x, double y, double z) {
    public static final Vec3 ZERO = new Vec3(0, 0, 0);
    public static final Vec3 UP = new Vec3(0, 1, 0);

    public Vec3 add(Vec3 o) { return new Vec3(x + o.x, y + o.y, z + o.z); }
    public Vec3 add(double ax, double ay, double az) { return new Vec3(x + ax, y + ay, z + az); }
    public Vec3 sub(Vec3 o) { return new Vec3(x - o.x, y - o.y, z - o.z); }
    public Vec3 scale(double s) { return new Vec3(x * s, y * s, z * s); }
    public Vec3 mul(Vec3 o) { return new Vec3(x * o.x, y * o.y, z * o.z); }
    public double dot(Vec3 o) { return x * o.x + y * o.y + z * o.z; }
    public Vec3 cross(Vec3 o) { return new Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x); }
    public double length() { return Math.sqrt(x * x + y * y + z * z); }
    public double lengthSq() { return x * x + y * y + z * z; }
    public double horizontalLength() { return Math.sqrt(x * x + z * z); }
    public double distanceTo(Vec3 o) { return sub(o).length(); }
    public double distanceSq(Vec3 o) { return sub(o).lengthSq(); }
    public Vec3 normalize() { double l = length(); return l < 1e-12 ? ZERO : scale(1.0 / l); }
    public Vec3 withY(double ny) { return new Vec3(x, ny, z); }

    public static Vec3 lerp(Vec3 a, Vec3 b, double t) {
        return new Vec3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t);
    }

    /**
     * 피벗을 중심으로 회전(휘기·흔들림용, 02번 5장). yaw: 위에서 볼 때 +면 칼끝이 오른쪽(+x)으로,
     * pitch: +면 칼끝이 위(+y)로 휜다. 플레이어 기준 좌표(00번 4장)에서 계산한다.
     */
    public Vec3 rotateAroundPivot(Vec3 pivot, double yawDeg, double pitchDeg) {
        Vec3 rel = this.sub(pivot);
        double p = Math.toRadians(pitchDeg);
        double y1 = rel.y * Math.cos(p) + rel.z * Math.sin(p);
        double z1 = -rel.y * Math.sin(p) + rel.z * Math.cos(p);
        double yr = Math.toRadians(yawDeg);
        double x2 = rel.x * Math.cos(yr) + z1 * Math.sin(yr);
        double z2 = -rel.x * Math.sin(yr) + z1 * Math.cos(yr);
        return new Vec3(pivot.x + x2, pivot.y + y1, pivot.z + z2);
    }

    @Override
    public String toString() {
        return String.format("(%.3f, %.3f, %.3f)", x, y, z);
    }
}
