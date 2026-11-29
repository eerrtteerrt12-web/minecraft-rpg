package com.isekai.rpg.combat.skill;

/**
 * Declarative skill metadata including straight vs Control-unlocked curved derivative
 * and explicit per-skill movement/dodge/parry/cancel tick windows (B6).
 */
public record SkillDefinition(
        String skillId,
        String displayName,
        String straightClipId,
        String curvedLeftClipId,
        String curvedRightClipId,
        double controlThreshold,
        int defaultGestureWindowTicks,
        float moveUnlockTick,
        float dodgeUnlockTick,
        float parryStartTick,
        float parryEndTick,
        float cancelUnlockTick,
        double baseDamage,
        boolean stationary
) {
    public enum SkillForm {
        STRAIGHT,
        CURVED_LEFT,
        CURVED_RIGHT
    }

    public boolean canMoveAt(float clipTick) {
        return !stationary || clipTick >= moveUnlockTick;
    }

    public boolean canDodgeAt(float clipTick) {
        return clipTick >= dodgeUnlockTick;
    }

    public boolean canParryAt(float clipTick) {
        return clipTick >= parryStartTick && clipTick <= parryEndTick;
    }

    public boolean canCancelAt(float clipTick) {
        return clipTick >= cancelUnlockTick;
    }
}
