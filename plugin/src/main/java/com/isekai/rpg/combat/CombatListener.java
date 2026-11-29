package com.isekai.rpg.combat;

import com.isekai.rpg.combat.defense.TargetCombatProfile;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.combat.engine.CombatEngineService;
import com.isekai.rpg.combat.pvp.CombatCircleService;
import com.isekai.rpg.combat.pvp.HumanoidPvpOpponentService;
import com.isekai.rpg.combat.pvp.RangedPvpValidationService;
import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.entity.EndgameService;
import com.isekai.rpg.entity.HamletIronGolemSpawner;
import com.isekai.rpg.entity.StarterZoneEntityTagger;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Handles attacker-side RPG stat/class scaling and non-player boss hit-location mechanics
 * at EventPriority.NORMAL (before ArmorAttributeListener at EventPriority.HIGH).
 * Also enforces the A3 dedicated-melee double-apply guard at EventPriority.LOWEST so vanilla
 * EntityDamageByEntityEvent never double-applies alongside BladeSweepEngine + DirectDamageRouter.
 *
 * CRITICAL INVARIANT: Never invokes UnifiedDefenseService.applyHit on Player victims here;
 * ArmorAttributeListener already performs single-pass UnifiedDefenseService absorption at HIGH.
 */
public final class CombatListener implements Listener {

    private static final double COMBAT_SWING_EXERTION = 0.15;

    private final ProfileService profileService;
    private final DefaultUnifiedDefenseService defaultDefenseService;
    private final EndgameService endgameService;
    private final Predicate<UUID> dedicatedCombatGuard;
    private volatile TargetDefenseRegistry targetDefenseRegistry;
    private volatile CombatEngineService combatEngineService;
    private volatile CombatCircleService combatCircleService;
    private volatile RangedPvpValidationService rangedPvpValidationService;
    private volatile HumanoidPvpOpponentService humanoidOpponentService;

    public CombatListener(
            ProfileService profileService,
            DefaultUnifiedDefenseService defaultDefenseService,
            EndgameService endgameService
    ) {
        this(profileService, defaultDefenseService, endgameService, id -> false);
    }

    public CombatListener(
            ProfileService profileService,
            DefaultUnifiedDefenseService defaultDefenseService,
            EndgameService endgameService,
            Predicate<UUID> dedicatedCombatGuard
    ) {
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.defaultDefenseService = Objects.requireNonNull(defaultDefenseService, "defaultDefenseService must not be null");
        this.endgameService = Objects.requireNonNull(endgameService, "endgameService must not be null");
        this.dedicatedCombatGuard = dedicatedCombatGuard != null ? dedicatedCombatGuard : id -> false;
    }

    public void setTargetDefenseRegistry(TargetDefenseRegistry targetDefenseRegistry) {
        this.targetDefenseRegistry = targetDefenseRegistry;
    }

    public void setM3dServices(
            CombatEngineService engine,
            CombatCircleService circleService,
            RangedPvpValidationService rangedService,
            HumanoidPvpOpponentService opponentService
    ) {
        this.combatEngineService = engine;
        this.combatCircleService = circleService;
        this.rangedPvpValidationService = rangedService;
        this.humanoidOpponentService = opponentService;
    }

    private static boolean isTrialHumanoidOpponent(Entity entity) {
        return entity != null
                && HumanoidPvpOpponentService.ENTITY_KEY_HUMANOID_OPPONENT.equals(
                        StarterZoneEntityTagger.readEntityKey(entity));
    }

    public boolean shouldCancelDedicatedMelee(UUID attackerId, EntityDamageEvent.DamageCause cause) {
        if (attackerId == null || cause == null) {
            return false;
        }
        if (cause != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && cause != EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK) {
            return false;
        }
        return dedicatedCombatGuard.test(attackerId);
    }

    public boolean isItemUseAllowed(UUID entityId) {
        return true;
    }

