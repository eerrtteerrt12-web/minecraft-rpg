package com.isekai.combat.shared.protocol;

/**
 * Shared protocol constants for isekai:combat_v1 Paper <-> Fabric plugin messaging.
 */
public final class CombatChannelConstants {

    public static final String CHANNEL_ID = "isekai:combat_v1";
    public static final int MAX_C2S_BYTES = 32767;
    public static final int MAX_S2C_BYTES = 1_048_576;
    public static final int SERVER_TICK_RATE = 20;

    // C2S Packet Types
    public static final int PKT_C2S_HANDSHAKE = 0x01;
    public static final int PKT_C2S_CLOCK_PING = 0x02;
    public static final int PKT_C2S_INPUT_FRAME = 0x03;
    public static final int PKT_C2S_LOCKON_QUERY = 0x04;
    public static final int PKT_C2S_V1_TOOL_ACTION = 0x05;
    public static final int PKT_C2S_V1_REQUEST_STATE = 0x06;

    // S2C Packet Types
    public static final int PKT_S2C_HANDSHAKE_ACK = 0x81;
    public static final int PKT_S2C_CLOCK_PONG = 0x82;
    public static final int PKT_S2C_COMBAT_SNAPSHOT = 0x83;
    public static final int PKT_S2C_POSE_STREAM = 0x84;
    public static final int PKT_S2C_DEBUG_BLADE_STATE = 0x85;
    public static final int PKT_S2C_TELEGRAPH_EVENT = 0x86;
    public static final int PKT_S2C_PVP_INSIGHT_SNAPSHOT = 0x87;
    public static final int PKT_S2C_COMBAT_VFX_EVENT = 0x88;
    public static final int PKT_S2C_LOCKON_RESULT = 0x89;
    public static final int PKT_S2C_V1_TOOL_ACK = 0x8A;
    public static final int PKT_S2C_V1_TRIAL_STATE = 0x8B;
    public static final int PKT_S2C_V1_JUDGMENT_LOG_BATCH = 0x8C;

    public static final int V1_MAX_LOG_BATCH_ENTRIES = 32;

    // Attack actions
    public static final int ACTION_NONE = 0;
    public static final int ACTION_SLASH = 1;
    public static final int ACTION_THRUST = 2;
    public static final int ACTION_SKILL = 3;
    public static final int ACTION_DEFLECT_BACK = 4;
    public static final int ACTION_TEST_PELVIS_ROT = 5;
    public static final int ACTION_TEST_WRIST_ROT = 6;
    public static final int ACTION_ROLL = 7;
    public static final int ACTION_TOGGLE_COMBAT = 8;

    // Movement masks (C2sInputFrame.moveMask)
    public static final int MOVE_MASK_FORWARD = 0x01;
    public static final int MOVE_MASK_BACK = 0x02;
    public static final int MOVE_MASK_LEFT = 0x04;
    public static final int MOVE_MASK_RIGHT = 0x08;
    public static final int MOVE_MASK_SPRINT = 0x10;
    public static final int MOVE_MASK_JUMP = 0x20;
    public static final int MOVE_MASK_SNEAK = 0x40;

    // Dash directions (C2sInputFrame.dashDir)
    public static final int DASH_NONE = 0;
    public static final int DASH_FORWARD = 1;
    public static final int DASH_BACK = 2;
    public static final int DASH_LEFT = 3;
    public static final int DASH_RIGHT = 4;
    public static final int DASH_FWD_LEFT = 5;
    public static final int DASH_FWD_RIGHT = 6;
    public static final int DASH_BACK_LEFT = 7;
    public static final int DASH_BACK_RIGHT = 8;

    // Skill gesture directions (C2sInputFrame.skillGestureDir)
    public static final int GESTURE_NONE = 0;
    public static final int GESTURE_LEFT = 1;
    public static final int GESTURE_RIGHT = 2;
    public static final int GESTURE_DEFAULT = 3;

