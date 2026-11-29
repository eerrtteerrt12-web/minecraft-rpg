package com.isekai.rpg.defense;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.Locale;

/**
 * Resolves ArmorGrade and crafting/smith bonus multipliers from equipped armor slots
 * and PersistentDataContainer metadata (isekai:armor_grade, isekai:armor_bonus, isekai:smith_bonus).
 */
public final class ArmorGradeResolver {

    public static final NamespacedKey KEY_ARMOR_GRADE = new NamespacedKey("isekai", "armor_grade");
    public static final NamespacedKey KEY_ARMOR_BONUS = new NamespacedKey("isekai", "armor_bonus");
    public static final NamespacedKey KEY_SMITH_BONUS = new NamespacedKey("isekai", "smith_bonus");

    private static final double WEIGHT_CHEST = 0.40;
    private static final double WEIGHT_LEGS = 0.30;
    private static final double WEIGHT_HELMET = 0.15;
    private static final double WEIGHT_BOOTS = 0.15;

    private ArmorGradeResolver() {
    }

    public static ArmorGrade resolveFromWeightedScores(
            int helmetScore,
            int chestScore,
            int legsScore,
            int bootsScore,
            ArmorGrade pdcOverride
    ) {
        if (pdcOverride != null) {
            return pdcOverride;
        }
        double weighted = helmetScore * WEIGHT_HELMET
                + chestScore * WEIGHT_CHEST
                + legsScore * WEIGHT_LEGS
                + bootsScore * WEIGHT_BOOTS;
        int rounded = (int) Math.round(weighted);
        return ArmorGrade.fromScore(rounded);
    }

    private static boolean isAirMaterial(Material material) {
        if (material == null) {
            return true;
        }
        String name = material.name();
        return "AIR".equals(name) || "CAVE_AIR".equals(name) || "VOID_AIR".equals(name);
    }

    public static int vanillaMaterialScore(Material material) {
        if (isAirMaterial(material)) {
            return 0;
        }
        String name = material.name();
        if (name.startsWith("LEATHER_") || name.startsWith("GOLDEN_") || "TURTLE_HELMET".equals(name)) {
            return 1;
        }
        if (name.startsWith("CHAINMAIL_")) {
            return 2;
        }
        if (name.startsWith("IRON_") || name.startsWith("DIAMOND_") || name.startsWith("NETHERITE_")) {
            return 3;
        }
        return 0;
    }

    public static ArmorGrade resolvePlayerArmor(Player player) {
        if (player == null) {
            return ArmorGrade.NONE_SHIRT;
        }
        PlayerInventory inv = player.getInventory();
        ArmorGrade chestOverride = readArmorGradePdc(inv.getChestplate());
        int helmet = scoreForItem(inv.getHelmet());
        int chest = scoreForItem(inv.getChestplate());
        int legs = scoreForItem(inv.getLeggings());
        int boots = scoreForItem(inv.getBoots());
        return resolveFromWeightedScores(helmet, chest, legs, boots, chestOverride);
    }

    public static double resolvePlayerBonusMultiplier(Player player, ArmorGrade grade) {
        if (player == null || grade == null || grade.amplification() <= 0.0) {
            return 1.0;
        }
        PlayerInventory inv = player.getInventory();
        ItemStack[] armor = {inv.getHelmet(), inv.getChestplate(), inv.getLeggings(), inv.getBoots()};
        double[] weights = {WEIGHT_HELMET, WEIGHT_CHEST, WEIGHT_LEGS, WEIGHT_BOOTS};

        double weightedCraftBonus = 0.0;
        double weightedSmithBonus = 0.0;
        for (int i = 0; i < armor.length; i++) {
            ItemStack item = armor[i];
            if (item == null || isAirMaterial(item.getType()) || !item.hasItemMeta()) {
                continue;
            }
            ItemMeta meta = item.getItemMeta();
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            Double cBonus = pdc.get(KEY_ARMOR_BONUS, PersistentDataType.DOUBLE);
            Double sBonus = pdc.get(KEY_SMITH_BONUS, PersistentDataType.DOUBLE);
            if (cBonus != null && Double.isFinite(cBonus) && cBonus > 0.0) {
                weightedCraftBonus += cBonus * weights[i];
            }
            if (sBonus != null && Double.isFinite(sBonus) && sBonus > 0.0) {
                weightedSmithBonus += sBonus * weights[i];
            }
        }
        return computeBonusMultiplier(grade, weightedCraftBonus, weightedSmithBonus);
    }

    public static double computeBonusMultiplier(ArmorGrade grade, double craftedBonusRate, double smithFlatBonus) {
        double aArmor = grade != null ? grade.amplification() : ArmorGrade.NONE_SHIRT.amplification();
        double craft = Double.isFinite(craftedBonusRate) ? Math.max(0.0, craftedBonusRate) : 0.0;
        double smith = Double.isFinite(smithFlatBonus) ? Math.max(0.0, smithFlatBonus) : 0.0;
        return 1.0 + craft + (smith / aArmor);
    }

    private static int scoreForItem(ItemStack item) {
        if (item == null || isAirMaterial(item.getType())) {
            return 0;
        }
        ArmorGrade pdcGrade = readArmorGradePdc(item);
        if (pdcGrade != null) {
            return switch (pdcGrade) {
                case NONE_SHIRT -> 0;
                case LIGHT -> 1;
                case MEDIUM -> 2;
                case HEAVY -> 3;
            };
        }
        return vanillaMaterialScore(item.getType());
    }

    private static ArmorGrade readArmorGradePdc(ItemStack item) {
        if (item == null || isAirMaterial(item.getType()) || !item.hasItemMeta()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        String raw = pdc.get(KEY_ARMOR_GRADE, PersistentDataType.STRING);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return ArmorGrade.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