    /**
     * Authoritative C4 contract: consumables/items remain usable even during Critical Stagger
     * or active dedicated combat stances (never cancelled by melee/stagger locks).
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onPlayerItemConsume(PlayerItemConsumeEvent event) {
        // Intentionally non-cancelling: item usage is permitted during Critical Stagger.
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProjectileLaunch(ProjectileLaunchEvent event) {
        RangedPvpValidationService ranged = this.rangedPvpValidationService;
        CombatEngineService eng = this.combatEngineService;
        if (ranged == null || eng == null) {
            return;
        }
        Projectile proj = event.getEntity();
        if (!(proj.getShooter() instanceof LivingEntity shooter)) {
            return;
        }
        if (!(shooter instanceof Player) && !isTrialHumanoidOpponent(shooter)) {
            return;
        }
        Location loc = shooter.getLocation();
        long tick = eng.advanceCanonicalPaperTick(0L);
        long ep = eng.currentEpisodeGenId();
        ranged.registerLaunch(
                proj.getUniqueId(),
                shooter.getUniqueId(),
                proj.getType().name(),
                loc.getX(), loc.getY(), loc.getZ(),
                tick,
                ep
        );
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onEntityTarget(EntityTargetEvent event) {
        if (isTrialHumanoidOpponent(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onEntityCombust(EntityCombustEvent event) {
        if (isTrialHumanoidOpponent(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void guardDedicatedMelee(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        Entity victim = event.getEntity();

        // E1: Trial humanoid opponents never deal vanilla Husk melee damage (must go via CombatEngineService)
        if (isTrialHumanoidOpponent(damager)) {
            event.setCancelled(true);
            return;
        }

        // E5: Tracked PvP ranged/projectile hits bypass vanilla damage and validate via RangedPvpValidationService
        if (damager instanceof Projectile proj && victim instanceof LivingEntity livingVictim) {
            RangedPvpValidationService ranged = this.rangedPvpValidationService;
            CombatEngineService eng = this.combatEngineService;
            if (proj.getShooter() instanceof Entity shooter && isTrialHumanoidOpponent(shooter)
                    && (ranged == null || !ranged.isTracked(proj.getUniqueId()))) {
                event.setCancelled(true);
                return;
            }
            boolean victimPvp = (livingVictim instanceof Player) || isTrialHumanoidOpponent(livingVictim);
            if (ranged != null && eng != null && victimPvp && ranged.isTracked(proj.getUniqueId())) {
                event.setCancelled(true);
                HitLocation hitLoc = HitLocationResolver.resolve(event, livingVictim);
                ArmorGrade grade = livingVictim instanceof Player p
                        ? ArmorGradeResolver.resolvePlayerArmor(p)
                        : resolveNonPlayerArmor(livingVictim);
                boolean hasPool = livingVictim instanceof Player || resolveNonPlayerHasPool(livingVictim);
                Location impactLoc = livingVictim.getLocation();
                ranged.validateAndApplyImpact(
                        proj.getUniqueId(),
                        livingVictim.getUniqueId(),
                        impactLoc.getX(), impactLoc.getY(), impactLoc.getZ(),
                        Math.max(1.0, event.getDamage()),
                        hitLoc,
                        grade,
                        hasPool,
                        eng.advanceCanonicalPaperTick(0L),
                        eng.currentEpisodeGenId()
                );
                return;
            }
        }

        Player attacker = resolvePlayerAttacker(damager);
        UUID attackerId = attacker != null ? attacker.getUniqueId() : damager.getUniqueId();
        if (shouldCancelDedicatedMelee(attackerId, event.getCause())) {
            event.setCancelled(true);
            return;
        }
        // E4: Block PvP melee damage during CIRCLE_PAUSED even if attacker wasn't in swing lock
        CombatCircleService circles = this.combatCircleService;
        if (circles != null
                && (event.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || event.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK)
                && circles.isPvpMeleeBlocked(attackerId, victim.getUniqueId())) {
            event.setCancelled(true);
        }
    }

    private ArmorGrade resolveNonPlayerArmor(LivingEntity le) {
        if (targetDefenseRegistry != null) {
            TargetCombatProfile tcp = targetDefenseRegistry.get(le.getUniqueId());
            if (tcp != null) {
                return tcp.armorGrade();
            }
        }
        return ArmorGrade.NONE_SHIRT;
    }

    private boolean resolveNonPlayerHasPool(LivingEntity le) {
        if (targetDefenseRegistry != null) {
            TargetCombatProfile tcp = targetDefenseRegistry.get(le.getUniqueId());
            if (tcp != null) {
                return tcp.hasDefensePool();
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof LivingEntity victim)) {
            return;
        }
        HitLocation hitLocation = HitLocationResolver.resolve(event, victim);

        Player attacker = resolvePlayerAttacker(event.getDamager());
        if (attacker != null) {
            PlayerRpgProfile profile = profileService.createOrLoad(attacker.getUniqueId());
            double str = profile.getEffectiveStat(StatType.STR);
            double mult = Math.max(0.2, 1.0 + (str - 10.0) * 0.03);
            if (profile.getCondition().isStatPenalizedHunger()) {
                mult *= 0.80;
            }
            JobClass job = profile.getJobClass();
            if (job == JobClass.SWORDSMAN && (hitLocation == HitLocation.HEAD || hitLocation == HitLocation.TORSO)) {
                mult *= 1.10;
            } else if ((job == JobClass.DUELIST || job == JobClass.BLADE_MASTER) && hitLocation == HitLocation.HEAD) {
                mult *= 1.15;
            }
            double baseDamage = event.getDamage();
            double scaledDamage = (Double.isFinite(baseDamage) && baseDamage > 0.0)
                    ? baseDamage * mult
                    : Math.max(0.0, baseDamage);
            if (Double.isFinite(baseDamage) && !Double.isFinite(scaledDamage)) {
                scaledDamage = Double.MAX_VALUE;
            }
            event.setDamage(Math.max(0.0, scaledDamage));

            defaultDefenseService.markCombatActivity(attacker.getUniqueId());
            profile.getCondition().applyExertion(COMBAT_SWING_EXERTION);
        }

        if (!(victim instanceof Player)) {
            String entityKey = StarterZoneEntityTagger.readEntityKey(victim);
            if ("ANGEL_OF_DOOM".equals(entityKey)) {
                HitLocation shieldLoc = readShieldLocation(victim);
                if (hitLocation == shieldLoc) {
                    event.setDamage(event.getDamage() * 0.35);
                }
            } else if ("SCIENTIST_BOSS".equals(entityKey)) {
                double effectiveDamage = endgameService.recordBossHit(hitLocation, event.getDamage());
                event.setDamage(effectiveDamage);
                AttributeInstance maxHpAttr = victim.getAttribute(Attribute.MAX_HEALTH);
                if (maxHpAttr != null && maxHpAttr.getValue() > 0.0) {
                    double projectedHp = Math.max(0.0, victim.getHealth() - event.getFinalDamage());
                    endgameService.updateScientistBossHpRatio(projectedHp / maxHpAttr.getValue());
                }
            } else if (HamletIronGolemSpawner.HAMLET_IRON_GOLEM.equals(entityKey)
                    && targetDefenseRegistry != null) {
                DefenseHitResult defRes = targetDefenseRegistry.applyHit(
                        victim.getUniqueId(),
                        Math.max(0.0, event.getDamage()),
                        hitLocation,
                        ArmorGrade.HEAVY,
                        true
                ).defenseResult();
                event.setDamage(defRes.overflowHpDamage());
            }
        }
    }

    private static Player resolvePlayerAttacker(Entity damager) {
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            return shooter;
        }
        return null;
    }

    private static HitLocation readShieldLocation(LivingEntity entity) {
        String raw = entity.getPersistentDataContainer().get(
                StarterZoneEntityTagger.KEY_SHIELD_LOCATION,
                PersistentDataType.STRING
        );
        if (raw == null || raw.isBlank()) {
            return HitLocation.HEAD;
        }
        try {
            return HitLocation.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return HitLocation.HEAD;
        }
    }
}
