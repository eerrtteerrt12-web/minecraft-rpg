package com.isekai.combat.shared.math;

/** 3x3 회전 행렬(행 우선). */
public final class Mat3 {
    public final double m00, m01, m02, m10, m11, m12, m20, m21, m22;

    public static final Mat3 IDENTITY = new Mat3(1, 0, 0, 0, 1, 0, 0, 0, 1);

    public Mat3(double m00, double m01, double m02, double m10, double m11, double m12, double m20, double m21, double m22) {
        this.m00 = m00; this.m01 = m01; this.m02 = m02;
        this.m10 = m10; this.m11 = m11; this.m12 = m12;
        this.m20 = m20; this.m21 = m21; this.m22 = m22;
    }

    /**
     * R = Rz(z) · Ry(y) · Rx(x) (도 단위). 마인크래프트 ModelPart(pitch=x, yaw=y, roll=z)와
     * 같은 순서다. 플레이어 기준 좌표는 모델 좌표의 부호를 모두 뒤집은 것이므로 회전 행렬은 그대로 같다.
     */
    public static Mat3 eulerZYXDeg(double xDeg, double yDeg, double zDeg) {
        return eulerZYX(Math.toRadians(xDeg), Math.toRadians(yDeg), Math.toRadians(zDeg));
    }

    public static Mat3 eulerZYX(double rx, double ry, double rz) {
        double cx = Math.cos(rx), sx = Math.sin(rx);
        double cy = Math.cos(ry), sy = Math.sin(ry);
        double cz = Math.cos(rz), sz = Math.sin(rz);
        return new Mat3(
                cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx,
                sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx,
                -sy, cy * sx, cy * cx);
    }

    /** 위 행렬을 다시 (x, y, z) 라디안 오일러각으로 분해(ZYX). */
    public double[] toEulerZYX() {
        double sy = -m20;
        sy = Math.max(-1, Math.min(1, sy));
        double ry = Math.asin(sy);
        double rx, rz;
        if (Math.abs(sy) < 0.99999) {
            rx = Math.atan2(m21, m22);
            rz = Math.atan2(m10, m00);
        } else {
            rx = Math.atan2(-m12, m11);
            rz = 0;
        }
        return new double[]{rx, ry, rz};
    }

    public static Mat3 rotY(double rad) {
        double c = Math.cos(rad), s = Math.sin(rad);
        return new Mat3(c, 0, s, 0, 1, 0, -s, 0, c);
    }

    public Mat3 mul(Mat3 b) {
        return new Mat3(
                m00 * b.m00 + m01 * b.m10 + m02 * b.m20, m00 * b.m01 + m01 * b.m11 + m02 * b.m21, m00 * b.m02 + m01 * b.m12 + m02 * b.m22,
                m10 * b.m00 + m11 * b.m10 + m12 * b.m20, m10 * b.m01 + m11 * b.m11 + m12 * b.m21, m10 * b.m02 + m11 * b.m12 + m12 * b.m22,
                m20 * b.m00 + m21 * b.m10 + m22 * b.m20, m20 * b.m01 + m21 * b.m11 + m22 * b.m21, m20 * b.m02 + m21 * b.m12 + m22 * b.m22);
    }

    public Vec3 apply(Vec3 v) {
        return new Vec3(
                m00 * v.x() + m01 * v.y() + m02 * v.z(),
                m10 * v.x() + m11 * v.y() + m12 * v.z(),
                m20 * v.x() + m21 * v.y() + m22 * v.z());
    }

    public Mat3 transpose() {
        return new Mat3(m00, m10, m20, m01, m11, m21, m02, m12, m22);
    }

    public Vec3 col(int i) {
        return switch (i) {
            case 0 -> new Vec3(m00, m10, m20);
            case 1 -> new Vec3(m01, m11, m21);
            default -> new Vec3(m02, m12, m22);
        };
    }

    public static Mat3 fromCols(Vec3 a, Vec3 b, Vec3 c) {
        return new Mat3(a.x(), b.x(), c.x(), a.y(), b.y(), c.y(), a.z(), b.z(), c.z());
    }
}
