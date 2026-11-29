package com.isekai.rpg.combat.sweep;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.BodySubVolume;
import com.isekai.rpg.combat.sweep.ArticulatedTargetVolume.Box3f;
import com.isekai.rpg.combat.sweep.BladeClashHook.BladeClashContext;
import com.isekai.rpg.combat.sweep.BladeClashHook.BladeClashOutcome;
import com.isekai.rpg.combat.sweep.HitResolutionHook.BodyHitContext;
import com.isekai.rpg.combat.sweep.HitResolutionHook.BodyHitOutcome;
import com.isekai.rpg.defense.HitLocation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consecutive-tick swept blade collision engine (A2):
 * - Substepped blade sweep (t-1 .. t) against target body/vital sub-volumes and opponent blade sweeps
 * - Intra-tick chronological ordering (tInTick in [0, 1]) with blade-first priority within BLADE_PRIORITY_EPSILON
 * - Multi-target cleave support (maxHitsPerTick = Integer.MAX_VALUE)
 * - Idempotent dedup by (sessionId, attackId, hitSeq, targetUuid) and canonical BladeClashKey
 */
public final class BladeSweepEngine {

    public static final int SWEEP_SUBSTEPS = 24;
    public static final float BLADE_CLASH_RADIUS = 0.14f;
    public static final double BLADE_PRIORITY_EPSILON = 0.08;

    public record AttackHitKey(UUID sessionId, long attackId, int hitSeq, UUID targetUuid) {
    }

    private record AttackClashKey(long attackId, int hitSeq, UUID targetUuid) {
    }

    public record BladeClashKey(long lowAttackId, long highAttackId, int clashSeq) {
        public static BladeClashKey canonical(long a, long b, int seq) {
            return a <= b ? new BladeClashKey(a, b, seq) : new BladeClashKey(b, a, seq);
        }
    }

    public record BladeContactDetail(
            double minDistance,
            double attackerBladeFrac,
            double defenderBladeFrac,
            double clashRadius
    ) {
    }

    public record SweepTickEvent(
            boolean bladeClash,
            UUID targetId,
            double tInTick,
            Vec3f contactPoint,
            HitLocation location,
            boolean vitalHit,
            BladeClashOutcome clashOutcome,
            BodyHitOutcome bodyOutcome
    ) {
    }

    private sealed interface CandidateContact permits BladeContact, BodyContact {
        UUID targetId();
        double tInTick();
        int priorityRank(); // 0 = blade, 1 = body
    }

    private record BladeContact(
            ArticulatedTargetVolume target,
            double tInTick,
            Vec3f contactPoint,
            BladeContactDetail detail
    ) implements CandidateContact {
        @Override public UUID targetId() { return target.targetId(); }
        @Override public int priorityRank() { return 0; }
    }

    private record BodyContact(
            ArticulatedTargetVolume target,
            double tInTick,
            HitLocation location,
            boolean vitalHit,
            Vec3f contactPoint
    ) implements CandidateContact {
        @Override public UUID targetId() { return target.targetId(); }
        @Override public int priorityRank() { return 1; }
    }

    private final Set<AttackHitKey> confirmedHitKeys = ConcurrentHashMap.newKeySet();
    private final Set<BladeClashKey> confirmedClashKeys = ConcurrentHashMap.newKeySet();
    private final Set<AttackClashKey> clashBlockedHitKeys = ConcurrentHashMap.newKeySet();
    private final Map<AttackClashKey, BladeClashOutcome> persistedClashOutcomes = new ConcurrentHashMap<>();
    private final Set<AttackClashKey> emittedClashEventKeys = ConcurrentHashMap.newKeySet();
    private final Map<BladeClashKey, BladeContactDetail> contactDetails = new ConcurrentHashMap<>();

    public BladeContactDetail getContactDetail(long attackIdA, long attackIdB, int hitSeq) {
        return contactDetails.get(BladeClashKey.canonical(attackIdA, attackIdB, hitSeq));
    }

    public boolean hasConfirmedHit(UUID sessionId, long attackId, int hitSeq, UUID targetUuid) {
        return confirmedHitKeys.contains(new AttackHitKey(sessionId, attackId, hitSeq, targetUuid));
    }

    public boolean isClashBlocked(UUID sessionId, long attackId, int hitSeq, UUID targetUuid) {
        return clashBlockedHitKeys.contains(new AttackClashKey(attackId, hitSeq, targetUuid));
    }

