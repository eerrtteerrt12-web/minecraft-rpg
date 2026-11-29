package com.isekai.rpg.combat.sweep;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;

import java.util.UUID;

/**
 * M3b extension hook invoked when an attacker's swept blade contacts an opponent's blade
 * before body penetration (C2, C3). Default M3a behavior passes through (NO_CLASH).
 */
@FunctionalInterface
public interface BladeClashHook {

    BladeClashHook PASSTHROUGH = ctx -> BladeClashOutcome.NO_CLASH;

    record BladeClashContext(
            long serverTick,
            UUID attackerId,
            long attackerAttackId,
            int attackerPowerGear,
            boolean attackerFastThrust,
            boolean attackerBackInput,
            UUID defenderId,
            long defenderAttackId,
            int defenderPowerGear,
            boolean defenderBackInput,
            double tInTick,
            Vec3f contactPoint
    ) {
    }

    record BladeClashOutcome(
            boolean matched,
            boolean blocksBodyPenetration,
            boolean attackerStopped,
            boolean defenderStopped,
            double weakSideBodyDamageMultiplier,
            String clashTypeTag
    ) {
        public static final BladeClashOutcome NO_CLASH = new BladeClashOutcome(
                false, false, false, false, 1.0, "NONE"
        );
    }

    BladeClashOutcome resolveBladeClash(BladeClashContext context);
}
