package com.isekai.rpg.defense;

import com.isekai.rpg.core.HumanCondition;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;

/**
 * Default implementation of UnifiedDefenseService following docs/RPG-세부-설계.md §4.
 * Supports both ProfileService-backed runtime mode and stateless unit-test mode.
 */
public final class DefaultUnifiedDefenseService implements UnifiedDefenseService {

    public static final double COMBAT_COOLDOWN_SECONDS = 10.0;

    private final ProfileService profileService;
    private final Map<UUID, Double> standalonePool;
    private volatile BiFunction<UUID, ArmorGrade, Double> bonusMultiplierResolver;

    public DefaultUnifiedDefenseService() {
        this.profileService = null;
        this.standalonePool = new ConcurrentHashMap<>();
        this.bonusMultiplierResolver = null;
    }

    public DefaultUnifiedDefenseService(ProfileService profileService) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.standalonePool = null;
        this.bonusMultiplierResolver = null;
    }

    public void setBonusMultiplierResolver(BiFunction<UUID, ArmorGrade, Double> bonusMultiplierResolver) {
        this.bonusMultiplierResolver = bonusMultiplierResolver;
    }

    @Override
    public DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(armorGrade, "armorGrade must not be null");
        double bonusMultiplier = resolveBonusMultiplier(request.playerId(), armorGrade);
        return applyHit(request, armorGrade, bonusMultiplier);
    }

    @Override
    public DefenseHitResult applyHit(DefenseHitRequest request, ArmorGrade armorGrade, double bonusMultiplier) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(armorGrade, "armorGrade must not be null");
        if (!Double.isFinite(request.rawDamage())) {
            throw new IllegalArgumentException("rawDamage must be finite: " + request.rawDamage());
        }
        if (!Double.isFinite(bonusMultiplier)) {
            throw new IllegalArgumentException("bonusMultiplier must be finite: " + bonusMultiplier);
        }

        UUID playerId = request.playerId();
        double current = Math.max(0.0, getDefense(playerId));
        double maxDef = Math.max(0.0, getMaxDefense(playerId));
        double aEff = armorGrade.amplification() * Math.max(1.0, bonusMultiplier);

        if (request.rawDamage() <= 0.0) {
            double remaining = clampZero(round2(current));
            boolean exhausted = (remaining == 0.0);
            return new DefenseHitResult(0.0, 0.0, remaining, round2(maxDef), exhausted);
        }

        double rawDamage = request.rawDamage();
        double wLoc = request.location().weight();
        double drainNeeded = (rawDamage * wLoc) / aEff;

        double absorbed;
        double overflow;
        double remaining;
        boolean exhausted;

        if (current >= drainNeeded) {
            absorbed = round2(rawDamage);
            overflow = 0.0;
            remaining = clampZero(round2(current - drainNeeded));
            exhausted = (remaining == 0.0);
        } else {
            double absorbedRaw = Math.min(rawDamage, current * (aEff / wLoc));
            absorbed = round2(absorbedRaw);
            overflow = round2(Math.max(0.0, round2(rawDamage) - absorbed));
            remaining = 0.0;
            exhausted = true;
        }

        setStoredDefense(playerId, remaining, true);
        return new DefenseHitResult(absorbed, overflow, remaining, round2(maxDef), exhausted);
    }

    @Override
    public double getDefense(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        if (profileService != null) {
            return profileService.createOrLoad(playerId).getCurrentDefense();
        }
        return standalonePool.computeIfAbsent(playerId, id -> 50.0);
    }

    @Override
    public double getMaxDefense(UUID playerId) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        if (profileService != null) {
            return profileService.createOrLoad(playerId).maxDefense();
        }
        return 50.0;
    }

    @Override
    public void restoreDefense(UUID playerId, double amount) {
        Objects.requireNonNull(playerId, "playerId must not be null");
        if (!Double.isFinite(amount)) {
            throw new IllegalArgumentException("restore amount must be finite: " + amount);
        }
        double current = Math.max(0.0, getDefense(playerId));
        double maxDef = Math.max(0.0, getMaxDefense(playerId));
        double updated = Math.min(maxDef, current + Math.max(0.0, amount));
        setStoredDefense(playerId, updated, false);
    }

    public double tickNaturalRecovery(UUID playerId, double seconds, boolean resting) {
        if (profileService == null || !Double.isFinite(seconds) || seconds <= 0.0) {
            return getDefense(playerId);
        }
        PlayerRpgProfile profile = profileService.createOrLoad(playerId);
        if (profile.getCombatCooldownSeconds() > 0.0) {
            profile.setCombatCooldownSeconds(Math.max(0.0, profile.getCombatCooldownSeconds() - seconds));
            return profile.getCurrentDefense();
        }
        HumanCondition c = profile.getCondition();
        if (!c.canNaturallyRecoverDefense()) {
            return profile.getCurrentDefense();
        }
        double maxDef = profile.maxDefense();
        double vit = profile.getEffectiveStat(StatType.VIT);
        double regenPerSec = maxDef * (0.02 + vit * 0.0005)
                * c.foodRecoveryMultiplier()
                * c.fatigueRecoveryMultiplier(resting);
        double restored = regenPerSec * seconds;
        if (restored > 0.0 && profile.getCurrentDefense() < maxDef) {
            profile.setCurrentDefense(Math.min(maxDef, profile.getCurrentDefense() + restored));
            profileService.save(playerId);
        }
        return profile.getCurrentDefense();
    }

    public void markCombatActivity(UUID playerId) {
        if (profileService != null && playerId != null) {
            PlayerRpgProfile profile = profileService.createOrLoad(playerId);
            profile.setCombatCooldownSeconds(COMBAT_COOLDOWN_SECONDS);
        }
    }

    private double resolveBonusMultiplier(UUID playerId, ArmorGrade armorGrade) {
        BiFunction<UUID, ArmorGrade, Double> resolver = this.bonusMultiplierResolver;
        if (resolver == null) {
            return 1.0;
        }
        Double val = resolver.apply(playerId, armorGrade);
        if (val == null || !Double.isFinite(val)) {
            return 1.0;
        }
        return Math.max(1.0, val);
    }

    private void setStoredDefense(UUID playerId, double value, boolean enterCombatCooldown) {
        if (profileService != null) {
            PlayerRpgProfile profile = profileService.createOrLoad(playerId);
            profile.setCurrentDefense(value);
            if (enterCombatCooldown) {
                profile.setCombatCooldownSeconds(COMBAT_COOLDOWN_SECONDS);
            }
            profileService.save(playerId);
        } else {
            standalonePool.put(playerId, Math.max(0.0, Math.min(50.0, value)));
        }
    }

    public static double round2(double x) {
        return Math.round(x * 100.0) / 100.0;
    }

    public static double clampZero(double x) {
        return (x <= 0.001) ? 0.0 : x;
    }
}