    // Input flags (C2sInputFrame.flags)
    public static final int IN_FLAG_DRAW_TOGGLE = 0x01;
    public static final int IN_FLAG_SHEATHE = 0x02;
    public static final int IN_FLAG_LOCKON_SKILL = 0x04;
    public static final int IN_FLAG_DASH = 0x08;
    public static final int IN_FLAG_ROLL = 0x10;
    public static final int IN_FLAG_JUMP = 0x20;
    public static final int IN_FLAG_BACK_INPUT = 0x40;
    public static final int IN_FLAG_DRAW = 0x80;

    // Rebound metadata bitfields (C2sInputFrame.reboundMeta)
    public static final int REBOUND_SPEED_WHEEL = 0x01;
    public static final int REBOUND_POWER_WHEEL = 0x02;
    public static final int REBOUND_SIDE_BUTTON = 0x04;
    public static final int REBOUND_CUSTOM_KEY = 0x08;

    // Snapshot flags (S2cCombatSnapshot.flags; 0x01 = swing active preserved)
    public static final int SNAP_FLAG_SWING_ACTIVE = 0x01;
    public static final int SNAP_FLAG_COMBAT_DRAWN = 0x02;
    public static final int SNAP_FLAG_DRAWING = 0x04;
    public static final int SNAP_FLAG_SHEATHING = 0x08;
    public static final int SNAP_FLAG_CRITICAL_STAGGER = 0x10;
    public static final int SNAP_FLAG_LOCKED_ON = 0x20;
    public static final int SNAP_FLAG_SKILL_WINDOW_OPEN = 0x40;
    public static final int SNAP_FLAG_ZERO_STAMINA_LOCK = 0x80;

    // Pose entity flags (PoseEntityEntry.flags; 0x01 = visible preserved)
    public static final int POSE_FLAG_VISIBLE = 0x01;
    public static final int POSE_FLAG_COMBAT_DRAWN = 0x02;
    public static final int POSE_FLAG_TRANSITIONING = 0x04;
    public static final int POSE_FLAG_STAGGERED = 0x08;
    public static final int POSE_FLAG_LOCKED_ON = 0x10;

    // Telegraph shapes & parry disclosure levels
    public static final int TELEGRAPH_SWEEP_ARC = 0;
    public static final int TELEGRAPH_RECT_CORRIDOR = 1;
    public static final int TELEGRAPH_CIRCLE_AOE = 2;
    public static final int TELEGRAPH_DUAL_OVERLAP = 3;

    public static final int PARRY_INFO_NONE = 0;
    public static final int PARRY_INFO_PARRYABLE = 1;
    public static final int PARRY_INFO_TIER = 2;

    // PvP Circle states
    public static final int CIRCLE_NONE = 0;
    public static final int CIRCLE_ACTIVE = 1;
    public static final int CIRCLE_PAUSED = 2;
    public static final int CIRCLE_ENDED = 3;

    // Combat VFX event types
    public static final int VFX_GRAZE = 0;
    public static final int VFX_EQUAL_CLASH = 1;
    public static final int VFX_POWER_OVERWHELM = 2;
    public static final int VFX_DEFLECT = 3;
    public static final int VFX_CROSS_COUNTER = 4;
    public static final int VFX_VITAL_HIT = 5;
    public static final int VFX_DEFENSE_SHATTER = 6;
    public static final int VFX_HITSTOP = 7;
    public static final int VFX_CRITICAL_STAGGER = 8;
    public static final int VFX_AUTO_DODGE = 9;

    // Rejection reason codes
    public static final int REJECT_NONE = 0;
    public static final int REJECT_NOT_ACCEPTED = 1;
    public static final int REJECT_SCHEMA_MISMATCH = 2;
    public static final int REJECT_STALE_EPISODE = 3;
    public static final int REJECT_DUPLICATE_OR_OLD_SEQ = 4;
    public static final int REJECT_LATE_TICK_WINDOW = 5;
    public static final int REJECT_EARLY_TICK_WINDOW = 6;
    public static final int REJECT_NOT_COMBAT_MODE = 7;
    public static final int REJECT_STAGGERED = 8;
    public static final int REJECT_NO_TARGET = 9;
    public static final int REJECT_OUT_OF_RANGE = 10;
    public static final int REJECT_NO_LOS = 11;

    private CombatChannelConstants() {
    }
}
