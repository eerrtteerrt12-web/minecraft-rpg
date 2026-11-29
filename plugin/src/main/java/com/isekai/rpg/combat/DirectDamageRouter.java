package com.isekai.rpg.combat;

import com.isekai.combat.shared.joint.JointTransform.Vec3f;
import com.isekai.rpg.combat.defense.TargetDefenseRegistry;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.DefaultUnifiedDefenseService;
import com.isekai.rpg.defense.DefenseHitRequest;
import com.isekai.rpg.defense.DefenseHitResult;
import com.isekai.rpg.defense.HitLocation;
import com.isekai.rpg.defense.UnifiedDefenseService;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import java.util.Objects;
import java.util.UUID;

/**
 * Single-path dedicated combat damage & knockback router (A3):
 * Routes confirmed blade hits directly through UnifiedDefenseService + ProfileService + LivingEntity.setHealth
 * + LivingEntity.setKiller without firing Bukkit EntityDamageByEntityEvent (eliminating vanilla double-apply).
 */
public final class DirectDamageRouter {

    public interface NonPlayerHpHandler {
        /** Applies HP damage to a tracked non-player combatant; returns {hpPre, hpPost, lethal(1/0)} or null. */
        double[] applyHpDamage(UUID targetId, double hpDamage);
        double getHp(UUID targetId);
    }

    public record DirectHitOutcome(
            DefenseHitResult defenseResult,
            double scaledRawDamage,
            double hpDamageApplied,
            boolean lethal,
            double effectiveKnockback
    ) {
    }

    private final UnifiedDefenseService defenseService;
    private final DefaultUnifiedDefenseService defaultDefenseService;
    private final ProfileService profileService;
    private final CombatResolverService combatResolver;
    private volatile TargetDefenseRegistry targetDefenseRegistry;
    private volatile NonPlayerHpHandler nonPlayerHpHandler;
    private volatile Plugin plugin;

    public DirectDamageRouter(
            UnifiedDefenseService defenseService,
            DefaultUnifiedDefenseService defaultDefenseService,
            ProfileService profileService,
            CombatResolverService combatResolver
    ) {
        this.defenseService = Objects.requireNonNull(defenseService, "defenseService must not be null");
        this.defaultDefenseService = defaultDefenseService;
        this.profileService = Objects.requireNonNull(profileService, "profileService must not be null");
        this.combatResolver = Objects.requireNonNull(combatResolver, "combatResolver must not be null");
    }

    public void setTargetDefenseRegistry(TargetDefenseRegistry targetDefenseRegistry) {
        this.targetDefenseRegistry = targetDefenseRegistry;
    }

    public void setNonPlayerHpHandler(NonPlayerHpHandler nonPlayerHpHandler) {
        this.nonPlayerHpHandler = nonPlayerHpHandler;
    }

    public double currentTargetHp(UUID targetId) {
        if (targetId == null) {
            return 0.0;
        }
        if (profileService.hasPersistedProfile(targetId)) {
            return profileService.getHp(targetId);
        }
        NonPlayerHpHandler handler = this.nonPlayerHpHandler;
        if (handler != null) {
            double npcHp = handler.getHp(targetId);
            if (Double.isFinite(npcHp) && npcHp >= 0.0) {
                return npcHp;
            }
        }
        return -1.0;
    }

    public void attachPlugin(Plugin plugin) {
        this.plugin = plugin;
    }

    public DirectHitOutcome applyDedicatedHit(
            UUID attackerId,
            UUID targetId,
            double rawDamage,
            HitLocation location,
            ArmorGrade armorGrade,
            boolean targetHasDefensePool,
            double knockbackMag,
            Vec3f knockbackDir
    ) {
        Objects.requireNonNull(targetId, "targetId must not be null");
        HitLocation effectiveLoc = location != null ? location : HitLocation.TORSO;
        ArmorGrade effectiveGrade = armorGrade != null ? armorGrade : ArmorGrade.NONE_SHIRT;

        double safeRaw = (Double.isFinite(rawDamage) && rawDamage > 0.0) ? rawDamage : 0.0;
        double mult = combatResolver.computeAttackerDamageMultiplier(attackerId);
        double scaledDamage = safeRaw * mult;
        if (!Double.isFinite(scaledDamage)) {
            scaledDamage = Double.MAX_VALUE;
        }

        DefenseHitResult defRes;
        double hpDamage;
        TargetDefenseRegistry nonPlayerReg = this.targetDefenseRegistry;
        if (targetHasDefensePool && !profileService.hasPersistedProfile(targetId) && nonPlayerReg != null) {
            defRes = nonPlayerReg.applyHit(
                    targetId, scaledDamage, effectiveLoc, effectiveGrade, true
            ).defenseResult();
            hpDamage = defRes.overflowHpDamage();
        } else if (targetHasDefensePool) {
            defRes = defenseService.applyHit(
                    new DefenseHitRequest(targetId, scaledDamage, effectiveLoc, "COMBAT_SWEEP"),
                    effectiveGrade
            );
            hpDamage = defRes.overflowHpDamage();
        } else {
            defRes = new DefenseHitResult(0.0, scaledDamage, 0.0, 0.0, true);
            hpDamage = scaledDamage;
        }

        if (defaultDefenseService != null) {
            if (profileService.hasPersistedProfile(targetId)) {
                defaultDefenseService.markCombatActivity(targetId);
            }
            if (attackerId != null && profileService.hasPersistedProfile(attackerId)) {
                defaultDefenseService.markCombatActivity(attackerId);
            }
        }

        boolean lethal = false;
        double authoritativeNpcHpPost = -1.0;
        if (hpDamage > 0.0 && profileService.hasPersistedProfile(targetId)) {
            profileService.applyDirectHpDamage(targetId, hpDamage);
            lethal = profileService.getHp(targetId) <= 0.0;
        } else if (hpDamage > 0.0 && nonPlayerHpHandler != null) {
            double[] res = nonPlayerHpHandler.applyHpDamage(targetId, hpDamage);
            if (res != null && res.length >= 3) {
                authoritativeNpcHpPost = res[1];
                lethal = res[2] > 0.5;
            }
        }

        double effectiveKb = (Double.isFinite(knockbackMag) && knockbackMag > 0.0) ? knockbackMag : 0.0;
        syncPaperEntity(attackerId, targetId, hpDamage, authoritativeNpcHpPost, effectiveKb, knockbackDir);

        return new DirectHitOutcome(defRes, scaledDamage, hpDamage, lethal, effectiveKb);
    }

