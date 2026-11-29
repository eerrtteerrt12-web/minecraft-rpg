package com.isekai.combat.shared.joint;

/**
 * Immutable local joint transform (translation in meters/blocks + unit quaternion rotation).
 */
public record JointTransform(
        float lx,
        float ly,
        float lz,
        float qx,
        float qy,
        float qz,
        float qw
) {
    public static final JointTransform IDENTITY = new JointTransform(0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 1.0f);

    public record Vec3f(float x, float y, float z) {
        public float distanceTo(Vec3f other) {
            float dx = this.x - other.x;
            float dy = this.y - other.y;
            float dz = this.z - other.z;
            return (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    public static JointTransform translation(float lx, float ly, float lz) {
        return new JointTransform(lx, ly, lz, 0.0f, 0.0f, 0.0f, 1.0f);
    }

    public static JointTransform fromAxisAngle(float lx, float ly, float lz, float ax, float ay, float az, float angleRad) {
        float len = (float) Math.sqrt(ax * ax + ay * ay + az * az);
        if (len < 1e-6f) {
            return translation(lx, ly, lz);
        }
        float inv = 1.0f / len;
        float half = angleRad * 0.5f;
        float s = (float) Math.sin(half);
        float c = (float) Math.cos(half);
        return new JointTransform(lx, ly, lz, ax * inv * s, ay * inv * s, az * inv * s, c).normalized();
    }

    public static JointTransform fromEulerDeg(float lx, float ly, float lz, float rxDeg, float ryDeg, float rzDeg) {
        double hx = Math.toRadians(rxDeg) * 0.5;
        double hy = Math.toRadians(ryDeg) * 0.5;
        double hz = Math.toRadians(rzDeg) * 0.5;

        double cx = Math.cos(hx), sx = Math.sin(hx);
        double cy = Math.cos(hy), sy = Math.sin(hy);
        double cz = Math.cos(hz), sz = Math.sin(hz);

        // Intrinsic Y * X * Z
        float qw = (float) (cy * cx * cz + sy * sx * sz);
        float qx = (float) (cy * sx * cz + sy * cx * sz);
        float qy = (float) (sy * cx * cz - cy * sx * sz);
        float qz = (float) (cy * cx * sz - sy * sx * cz);
        return new JointTransform(lx, ly, lz, qx, qy, qz, qw).normalized();
    }

    public JointTransform withRotation(float nqx, float nqy, float nqz, float nqw) {
        return new JointTransform(lx, ly, lz, nqx, nqy, nqz, nqw).normalized();
    }

    public JointTransform multiplyRotation(float rqx, float rqy, float rqz, float rqw) {
        float nqx = qw * rqx + qx * rqw + qy * rqz - qz * rqy;
        float nqy = qw * rqy - qx * rqz + qy * rqw + qz * rqx;
        float nqz = qw * rqz + qx * rqy - qy * rqx + qz * rqw;
        float nqw = qw * rqw - qx * rqx - qy * rqy - qz * rqz;
        return new JointTransform(lx, ly, lz, nqx, nqy, nqz, nqw).normalized();
    }

    public JointTransform normalized() {
        float normSq = qx * qx + qy * qy + qz * qz + qw * qw;
        if (normSq < 1e-12f) {
            return new JointTransform(lx, ly, lz, 0.0f, 0.0f, 0.0f, 1.0f);
        }
        float inv = 1.0f / (float) Math.sqrt(normSq);
        return new JointTransform(lx, ly, lz, qx * inv, qy * inv, qz * inv, qw * inv);
    }

    /**
     * Writes a column-major 4x4 matrix into out[offset..offset+15].
     */
    public void toMatrix4x4(float[] out, int offset) {
        float xx = qx * qx;
        float yy = qy * qy;
        float zz = qz * qz;
        float xy = qx * qy;
        float xz = qx * qz;
        float yz = qy * qz;
        float wx = qw * qx;
        float wy = qw * qy;
        float wz = qw * qz;

        out[offset + 0] = 1.0f - 2.0f * (yy + zz);
        out[offset + 1] = 2.0f * (xy + wz);
        out[offset + 2] = 2.0f * (xz - wy);
        out[offset + 3] = 0.0f;

        out[offset + 4] = 2.0f * (xy - wz);
        out[offset + 5] = 1.0f - 2.0f * (xx + zz);
        out[offset + 6] = 2.0f * (yz + wx);
        out[offset + 7] = 0.0f;

        out[offset + 8] = 2.0f * (xz + wy);
        out[offset + 9] = 2.0f * (yz - wx);
        out[offset + 10] = 1.0f - 2.0f * (xx + yy);
        out[offset + 11] = 0.0f;

        out[offset + 12] = lx;
        out[offset + 13] = ly;
        out[offset + 14] = lz;
        out[offset + 15] = 1.0f;
    }
}
