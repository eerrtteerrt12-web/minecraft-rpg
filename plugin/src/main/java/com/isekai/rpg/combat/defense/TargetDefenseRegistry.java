package com.isekai.rpg.combat.defense;

import com.isekai.rpg.combat.engine.CombatBalanceConfig;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime registry for non-player defense pools and soft/armored shell profiles (C1, C5).
 * Mirrors DefaultUnifiedDefenseService conservation and exhaustion math identically without
 * invoking ProfileService.createOrLoad, guaranteeing zero players/<mob-uuid>.yml creation.
 */
public final class TargetDefenseRegistry {

    public record TargetHitResolution(
            DefenseHitResult defenseResult,
            boolean shatteredThisHit,
            TargetCombatProfile profileAfter
    ) {
    }

    private final Map<UUID, TargetCombatProfile> profiles = new ConcurrentHashMap<>();

    public void register(TargetCombatProfile profile) {
        Objects.requireNonNull(profile, "profile must not be null");
        profiles.put(profile.targetId(), profile);
    }

    public TargetCombatProfile get(UUID targetId) {
        return targetId == null ? null : profiles.get(targetId);
    }

    public TargetCombatProfile getOrCreate(UUID targetId, boolean hasDefensePool, ArmorGrade armorGrade) {
        Objects.requireNonNull(targetId, "targetId must not be null");
        return profiles.computeIfAbsent(targetId, id -> {
            if (!hasDefensePool) {
                return TargetCombatProfile.softDirectHp(id);
            }
            ArmorGrade grade = armorGrade != null ? armorGrade : ArmorGrade.LIGHT;
            if (grade == ArmorGrade.HEAVY) {
                return TargetCombatProfile.ironGolem(id);
            }
            double shell = grade == ArmorGrade.MEDIUM ? 0.25 : 0.10;
            return TargetCombatProfile.armoredEntity(
                    id,
                    grade,
                    60.0,
                    shell,
                    VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO
            );
        });
    }

    public TargetHitResolution applyHit(
            UUID targetId,
            double rawDamage,
            HitLocation location,
            ArmorGrade overrideGrade,
            boolean defaultHasDefensePool
    ) {
        return applyHit(targetId, rawDamage, location, overrideGrade, defaultHasDefensePool, 1.0);
    }

    public TargetHitResolution applyHit(
            UUID targetId,
            double rawDamage,
            HitLocation location,
            ArmorGrade overrideGrade,
            boolean defaultHasDefensePool,
            double bonusMultiplier
    ) {
        Objects.requireNonNull(targetId, "targetId must not be null");
        if (!Double.isFinite(rawDamage)) {
            throw new IllegalArgumentException("rawDamage must be finite: " + rawDamage);
        }
        if (!Double.isFinite(bonusMultiplier)) {
            throw new IllegalArgumentException("bonusMultiplier must be finite: " + bonusMultiplier);
        }

        TargetCombatProfile currentProfile = getOrCreate(targetId, defaultHasDefensePool, overrideGrade);
        if (!currentProfile.hasDefensePool()) {
            double safeDmg = rawDamage > 0.0 ? DefaultUnifiedDefenseService.round2(rawDamage) : 0.0;
            DefenseHitResult res = new DefenseHitResult(0.0, safeDmg, 0.0, 0.0, true);
            return new TargetHitResolution(res, false, currentProfile);
        }

        HitLocation effectiveLoc = location != null ? location : HitLocation.TORSO;
        ArmorGrade effectiveGrade = overrideGrade != null ? overrideGrade : currentProfile.armorGrade();
        double current = Math.max(0.0, currentProfile.currentDefense());
        double maxDef = Math.max(0.0, currentProfile.maxDefense());
        double aEff = effectiveGrade.amplification() * Math.max(1.0, bonusMultiplier);

        if (rawDamage <= 0.0) {
            double remaining = DefaultUnifiedDefenseService.clampZero(DefaultUnifiedDefenseService.round2(current));
            boolean exhausted = (remaining == 0.0);
            DefenseHitResult res = new DefenseHitResult(0.0, 0.0, remaining, DefaultUnifiedDefenseService.round2(maxDef), exhausted);
            return new TargetHitResolution(res, false, currentProfile);
        }

        double wLoc = effectiveLoc.weight();
        double drainNeeded = (rawDamage * wLoc) / aEff;
        double absorbed;
        double overflow;
        double remaining;
        boolean exhausted;

        if (current >= drainNeeded) {
            absorbed = DefaultUnifiedDefenseService.round2(rawDamage);
            overflow = 0.0;
            remaining = DefaultUnifiedDefenseService.clampZero(DefaultUnifiedDefenseService.round2(current - drainNeeded));
            exhausted = (remaining == 0.0);
        } else {
            double absorbedRaw = Math.min(rawDamage, current * (aEff / wLoc));
            absorbed = DefaultUnifiedDefenseService.round2(absorbedRaw);
            overflow = DefaultUnifiedDefenseService.round2(Math.max(0.0, DefaultUnifiedDefenseService.round2(rawDamage) - absorbed));
            remaining = 0.0;
            exhausted = true;
        }

        boolean shatteredNow = current > 0.0 && exhausted;
        TargetCombatProfile updated = currentProfile.withCurrentDefense(remaining);
        profiles.put(targetId, updated);
        DefenseHitResult res = new DefenseHitResult(absorbed, overflow, remaining, DefaultUnifiedDefenseService.round2(maxDef), exhausted);
        return new TargetHitResolution(res, shatteredNow, updated);
    }

    public DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade) {
        return applyHit(
                request.playerId(),
                request.rawDamage(),
                request.location(),
                armorGrade,
                true,
                1.0
        ).defenseResult();
    }

    public void restoreDefense(UUID targetId, double amount) {
        if (targetId == null || !Double.isFinite(amount) || amount < 0.0) {
            return;
        }
        profiles.computeIfPresent(targetId, (id, profile) -> {
            if (!profile.hasDefensePool()) {
                return profile;
            }
            return profile.withCurrentDefense(Math.min(profile.maxDefense(), profile.currentDefense() + amount));
        });
    }

    public int resolveExposedVitalMask(UUID targetId) {
        TargetCombatProfile p = targetId == null ? null : profiles.get(targetId);
        return p != null ? p.exposedVitalMask() : (VitalZoneResolver.VITAL_BIT_HEAD | VitalZoneResolver.VITAL_BIT_TORSO);
    }

    public double resolveShellHardness(UUID targetId, ArmorGrade grade, boolean hasDefensePool) {
        TargetCombatProfile p = targetId == null ? null : profiles.get(targetId);
        if (p != null) {
            return p.shellHardness();
        }
        if (!hasDefensePool) {
            return 0.0;
        }
        if (grade == ArmorGrade.HEAVY) {
            return CombatBalanceConfig.GOLEM_DEFAULT_SHELL_HARDNESS;
        }
        if (grade == ArmorGrade.MEDIUM) {
            return 0.25;
        }
        return 0.0;
    }

    public void resetTarget(UUID targetId) {
        if (targetId != null) {
            profiles.computeIfPresent(targetId, (id, p) -> p.resetToMaxDefense());
        }
    }

    public void remove(UUID targetId) {
        if (targetId != null) {
            profiles.remove(targetId);
        }
    }

    public void resetAllForEpisode() {
        for (Map.Entry<UUID, TargetCombatProfile> e : profiles.entrySet()) {
            e.setValue(e.getValue().resetToMaxDefense());
        }
    }

    public void clearAll() {
        profiles.clear();
    }
}
