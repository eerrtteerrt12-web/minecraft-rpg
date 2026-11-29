package com.isekai.rpg.combat;

import com.isekai.rpg.defense.HitLocation;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Locale;

/**
 * Resolves HitLocation (HEAD >= 0.78, TORSO [0.42, 0.78), LIMBS < 0.42) from height ratio,
 * environmental damage causes, projectiles, and melee eye-raytrace per docs/RPG-세부-설계.md §10.2.
 */
public final class HitLocationResolver {

    private static final double MELEE_RAYTRACE_DISTANCE = 6.0;

    private HitLocationResolver() {
    }

    public static HitLocation fromRatio(double ratio) {
        return HitLocation.fromRatio(ratio);
    }

    public static HitLocation fromCause(String cause) {
        if (cause == null || cause.isBlank()) {
            return HitLocation.TORSO;
        }
        String norm = cause.trim().toUpperCase(Locale.ROOT);
        if ("FALL".equals(norm)) {
            return HitLocation.LIMBS;
        }
        if ("FALLING_BLOCK".equals(norm)) {
            return HitLocation.HEAD;
        }
        return HitLocation.TORSO;
    }

    public static HitLocation fromDamageCause(EntityDamageEvent.DamageCause cause) {
        if (cause == null) {
            return HitLocation.TORSO;
        }
        return switch (cause) {
            case FALL -> HitLocation.LIMBS;
            case FALLING_BLOCK -> HitLocation.HEAD;
            default -> HitLocation.TORSO;
        };
    }

    public static HitLocation resolve(EntityDamageEvent event, LivingEntity victim) {
        if (event == null || victim == null) {
            return HitLocation.TORSO;
        }
        double height = victim.getHeight();
        if (!Double.isFinite(height) || height <= 0.0) {
            return fromDamageCause(event.getCause());
        }

        if (event instanceof EntityDamageByEntityEvent ebe) {
            Entity damager = ebe.getDamager();
            if (damager instanceof Projectile proj) {
                double ratio = (proj.getLocation().getY() - victim.getLocation().getY()) / height;
                return fromRatio(ratio);
            }
            if (damager instanceof LivingEntity attacker) {
                Location eye = attacker.getEyeLocation();
                Vector dir = eye.getDirection();
                if (dir.lengthSquared() > 1e-9) {
                    RayTraceResult hit = victim.getBoundingBox().rayTrace(
                            eye.toVector(), dir, MELEE_RAYTRACE_DISTANCE);
                    if (hit != null) {
                        double ratio = (hit.getHitPosition().getY() - victim.getLocation().getY()) / height;
                        return fromRatio(ratio);
                    }
                }
                return HitLocation.TORSO;
            }
        }

        return fromDamageCause(event.getCause());
    }
}