    public void clearEpisodeState() {
        confirmedHitKeys.clear();
        confirmedClashKeys.clear();
        clashBlockedHitKeys.clear();
        persistedClashOutcomes.clear();
        emittedClashEventKeys.clear();
        contactDetails.clear();
    }

    public List<SweepTickEvent> sweepAndResolve(
            long serverTick,
            UUID sessionId,
            UUID attackerId,
            long attackId,
            int hitSeq,
            Vec3f prevBase,
            Vec3f prevTip,
            Vec3f currBase,
            Vec3f currTip,
            double baseDamage,
            float powerMultiplier,
            int attackerPowerGear,
            boolean attackerFastThrust,
            boolean attackerBackInput,
            List<ArticulatedTargetVolume> targets,
            int maxHitsPerTick,
            BladeClashHook clashHook,
            HitResolutionHook hitHook
    ) {
        if (targets == null || targets.isEmpty() || !isFiniteVec(prevBase) || !isFiniteVec(prevTip)
                || !isFiniteVec(currBase) || !isFiniteVec(currTip)) {
            return List.of();
        }
        BladeClashHook effectiveClashHook = clashHook != null ? clashHook : BladeClashHook.PASSTHROUGH;
        Objects.requireNonNull(hitHook, "hitHook must not be null");

        List<CandidateContact> candidates = new ArrayList<>();
        for (ArticulatedTargetVolume target : targets) {
            if (target == null || target.targetId().equals(attackerId)) {
                continue;
            }
            if (target.hasActiveWeapon()
                    && isFiniteVec(target.oppPrevBase()) && isFiniteVec(target.oppPrevTip())
                    && isFiniteVec(target.oppCurrBase()) && isFiniteVec(target.oppCurrTip())) {
                BladeContact bc = testSweptBladeVsWeapon(prevBase, prevTip, currBase, currTip, target);
                if (bc != null) {
                    candidates.add(bc);
                }
            }
            BodyContact body = testSweptBladeVsBody(prevBase, prevTip, currBase, currTip, target);
            if (body != null) {
                candidates.add(body);
            }
        }

        if (candidates.isEmpty()) {
            return List.of();
        }

        // Enforce blade-first priority within BLADE_PRIORITY_EPSILON using a transitive scalar sort key
        Map<UUID, Double> minBodyTByTarget = new HashMap<>();
        for (CandidateContact c : candidates) {
            if (c instanceof BodyContact) {
                minBodyTByTarget.merge(c.targetId(), c.tInTick(), Math::min);
            }
        }
        record OrderedContact(CandidateContact contact, double sortT) {}
        List<OrderedContact> ordered = new ArrayList<>(candidates.size());
        for (CandidateContact c : candidates) {
            double sortT = c.tInTick();
            if (c instanceof BladeContact) {
                Double bodyT = minBodyTByTarget.get(c.targetId());
                if (bodyT != null && Math.abs(c.tInTick() - bodyT) <= BLADE_PRIORITY_EPSILON) {
                    sortT = Math.min(c.tInTick(), bodyT) - 1e-6;
                }
            }
            ordered.add(new OrderedContact(c, sortT));
        }
        ordered.sort((a, b) -> {
            int cmpT = Double.compare(a.sortT(), b.sortT());
            if (cmpT != 0) {
                return cmpT;
            }
            return Integer.compare(a.contact().priorityRank(), b.contact().priorityRank());
        });

        List<SweepTickEvent> events = new ArrayList<>();
        int hitsApplied = 0;

        for (OrderedContact oc : ordered) {
            CandidateContact c = oc.contact();
            if (c instanceof BladeContact bc) {
                AttackClashKey fwdClashKey = new AttackClashKey(attackId, hitSeq, bc.targetId());
                BladeClashKey clashKey = BladeClashKey.canonical(attackId, bc.target().oppAttackId(), hitSeq);
                if (confirmedClashKeys.add(clashKey)) {
                    if (bc.detail() != null) {
                        contactDetails.put(clashKey, bc.detail());
                    }
                    BladeClashOutcome outcome = effectiveClashHook.resolveBladeClash(new BladeClashContext(
                            serverTick,
                            attackerId,
                            attackId,
                            attackerPowerGear,
                            attackerFastThrust,
                            attackerBackInput,
                            bc.targetId(),
                            bc.target().oppAttackId(),
                            bc.target().oppPowerGear(),
                            bc.target().oppBackInput(),
                            bc.tInTick(),
                            bc.contactPoint()
                    ));
                    if (outcome != null && outcome.matched()) {
                        persistedClashOutcomes.put(fwdClashKey, outcome);
                        if (outcome.blocksBodyPenetration()) {
                            clashBlockedHitKeys.add(fwdClashKey);
                        }
                        emittedClashEventKeys.add(fwdClashKey);
                        events.add(new SweepTickEvent(
                                true, bc.targetId(), bc.tInTick(), bc.contactPoint(),
                                null, false, outcome, null
                        ));
                        if (bc.target().oppAttackId() > 0) {
                            boolean revBlocksBody = outcome.defenderStopped()
                                    || (outcome.blocksBodyPenetration() && !outcome.attackerStopped() && !outcome.defenderStopped());
                            double revWeakMult = (!outcome.defenderStopped()
                                    && outcome.weakSideBodyDamageMultiplier() > 0.0
                                    && outcome.weakSideBodyDamageMultiplier() < 1.0)
                                    ? outcome.weakSideBodyDamageMultiplier()
                                    : (outcome.defenderStopped() ? 0.0 : 1.0);
                            BladeClashOutcome revOutcome = new BladeClashOutcome(
                                    outcome.matched(),
                                    revBlocksBody,
                                    outcome.defenderStopped(),
                                    outcome.attackerStopped(),
                                    revWeakMult,
                                    outcome.clashTypeTag()
                            );
                            AttackClashKey revClashKey = new AttackClashKey(
                                    bc.target().oppAttackId(), hitSeq, attackerId);
                            persistedClashOutcomes.put(revClashKey, revOutcome);
                            if (revBlocksBody) {
                                clashBlockedHitKeys.add(revClashKey);
                            }
                        }
                    }
                } else {
                    BladeClashOutcome existing = persistedClashOutcomes.get(fwdClashKey);
                    if (existing != null && existing.matched() && emittedClashEventKeys.add(fwdClashKey)) {
                        events.add(new SweepTickEvent(
                                true, bc.targetId(), bc.tInTick(), bc.contactPoint(),
                                null, false, existing, null
                        ));
                    }
                }
            } else if (c instanceof BodyContact body) {
                if (hitsApplied >= maxHitsPerTick) {
                    continue;
                }
                AttackClashKey clashLookupKey = new AttackClashKey(attackId, hitSeq, body.targetId());
                if (clashBlockedHitKeys.contains(clashLookupKey)) {
                    continue;
                }
                AttackHitKey hitKey = new AttackHitKey(sessionId, attackId, hitSeq, body.targetId());
                if (!confirmedHitKeys.add(hitKey)) {
                    continue;
                }
                BladeClashOutcome priorClash = persistedClashOutcomes.getOrDefault(clashLookupKey, BladeClashOutcome.NO_CLASH);
                BodyHitOutcome bodyOutcome = hitHook.resolveBodyHit(new BodyHitContext(
                        serverTick,
                        attackerId,
                        body.targetId(),
                        attackId,
                        hitSeq,
                        body.location(),
                        body.vitalHit(),
                        body.tInTick(),
                        body.contactPoint(),
                        body.target().armorGrade(),
                        body.target().hasDefensePool(),
                        baseDamage,
                        powerMultiplier,
                        attackerFastThrust,
                        priorClash
                ));
                hitsApplied++;
                events.add(new SweepTickEvent(
                        false, body.targetId(), body.tInTick(), body.contactPoint(),
                        body.location(), body.vitalHit(), priorClash, bodyOutcome
                ));
            }
        }
        return events;
    }

