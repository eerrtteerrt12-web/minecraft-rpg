package com.isekai.combat.shared.motion;

import com.isekai.combat.shared.math.Vec3;

/**
 * 시각 t(틱)에서 모션 파일로부터 계산한 손잡이(sword_hilt)·칼끝(sword_tip) 위치.
 * 좌표: 00번 4장 플레이어 기준(발 중앙 원점, +x 오른쪽, +y 위, +z 앞) 또는 월드 좌표(문맥에 따름).
 */
public record BladeSample(double tickTime, Vec3 hiltPos, Vec3 tipPos, double capsuleRadius) {

    /** 02번 3장 칼날 구역 */
    public enum BladeZone {
        BASE("밑동", 0.00, 0.15, 0.40, 0.30, 0.90),
        MIDDLE("중간", 0.15, 0.55, 0.80, 0.30, 1.00),
        CENTER_OF_PERCUSSION("타격 중심", 0.55, 0.90, 1.00, 0.30, 0.85),
        TIP("칼끝", 0.90, 1.00, 0.85, 1.00, 0.50);

        private final String koreanLabel;
        private final double minRatio, maxRatio, slashDamageMult, thrustDamageMult, parryContactCoef;

        BladeZone(String koreanLabel, double minRatio, double maxRatio, double slash, double thrust, double parry) {
            this.koreanLabel = koreanLabel;
            this.minRatio = minRatio;
            this.maxRatio = maxRatio;
            this.slashDamageMult = slash;
            this.thrustDamageMult = thrust;
            this.parryContactCoef = parry;
        }

        public String koreanLabel() { return koreanLabel; }
        public double minRatio() { return minRatio; }
        public double maxRatio() { return maxRatio; }
        public double slashDamageMult() { return slashDamageMult; }
        public double thrustDamageMult() { return thrustDamageMult; }
        /** 03번 4.1 접촉 계수 */
        public double parryContactCoef() { return parryContactCoef; }

        public static BladeZone fromRatio(double u01) {
            double r = Math.max(0.0, Math.min(1.0, u01));
            if (r < 0.15) return BASE;
            if (r < 0.55) return MIDDLE;
            if (r < 0.90) return CENTER_OF_PERCUSSION;
            return TIP;
        }
    }

    public double bladeLength() {
        return hiltPos.distanceTo(tipPos);
    }
}
