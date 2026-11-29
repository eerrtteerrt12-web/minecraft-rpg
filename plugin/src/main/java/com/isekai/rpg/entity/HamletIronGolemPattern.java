package com.isekai.rpg.entity;

import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.protocol.CombatChannelConstants;

import java.util.List;
import java.util.Locale;

/**
 * Timing, telegraph shape, parry tier, weaponed stance, and damage catalog
 * shared across Paper Iron Golem trials, TelegraphService (0x86), and 0x84 joint poses (D2).
 */
public record HamletIronGolemPattern(
        String id,
        int preparationTicks,
        int activeTicks,
        int recoveryTicks,
        double reach,
        double damage,
        int shapeType,
        double width,
        double arcDeg,
        boolean weaponed,
        boolean parryable,
        int parryTierRequired,
        int powerGear,
        double staggerGainMult,
        String clipId,
        String limbOrWeaponDescription,
        double defaultSpawnX,
        double defaultSpawnY,
        double defaultSpawnZ,
        float defaultFacingYaw
) {

    public static final double MAX_HEIGHT_DIFFERENCE = 1.85;
    private static final double FRONT_HALF_ANGLE = Math.cos(Math.toRadians(50.0));

    public static final HamletIronGolemPattern FRONT_SMASH = new HamletIronGolemPattern(
            "HAMLET_GOLEM_FRONT_SMASH",
            14, 1, 22,
            2.7, 4.0,
            CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
            1.8, 100.0,
            false, false, 0,
            1, 1.20,
            JointPoseEvaluator.CLIP_GOLEM_FRONT_SMASH,
            "Dual-Arm Overhead Slam (LEFT_ARM + RIGHT_ARM)",
            794.0, 81.0, 650.0, 90.0f
    );

    public static final HamletIronGolemPattern BLADE_SLASH = new HamletIronGolemPattern(
            "HAMLET_GOLEM_BLADE_SLASH",
            12, 4, 16,
            3.2, 6.0,
            CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
            1.8, 140.0,
            true, true, 1,
            1, 1.00,
            JointPoseEvaluator.CLIP_GOLEM_BLADE_SLASH,
            "Forged Golem Blade (WEAPON_BASE -> WEAPON_TIP horizontal sweep)",
            794.0, 81.0, 650.0, 90.0f
    );

    public static final HamletIronGolemPattern HEAVY_CLEAVE = new HamletIronGolemPattern(
            "HAMLET_GOLEM_HEAVY_CLEAVE",
            18, 3, 24,
            3.5, 9.5,
            CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
            2.2, 160.0,
            true, true, 3,
            3, 1.80,
            JointPoseEvaluator.CLIP_GOLEM_HEAVY_CLEAVE,
            "Heavy Golem Greatsword (WEAPON_BASE -> WEAPON_TIP overhead cleave)",
            794.0, 81.0, 650.0, 90.0f
    );

    public static final HamletIronGolemPattern WIDE_SHOCKWAVE = new HamletIronGolemPattern(
            "HAMLET_GOLEM_WIDE_SHOCKWAVE",
            20, 3, 24,
            4.2, 7.5,
            CombatChannelConstants.TELEGRAPH_CIRCLE_AOE,
            8.4, 360.0,
            false, false, 0,
            2, 1.60,
            JointPoseEvaluator.CLIP_GOLEM_WIDE_SHOCKWAVE,
            "Dual-Fist Seismic Shockwave Ring (360° Ground AoE)",
            794.0, 81.0, 650.0, 90.0f
    );

    public static final HamletIronGolemPattern DUAL_OVERLAP = new HamletIronGolemPattern(
            "HAMLET_GOLEM_DUAL_OVERLAP",
            18, 4, 22,
            3.2, 6.5,
            CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP,
            6.4, 360.0,
            false, false, 0,
            2, 1.40,
            JointPoseEvaluator.CLIP_GOLEM_DUAL_OVERLAP,
            "Twin Overlapping Shock Zones (even/odd dual telegraphId rings)",
            794.0, 81.0, 650.0, 90.0f
    );

    private static final List<HamletIronGolemPattern> CATALOG = List.of(
            FRONT_SMASH,
            BLADE_SLASH,
            HEAVY_CLEAVE,
            WIDE_SHOCKWAVE,
            DUAL_OVERLAP
    );

    public HamletIronGolemPattern(
            String id,
            int preparationTicks,
            int activeTicks,
            int recoveryTicks,
            double reach,
            double damage
    ) {
        this(
                id,
                preparationTicks,
                activeTicks,
                recoveryTicks,
                reach,
                damage,
                CombatChannelConstants.TELEGRAPH_SWEEP_ARC,
                1.8,
                100.0,
                false,
                false,
                0,
                1,
                1.0,
                JointPoseEvaluator.CLIP_GOLEM_FRONT_SMASH,
                "Unarmed Smash",
                794.0,
                81.0,
                650.0,
                90.0f
        );
    }

    public static List<HamletIronGolemPattern> allPatterns() {
        return CATALOG;
    }

    public static HamletIronGolemPattern byId(String id) {
        if (id == null || id.isBlank()) {
            return null;
        }
        String norm = id.trim().toUpperCase(Locale.ROOT);
        for (HamletIronGolemPattern p : CATALOG) {
            if (p.id.equalsIgnoreCase(norm)) {
                return p;
            }
        }
        return null;
    }

    public HamletIronGolemPattern withParryTierRequired(int tierOverride) {
        int clamped = Math.max(0, Math.min(3, tierOverride));
        return new HamletIronGolemPattern(
                id, preparationTicks, activeTicks, recoveryTicks, reach, damage,
                shapeType, width, arcDeg, weaponed, clamped > 0, clamped,
                Math.max(powerGear, clamped), staggerGainMult, clipId,
                limbOrWeaponDescription, defaultSpawnX, defaultSpawnY, defaultSpawnZ, defaultFacingYaw
        );
    }

    public int totalTicks() {
        return preparationTicks + activeTicks + recoveryTicks;
    }

    public boolean inReach(double x, double y, double z) {
        double maxYDiff = FRONT_SMASH.id.equals(id) ? 1.25 : MAX_HEIGHT_DIFFERENCE;
        return Math.abs(y) <= maxYDiff && Math.hypot(x, z) <= reach;
    }

    public boolean contains(double x, double y, double z, float yaw) {
        if (!inReach(x, y, z)) {
            return false;
        }
        if (shapeType == CombatChannelConstants.TELEGRAPH_CIRCLE_AOE
                || shapeType == CombatChannelConstants.TELEGRAPH_DUAL_OVERLAP) {
            return true;
        }
        double yawRadians = Math.toRadians(yaw);
        double fwdX = -Math.sin(yawRadians);
        double fwdZ = Math.cos(yawRadians);
        double forward = x * fwdX + z * fwdZ;
        if (shapeType == CombatChannelConstants.TELEGRAPH_RECT_CORRIDOR) {
            double rightX = Math.cos(yawRadians);
            double rightZ = Math.sin(yawRadians);
            double lateral = Math.abs(x * rightX + z * rightZ);
            return forward >= -0.35 && forward <= reach && lateral <= (width * 0.5);
        }
        if (FRONT_SMASH.id.equals(id)) {
            return forward >= Math.hypot(x, z) * FRONT_HALF_ANGLE;
        }
        double halfCos = Math.cos(Math.toRadians(Math.max(30.0, Math.min(350.0, arcDeg)) * 0.5));
        double dist = Math.hypot(x, z);
        return dist <= 0.35 || forward >= dist * halfCos;
    }
}