    public static boolean wouldSweepHitTarget(
            Vec3f prevBase,
            Vec3f prevTip,
            Vec3f currBase,
            Vec3f currTip,
            ArticulatedTargetVolume target
    ) {
        if (target == null || !isFiniteVec(prevBase) || !isFiniteVec(prevTip)
                || !isFiniteVec(currBase) || !isFiniteVec(currTip)) {
            return false;
        }
        return testSweptBladeVsBody(prevBase, prevTip, currBase, currTip, target) != null;
    }

    private static BladeContact testSweptBladeVsWeapon(
            Vec3f prevBase, Vec3f prevTip, Vec3f currBase, Vec3f currTip, ArticulatedTargetVolume target
    ) {
        double radiusSq = BLADE_CLASH_RADIUS * BLADE_CLASH_RADIUS;
        int firstHitIdx = -1;
        double bestDistSq = Double.POSITIVE_INFINITY;
        SegmentDistanceResult bestDist = null;

        for (int i = 0; i <= SWEEP_SUBSTEPS; i++) {
            float u = i / (float) SWEEP_SUBSTEPS;
            Vec3f ab = lerpVec(prevBase, currBase, u);
            Vec3f at = lerpVec(prevTip, currTip, u);
            Vec3f ob = lerpVec(target.oppPrevBase(), target.oppCurrBase(), u);
            Vec3f ot = lerpVec(target.oppPrevTip(), target.oppCurrTip(), u);
            SegmentDistanceResult dist = segmentSegmentClosest(ab, at, ob, ot);
            if (dist.distanceSq <= radiusSq) {
                if (firstHitIdx < 0) {
                    firstHitIdx = i;
                }
                if (dist.distanceSq < bestDistSq) {
                    bestDistSq = dist.distanceSq;
                    bestDist = dist;
                }
            } else if (firstHitIdx >= 0) {
                break; // end of first contiguous contact interval
            }
        }
        if (bestDist == null) {
            return null;
        }
        float contactU = firstHitIdx / (float) SWEEP_SUBSTEPS;
        BladeContactDetail detail = new BladeContactDetail(
                Math.sqrt(bestDist.distanceSq),
                bestDist.s,
                bestDist.t,
                BLADE_CLASH_RADIUS
        );
        return new BladeContact(target, contactU, bestDist.midpoint, detail);
    }

