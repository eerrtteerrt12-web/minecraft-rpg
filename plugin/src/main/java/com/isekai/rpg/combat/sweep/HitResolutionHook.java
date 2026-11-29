package com.isekai.rpg.combat.sweep;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;

import java.util.UUID;

/**
 * Post-sweep body hit resolution boundary connecting BladeSweepEngine to A3 DirectDamageRouter
 * and M3b C1/C3/C4/C5 systems.
 */
@FunctionalInterface
public interface HitResolutionHook {

    record BodyHitContext(
            long serverTick,
            UUID attackerId,
            UUID targetId,
            long attackId,
            int hitSeq,
            HitLocation location,
            boolean vitalHit,
            double tInTick,
            Vec3f contactPoint,
            ArmorGrade armorGrade,
            boolean targetHasDefensePool,
            double baseDamage,
            double powerMultiplier,
            boolean fastThrust,
            BladeClashHook.BladeClashOutcome clashOutcome
    ) {
    }

    record BodyHitOutcome(
            DefenseHitResult defenseResult,
            double hpDamageApplied,
            boolean lethal,
            String tag
    ) {
    }

    BodyHitOutcome resolveBodyHit(BodyHitContext context);
}