    public void syncPaperEntityState(
            UUID attackerId,
            UUID targetId,
            double hpDamageApplied,
            double knockbackMag,
            Vec3f knockbackDir
    ) {
        syncPaperEntity(attackerId, targetId, hpDamageApplied, -1.0, knockbackMag, knockbackDir);
    }

    private void syncPaperEntity(
            UUID attackerId,
            UUID targetId,
            double hpDamageApplied,
            double authoritativeNpcHpPost,
            double knockbackMag,
            Vec3f knockbackDir
    ) {
        Plugin active = this.plugin;
        if (Bukkit.getServer() == null || active == null || !active.isEnabled()) {
            return;
        }
        Entity targetEntity = Bukkit.getEntity(targetId);
        if (!(targetEntity instanceof LivingEntity victim) || victim.isDead()) {
            return;
        }
        Player attackerPlayer = attackerId != null ? Bukkit.getPlayer(attackerId) : null;

        if (victim instanceof Player victimPlayer) {
            PlayerRpgProfile profile = profileService.createOrLoad(targetId);
            AttributeInstance maxHpAttr = victimPlayer.getAttribute(Attribute.MAX_HEALTH);
            if (maxHpAttr != null && Math.abs(maxHpAttr.getBaseValue() - profile.humanMaxHp()) > 1e-4) {
                maxHpAttr.setBaseValue(profile.humanMaxHp());
            }
            double nextHp = Math.max(0.0, Math.min(profile.humanMaxHp(), profile.getCurrentHp()));
            if (nextHp <= 0.0 && attackerPlayer != null) {
                victimPlayer.setKiller(attackerPlayer);
            }
            if (Math.abs(victimPlayer.getHealth() - nextHp) > 1e-4) {
                victimPlayer.setHealth(nextHp);
            }
        } else if (hpDamageApplied > 0.0) {
            double nextHp = (authoritativeNpcHpPost >= 0.0)
                    ? Math.max(0.0, authoritativeNpcHpPost)
                    : Math.max(0.0, victim.getHealth() - hpDamageApplied);
            AttributeInstance maxHpAttr = victim.getAttribute(Attribute.MAX_HEALTH);
            if (maxHpAttr != null) {
                nextHp = Math.min(maxHpAttr.getValue(), nextHp);
            }
            if (nextHp <= 0.0 && attackerPlayer != null) {
                victim.setKiller(attackerPlayer);
            } else if (attackerPlayer != null) {
                victim.setKiller(attackerPlayer);
            }
            victim.setHealth(nextHp);
        }

        if (knockbackMag > 0.0 && !victim.isDead()) {
            double kbResist = 0.0;
            AttributeInstance resistAttr = victim.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
            if (resistAttr != null && Double.isFinite(resistAttr.getValue())) {
                kbResist = Math.max(0.0, Math.min(1.0, resistAttr.getValue()));
            }
            double scale = 1.0 - kbResist;
            if (scale > 1e-4 && knockbackDir != null) {
                double dx = knockbackDir.x();
                double dz = knockbackDir.z();
                double len = Math.hypot(dx, dz);
                if (len > 1e-6) {
                    double nx = dx / len;
                    double nz = dz / len;
                    double horiz = Math.min(1.5, knockbackMag * 0.12) * scale;
                    double vert = Math.min(0.45, 0.14 + knockbackMag * 0.03) * scale;
                    Vector current = victim.getVelocity();
                    victim.setVelocity(new Vector(
                            current.getX() * 0.4 + nx * horiz,
                            Math.max(current.getY(), vert),
                            current.getZ() * 0.4 + nz * horiz
                    ));
                }
            }
        }
    }
}
