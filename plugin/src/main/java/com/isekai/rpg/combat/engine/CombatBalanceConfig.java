package com.isekai.rpg.combat.engine;

/**
 * Central tunable V1 combat balance parameters (M3a B1-B6, A5).
 * Isolated here so M5 (V1-2) and live tuning can adjust values cleanly without altering engine logic.
 */
public final class CombatBalanceConfig {

    // Gear & Stamina (B1, B2)
    public static final int MAX_GEAR_TIER = 3;
    public static final double GEAR_TIER1_STAT_REQ = 8.0;
    public static final double GEAR_TIER2_STAT_REQ = 14.0;
    public static final double GEAR_TIER3_STAT_REQ = 22.0;

    public static final double BASE_STAMINA_AT_VIT10 = 100.0;
    public static final double STAMINA_PER_VIT = 4.0;
    public static final double MIN_MAX_STAMINA = 60.0;
    public static final double MAX_MAX_STAMINA = 300.0;

    public static final double[] BASE_MAINT_PER_SEC = {0.0, 2.0, 4.0, 8.0};
    public static final double SPEED_GEAR_STEP_UP_COST = 6.0;
    public static final double POWER_GEAR_STEP_UP_COST = 0.0;
    public static final double DASH_STAMINA_COST = 12.0;
    public static final double AUTO_DODGE_STAMINA_COST = 10.0;
    public static final double ZERO_STAMINA_UNLOCK_THRESHOLD = 10.0;
    public static final float ZERO_STAMINA_MOVE_MULTIPLIER = 0.45f;

    public static final float[] MOVE_SPEED_BY_GEAR = {1.00f, 1.15f, 1.30f, 1.48f};
    public static final float[] ACTION_SPEED_BY_GEAR = {1.00f, 1.12f, 1.25f, 1.40f};
    public static final float[] POWER_MULT_BY_GEAR = {1.00f, 1.20f, 1.45f, 1.75f};

    public static final int GEAR_BUFFER_TICKS = 4; // ~0.20s at 20 TPS

    // Movement & Dash/Jump (B3)
    public static final int DASH_BURST_TICKS = 4;
    public static final int DASH_DECEL_TICKS = 4;
    public static final int DASH_PUSH_OFF_COOLDOWN_TICKS = 3;
    public static final int DASH_TO_JUMP_LINK_TICKS = 2;
    public static final int ROLL_DURATION_TICKS = 6;
    public static final int POST_ROLL_GRACE_TICKS = 6;
    public static final int POST_JUMP_GRACE_TICKS = 4;

    // Basic Slash Curve & Wobble (B4)
    public static final int MIN_CURVE_WINDOW_TICKS = 2;
    public static final int MAX_CURVE_WINDOW_TICKS = 4;
    public static final double WOBBLE_GRACE_MARGIN = 4.0;
    public static final double MAX_WOBBLE_DEG = 28.0;

    // Skill Derivative (B6)
    public static final double SKILL_CURVE_CONTROL_THRESHOLD = 16.0;
    public static final int SKILL_GESTURE_MIN_TICKS = 10;
    public static final int SKILL_GESTURE_DEFAULT_TICKS = 15;
    public static final int SKILL_GESTURE_MAX_TICKS = 20;
    public static final float SKILL_GESTURE_YAW_TRIGGER_DEG = 8.0f;

    // Draw / Lock-On (A5)
    public static final double LOCKON_MAX_RANGE_BLOCKS = 12.0;
    public static final double LOCKON_CONE_DEG = 60.0;
    public static final double LOCKON_EXPLICIT_CONE_DEG = 75.0;
    public static final int LOCKON_CAMERA_RETURN_TICKS = 4;