    private static BodyContact testSweptBladeVsBody(
            Vec3f prevBase, Vec3f prevTip, Vec3f currBase, Vec3f currTip, ArticulatedTargetVolume target
    ) {
        Box3f broad = target.broadphaseAabb();
        if (broad == null || !broad.isFinite()) {
            return null;
        }
        List<BodySubVolume> parts = target.bodyParts();
        if (parts.isEmpty()) {
            return null;
        }

        double bestU = Double.POSITIVE_INFINITY;
        HitLocation bestLoc = HitLocation.TORSO;
        boolean bestVital = false;
        Vec3f bestPt = null;

        for (int i = 0; i <= SWEEP_SUBSTEPS; i++) {
            float u = i / (float) SWEEP_SUBSTEPS;
            Vec3f b = lerpVec(prevBase, currBase, u);
            Vec3f t = lerpVec(prevTip, currTip, u);
            // Quick broadphase reject for this substep
            if (intersectSegmentBox(b, t, broad) == null) {
                continue;
            }
            for (BodySubVolume part : parts) {
                if (!part.bounds().isFinite()) {
                    continue;
                }
                Vec3f hit = intersectSegmentBox(b, t, part.bounds());
                if (hit != null) {
                    // At same u, prefer vitalZone or higher priority sub-volume (vitals are listed first)
                    if (u < bestU || (u == bestU && part.vitalZone() && !bestVital)) {
                        bestU = u;
                        bestLoc = part.location();
                        bestVital = part.vitalZone();
                        bestPt = hit;
                    }
                    if (part.vitalZone()) {
                        break;
                    }
                }
            }
            if (bestPt != null) {
                break; // earliest substep hit found
            }
        }

        // Fast tip-to-tip swept edge check if discrete substeps stepped over a thin corner
        if (bestPt == null && intersectSegmentBox(prevTip, currTip, broad) != null) {
            for (BodySubVolume part : parts) {
                if (!part.bounds().isFinite()) {
                    continue;
                }
                Vec3f hit = intersectSegmentBox(prevTip, currTip, part.bounds());
                if (hit != null) {
                    bestU = 0.5;
                    bestLoc = part.location();
                    bestVital = part.vitalZone();
                    bestPt = hit;
                    break;
                }
            }
        }

        return bestPt != null ? new BodyContact(target, bestU, bestLoc, bestVital, bestPt) : null;
    }

