package com.isekai.rpg.combat;

import com.isekai.rpg.core.CombatIntegrationHook;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import com.isekai.rpg.defense.HitLocation;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.Objects;

/**
 * Paper integration hook supplied by M3 to ArmorAttributeListener via IsekaiRpgRuntime.
 * Safe when Bukkit.getServer() == null (standalone tests).
 */
public final class M3CombatIntegrationHook implements CombatIntegrationHook {

    private final CombatResolverService combatResolverService;
    private final ProfileService profileService;
    private volatile Plugin plugin;

    public M3CombatIntegrationHook(CombatResolverService combatResolverService, ProfileService profileService) {
        this.combatResolverService = Objects.requireNonNull(combatResolverService, "combatResolverService must not be null");
        this.profileService = profileService;
    }

    public void setPlugin(Plugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public HitLocation resolveHitLocation(EntityDamageEvent event, Player victim) {
        HitLocation resolved = HitLocationResolver.resolve(event, victim);
        return resolved != null ? resolved : HitLocation.TORSO;
    }

    @Override
    public double applyCombatWeightAndKnockback(EntityDamageEvent event, Player victim, HitLocation location) {
        if (event == null || victim == null) {
            return 0.0;
        }
        HitLocation effectiveLoc = location != null ? location : HitLocation.TORSO;
        ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(victim);

        int attackerStr = 10;
        if (event instanceof EntityDamageByEntityEvent ebe && profileService != null) {
            Player attacker = extractPlayerAttacker(ebe);
            if (attacker != null && profileService.hasPersistedProfile(attacker.getUniqueId())) {
                PlayerRpgProfile attProfile = profileService.createOrLoad(attacker.getUniqueId());
                attackerStr = (int) Math.round(attProfile.getEffectiveStat(StatType.STR));
            }
        }

        int victimAgi = 10;
        double victimFatigue = 0.0;
        if (profileService != null && profileService.hasPersistedProfile(victim.getUniqueId())) {
            PlayerRpgProfile vicProfile = profileService.createOrLoad(victim.getUniqueId());
            victimAgi = (int) Math.round(vicProfile.getEffectiveStat(StatType.AGI));
            victimFatigue = vicProfile.getCondition().getFatigue();
        }

        double rawDamage = Double.isFinite(event.getDamage()) ? Math.max(0.0, event.getDamage()) : 0.0;
        double kbMagnitude = combatResolverService.computeKnockbackMagnitude(
                rawDamage, grade, attackerStr, victimAgi, victimFatigue, effectiveLoc);

        Plugin activePlugin = this.plugin;
        if (Bukkit.getServer() != null
                && activePlugin != null
                && activePlugin.isEnabled()
                && event instanceof EntityDamageByEntityEvent ebe
                && !event.isCancelled()
                && kbMagnitude > 0.0) {
            Entity damager = ebe.getDamager();
            Vector delta = victim.getLocation().toVector().subtract(damager.getLocation().toVector());
            delta.setY(0.0);
            if (delta.lengthSquared() > 1e-6) {
                delta.normalize();
                double horizontalImpulse = Math.min(1.5, kbMagnitude * 0.12);
                double verticalImpulse = Math.min(0.45, 0.14 + kbMagnitude * 0.03);
                Vector push = delta.multiply(horizontalImpulse).setY(verticalImpulse);
                Bukkit.getScheduler().runTask(activePlugin, () -> {
                    if (victim.isOnline() && !victim.isDead()) {
                        Vector current = victim.getVelocity();
                        victim.setVelocity(new Vector(
                                (current.getX() * 0.4) + push.getX(),
                                Math.max(current.getY(), push.getY()),
                                (current.getZ() * 0.4) + push.getZ()
                        ));
                    }
                });
            }
        }

        return kbMagnitude;
    }

    private static Player extractPlayerAttacker(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Player p) {
            return p;
        }
        if (damager instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            return p;
        }
        return null;
    }
}