    // M3b: Vitals & Defense (C1)
    public static final double VITAL_BASE_MULTIPLIER = 1.20;
    public static final double VITAL_DEX_BONUS_PER_POINT = 0.01;
    public static final double VITAL_DEX_BONUS_CAP = 0.20;
    public static final double INSIGHT_PARTIAL_REVEAL_THRESHOLD = 12.0;
    public static final double INSIGHT_FULL_REVEAL_THRESHOLD = 18.0;
    public static final double GOLEM_DEFAULT_MAX_DEFENSE = 120.0;
    public static final double GOLEM_DEFAULT_SHELL_HARDNESS = 0.45;

    // M3b: Blade Clash, Graze & Power Overwhelm (C2)
    public static final double BLADE_GRAZE_DIST_RATIO = 0.72;
    public static final double BLADE_GRAZE_TIP_FRAC = 0.88;
    public static final double GRAZE_BODY_DAMAGE_MULT = 0.80;
    public static final double EQUAL_CLASH_POWER_TOLERANCE = 0.10;
    public static final int EQUAL_CLASH_PAUSE_TICKS = 2;
    public static final double POWER_OVERWHELM_WEAK_MULT = 0.55;
    public static final double POWER_OVERWHELM_KNOCKBACK = 1.60;

    // M3b: Deflect & Cross Counter (C3)
    public static final int DEFLECT_WINDOW_TICKS = 3;
    public static final int CROSS_COUNTER_WINDOW_TICKS = 6;
    public static final int CROSS_COUNTER_RETREAT_FORFEIT_TICKS = 2;
    public static final double CROSS_COUNTER_MULTIPLIER = 1.25;
    public static final int DEFLECTED_BASE_RECOVERY_TICKS = 8;

    // M3b: Stagger & Critical Stagger (C4)
    public static final double STAGGER_THRESHOLD_BASE = 100.0;
    public static final int CRITICAL_STAGGER_DURATION_TICKS = 25;
    public static final double BASE_STAGGER_DECAY_PER_SEC = 6.0;
    public static final double STAGGER_DECAY_PER_VIT = 0.40;
    public static final double POWER_CLASH_BASE_STAGGER = 24.0;
    public static final double PARRY_FOLLOWUP_STAGGER_BONUS = 1.30;

    // M3b: Soft vs Armored Balance (C5)
    public static final double[] POWER_SWING_STAMINA_COST = {0.0, 1.5, 3.0, 5.0};

    // M3d: Humanoid PvP Circles, Frozen engagementAgi, Ambush, Insight, PvE Aggro & Ranged Validation (E1-E5)
    public static final double PVP_DEFAULT_BASELINE_AGI = 12.0;
    public static final double PVP_AGI_ADJUSTMENT_RATIO = 0.50;
    public static final double PVP_MIN_ENGAGEMENT_AGI = 6.0;
    public static final double PVP_MAX_ENGAGEMENT_AGI = 22.0;
    public static final long PVP_CIRCLE_GEOMETRY_INTERVAL_TICKS = 4L;
    public static final double PVP_CIRCLE_BASE_RADIUS = 5.5;
    public static final double PVP_CIRCLE_EXTRA_PARTICIPANT_RADIUS = 1.5;
    public static final double PVP_CIRCLE_AGI_RADIUS_SCALE = 0.08;
    public static final double PVP_CIRCLE_MIN_RADIUS = 4.5;
    public static final double PVP_CIRCLE_MAX_RADIUS = 16.0;
    public static final double PVP_AMBUSH_REACTION_ADVANTAGE = 6.0;
    public static final double PVP_EXTREME_AGI_GAP_DODGE = 18.0;

    public static final double PVP_INSIGHT_STAGE2_DIFF = 4.0;
    public static final double PVP_INSIGHT_STAGE3_DIFF = 8.0;
    public static final double PVP_INSIGHT_STAGE4_DIFF = 14.0;

    public static final double PVE_AGGRO_DEFAULT_BASE_RADIUS = 8.0;
    public static final double PVE_AGGRO_GOLEM_BASE_RADIUS = 12.0;
    public static final double RANGED_PVP_MIN_DISTANCE_BLOCKS = 8.0;

    private CombatBalanceConfig() {
    }
}
