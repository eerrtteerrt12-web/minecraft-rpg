package com.isekai.rpg.defense;

import com.destroystokyo.paper.event.player.PlayerArmorChangeEvent;
import com.isekai.rpg.core.CombatIntegrationHook;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.PlayerRpgProfile;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.Objects;

/**
 * Paper 1.21.8 listener that locks vanilla Attribute.ARMOR and Attribute.ARMOR_TOUGHNESS
 * to 0.0 (preventing double-armor mitigation) and routes EntityDamageEvent through
 * UnifiedDefenseService (delegating hit-location/knockback to M3's CombatIntegrationHook if present).
 */
public final class ArmorAttributeListener implements Listener {

    private static final NamespacedKey KEY_NEUTRALIZE_ARMOR =
            new NamespacedKey("isekai_rpg", "neutralize_vanilla_armor");
    private static final NamespacedKey KEY_NEUTRALIZE_TOUGHNESS =
            new NamespacedKey("isekai_rpg", "neutralize_vanilla_toughness");

    private final IsekaiRpgRuntime runtime;

    public ArmorAttributeListener(IsekaiRpgRuntime runtime) {
        this.runtime = Objects.requireNonNull(runtime, "runtime must not be null");
    }

    private static void neutralizeAttribute(AttributeInstance attr, NamespacedKey key) {
        if (attr == null) {
            return;
        }
        attr.setBaseValue(0.0);
        AttributeModifier existing = attr.getModifier(key);
        if (existing != null) {
            attr.removeModifier(existing);
        }
        attr.addTransientModifier(new AttributeModifier(
                key, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    public void syncPlayerAttributes(Player player) {
        if (player == null) {
            return;
        }
        neutralizeAttribute(player.getAttribute(Attribute.ARMOR), KEY_NEUTRALIZE_ARMOR);
        neutralizeAttribute(player.getAttribute(Attribute.ARMOR_TOUGHNESS), KEY_NEUTRALIZE_TOUGHNESS);
        PlayerRpgProfile profile = runtime.profileService().createOrLoad(player.getUniqueId());
        AttributeInstance maxHpAttr = player.getAttribute(Attribute.MAX_HEALTH);
        if (maxHpAttr != null) {
            maxHpAttr.setBaseValue(profile.humanMaxHp());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        syncPlayerAttributes(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        syncPlayerAttributes(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onArmorChange(PlayerArmorChangeEvent event) {
        syncPlayerAttributes(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (event.getWhoClicked() instanceof Player player) {
            syncPlayerAttributes(player);
        }
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player victim)) {
            return;
        }
        syncPlayerAttributes(victim);

        if (event.isApplicable(EntityDamageEvent.DamageModifier.ARMOR)) {
            event.setDamage(EntityDamageEvent.DamageModifier.ARMOR, 0.0);
        }

        double rawDamage = event.getDamage();
        if (rawDamage <= 0.0 || !Double.isFinite(rawDamage)) {
            return;
        }

        CombatIntegrationHook hook = runtime.combatHook();
        HitLocation location;
        if (hook != null) {
            location = hook.resolveHitLocation(event, victim);
            hook.applyCombatWeightAndKnockback(event, victim, location);
        } else {
            location = fallbackHitLocation(event.getCause());
        }

        ArmorGrade grade = ArmorGradeResolver.resolvePlayerArmor(victim);
        double bonusMultiplier = ArmorGradeResolver.resolvePlayerBonusMultiplier(victim, grade);
        DefenseHitRequest request = new DefenseHitRequest(
                victim.getUniqueId(),
                rawDamage,
                location,
                event.getCause().name()
        );
        DefenseHitResult result = runtime.defenseService().applyHit(request, grade, bonusMultiplier);
        event.setDamage(result.overflowHpDamage());

        if (result.overflowHpDamage() > 0.0) {
            runtime.profileService().applyDirectHpDamage(victim.getUniqueId(), result.overflowHpDamage());
        }
    }

    private static HitLocation fallbackHitLocation(EntityDamageEvent.DamageCause cause) {
        return switch (cause) {
            case FALL -> HitLocation.LIMBS;
            case FALLING_BLOCK -> HitLocation.HEAD;
            default -> HitLocation.TORSO;
        };
    }
}