    public static Vec3f intersectSegmentBox(Vec3f p0, Vec3f p1, Box3f box) {
        if (!isFiniteVec(p0) || !isFiniteVec(p1) || box == null || !box.isFinite()) {
            return null;
        }
        double dx = p1.x() - p0.x();
        double dy = p1.y() - p0.y();
        double dz = p1.z() - p0.z();

        double tMin = 0.0;
        double tMax = 1.0;

        double[][] axes = {
                {p0.x(), dx, box.minX(), box.maxX()},
                {p0.y(), dy, box.minY(), box.maxY()},
                {p0.z(), dz, box.minZ(), box.maxZ()}
        };
        for (double[] ax : axes) {
            double o = ax[0];
            double d = ax[1];
            double lo = ax[2];
            double hi = ax[3];
            if (Math.abs(d) < 1e-9) {
                if (o < lo || o > hi) {
                    return null;
                }
            } else {
                double invD = 1.0 / d;
                double t1 = (lo - o) * invD;
                double t2 = (hi - o) * invD;
                if (t1 > t2) {
                    double tmp = t1;
                    t1 = t2;
                    t2 = tmp;
                }
                tMin = Math.max(tMin, t1);
                tMax = Math.min(tMax, t2);
                if (tMin > tMax) {
                    return null;
                }
            }
        }
        double hitT = Math.max(0.0, Math.min(1.0, tMin));
        return new Vec3f(
                (float) (p0.x() + dx * hitT),
                (float) (p0.y() + dy * hitT),
                (float) (p0.z() + dz * hitT)
        );
    }

    private record SegmentDistanceResult(double distanceSq, Vec3f midpoint, double s, double t) {
    }

    private static SegmentDistanceResult segmentSegmentClosest(Vec3f p1, Vec3f q1, Vec3f p2, Vec3f q2) {
        double d1x = q1.x() - p1.x(), d1y = q1.y() - p1.y(), d1z = q1.z() - p1.z();
        double d2x = q2.x() - p2.x(), d2y = q2.y() - p2.y(), d2z = q2.z() - p2.z();
        double rx = p1.x() - p2.x(), ry = p1.y() - p2.y(), rz = p1.z() - p2.z();

        double a = d1x * d1x + d1y * d1y + d1z * d1z;
        double e = d2x * d2x + d2y * d2y + d2z * d2z;
        double f = d2x * rx + d2y * ry + d2z * rz;

        double s;
        double t;
        if (a <= 1e-12 && e <= 1e-12) {
            s = 0.0;
            t = 0.0;
        } else if (a <= 1e-12) {
            s = 0.0;
            t = clamp01(f / e);
        } else {
            double c = d1x * rx + d1y * ry + d1z * rz;
            if (e <= 1e-12) {
                t = 0.0;
                s = clamp01(-c / a);
            } else {
                double b = d1x * d2x + d1y * d2y + d1z * d2z;
                double denom = a * e - b * b;
                if (denom != 0.0) {
                    s = clamp01((b * f - c * e) / denom);
                } else {
                    s = 0.0;
                }
                t = (b * s + f) / e;
                if (t < 0.0) {
                    t = 0.0;
                    s = clamp01(-c / a);
                } else if (t > 1.0) {
                    t = 1.0;
                    s = clamp01((b - c) / a);
                }
            }
        }

        double c1x = p1.x() + d1x * s, c1y = p1.y() + d1y * s, c1z = p1.z() + d1z * s;
        double c2x = p2.x() + d2x * t, c2y = p2.y() + d2y * t, c2z = p2.z() + d2z * t;
        double dx = c1x - c2x, dy = c1y - c2y, dz = c1z - c2z;
        Vec3f mid = new Vec3f((float) ((c1x + c2x) * 0.5), (float) ((c1y + c2y) * 0.5), (float) ((c1z + c2z) * 0.5));
        return new SegmentDistanceResult(dx * dx + dy * dy + dz * dz, mid, s, t);
    }

    private static double clamp01(double v) {
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static boolean isFiniteVec(Vec3f v) {
        return v != null && Float.isFinite(v.x()) && Float.isFinite(v.y()) && Float.isFinite(v.z());
    }

    private static Vec3f lerpVec(Vec3f a, Vec3f b, float u) {
        return new Vec3f(
                a.x() + (b.x() - a.x()) * u,
                a.y() + (b.y() - a.y()) * u,
                a.z() + (b.z() - a.z()) * u
        );
    }
}
