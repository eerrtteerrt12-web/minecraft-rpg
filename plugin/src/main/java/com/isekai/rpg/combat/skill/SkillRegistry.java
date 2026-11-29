package com.isekai.rpg.combat.skill;

import com.isekai.combat.shared.joint.JointPoseEvaluator;
import com.isekai.combat.shared.protocol.CombatChannelConstants;
import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.combat.skill.SkillDefinition.SkillForm;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java skill catalog & player default form / gesture window settings (B6).
 */
public final class SkillRegistry {

    public static final String SKILL_CHOGOSOK_SLASH = "CHOGOSOK_SLASH";

    private static final SkillDefinition CHOGOSOK = new SkillDefinition(
            SKILL_CHOGOSOK_SLASH,
            "초고속 베기",
            JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_STRAIGHT,
            JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_L,
            JointPoseEvaluator.CLIP_SKILL_CHOGOSOK_CURVED_R,
            CombatBalanceConfig.SKILL_CURVE_CONTROL_THRESHOLD,
            CombatBalanceConfig.SKILL_GESTURE_DEFAULT_TICKS,
            14.0f, // moveUnlockTick
            11.0f, // dodgeUnlockTick
            3.0f,  // parryStartTick
            7.0f,  // parryEndTick
            12.0f, // cancelUnlockTick
            11.5,  // baseDamage
            true   // stationary
    );

    private final Map<UUID, Integer> playerGestureWindowTicks = new ConcurrentHashMap<>();
    private final Map<UUID, SkillForm> playerDefaultForm = new ConcurrentHashMap<>();

    public SkillDefinition getPrimarySkill() {
        return CHOGOSOK;
    }

    public SkillDefinition getSkill(String skillId) {
        if (SKILL_CHOGOSOK_SLASH.equalsIgnoreCase(skillId)) {
            return CHOGOSOK;
        }
        return CHOGOSOK;
    }

    public void setGestureWindowTicks(UUID playerId, int ticks) {
        if (playerId != null) {
            int clamped = Math.max(CombatBalanceConfig.SKILL_GESTURE_MIN_TICKS,
                    Math.min(CombatBalanceConfig.SKILL_GESTURE_MAX_TICKS, ticks));
            playerGestureWindowTicks.put(playerId, clamped);
        }
    }

    public int getGestureWindowTicks(UUID playerId) {
        return playerId == null
                ? CHOGOSOK.defaultGestureWindowTicks()
                : playerGestureWindowTicks.getOrDefault(playerId, CHOGOSOK.defaultGestureWindowTicks());
    }

    public void setDefaultSkillForm(UUID playerId, SkillForm form) {
        if (playerId != null && form != null) {
            playerDefaultForm.put(playerId, form);
        }
    }

    public SkillForm getDefaultSkillForm(UUID playerId) {
        return playerId == null ? SkillForm.STRAIGHT : playerDefaultForm.getOrDefault(playerId, SkillForm.STRAIGHT);
    }

    public boolean isCurveUnlocked(SkillDefinition def, double effectiveControl) {
        return effectiveControl >= def.controlThreshold();
    }

    public String clipForForm(SkillDefinition def, SkillForm form) {
        return switch (form) {
            case STRAIGHT -> def.straightClipId();
            case CURVED_LEFT -> def.curvedLeftClipId();
            case CURVED_RIGHT -> def.curvedRightClipId();
        };
    }

    public SkillForm resolveGestureForm(UUID playerId, SkillDefinition def, double effectiveControl, int gestureDir, float mouseDeltaYaw) {
        if (!isCurveUnlocked(def, effectiveControl)) {
            return SkillForm.STRAIGHT;
        }
        if (gestureDir == CombatChannelConstants.GESTURE_LEFT || mouseDeltaYaw <= -CombatBalanceConfig.SKILL_GESTURE_YAW_TRIGGER_DEG) {
            return SkillForm.CURVED_LEFT;
        }
        if (gestureDir == CombatChannelConstants.GESTURE_RIGHT || mouseDeltaYaw >= CombatBalanceConfig.SKILL_GESTURE_YAW_TRIGGER_DEG) {
            return SkillForm.CURVED_RIGHT;
        }
        if (gestureDir == CombatChannelConstants.GESTURE_DEFAULT) {
            return getDefaultSkillForm(playerId);
        }
        return null; // still waiting for gesture
    }

    public void clearPlayerPreferences(UUID playerId) {
        if (playerId != null) {
            playerGestureWindowTicks.remove(playerId);
            playerDefaultForm.remove(playerId);
        }
    }
}
