package com.isekai.rpg;

import com.isekai.rpg.defense.ArmorGrade;
import com.isekai.rpg.defense.ArmorGradeResolver;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;

import static com.isekai.rpg.TestAssertions.*;

public final class ArmorGradeResolverTest {

    private ArmorGradeResolverTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "ArmorGradeResolver.fullVanillaSets", ArmorGradeResolverTest::testFullVanillaSets);
        register(list, "ArmorGradeResolver.partialArmorRules", ArmorGradeResolverTest::testPartialArmorRules);
        register(list, "ArmorGradeResolver.pdcOverrideAndBonusMultiplier", ArmorGradeResolverTest::testPdcOverrideAndBonus);
        return list;
    }

    private static void testFullVanillaSets() {
        assertEquals(ArmorGrade.NONE_SHIRT, ArmorGradeResolver.resolveFromWeightedScores(0, 0, 0, 0, null), "Unarmored -> NONE_SHIRT");
        assertEquals(ArmorGrade.LIGHT, ArmorGradeResolver.resolveFromWeightedScores(1, 1, 1, 1, null), "Leather -> LIGHT");
        assertEquals(ArmorGrade.MEDIUM, ArmorGradeResolver.resolveFromWeightedScores(2, 2, 2, 2, null), "Chainmail -> MEDIUM");
        assertEquals(ArmorGrade.HEAVY, ArmorGradeResolver.resolveFromWeightedScores(3, 3, 3, 3, null), "Iron/Diamond/Netherite -> HEAVY");

        assertEquals(1, ArmorGradeResolver.vanillaMaterialScore(Material.LEATHER_CHESTPLATE), "Leather chest score=1");
        assertEquals(1, ArmorGradeResolver.vanillaMaterialScore(Material.GOLDEN_HELMET), "Golden helmet score=1");
        assertEquals(1, ArmorGradeResolver.vanillaMaterialScore(Material.GOLDEN_CHESTPLATE), "Golden chest score=1");
        assertEquals(1, ArmorGradeResolver.vanillaMaterialScore(Material.TURTLE_HELMET), "Turtle helmet score=1");
        assertEquals(2, ArmorGradeResolver.vanillaMaterialScore(Material.CHAINMAIL_LEGGINGS), "Chainmail score=2");
        assertEquals(3, ArmorGradeResolver.vanillaMaterialScore(Material.IRON_CHESTPLATE), "Iron score=3");
        assertEquals(3, ArmorGradeResolver.vanillaMaterialScore(Material.DIAMOND_BOOTS), "Diamond score=3");
        assertEquals(3, ArmorGradeResolver.vanillaMaterialScore(Material.NETHERITE_HELMET), "Netherite score=3");
    }

    private static void testPartialArmorRules() {
        // Iron chestplate alone: 3 * 0.40 = 1.20 -> rounded 1 -> LIGHT
        assertEquals(ArmorGrade.LIGHT, ArmorGradeResolver.resolveFromWeightedScores(0, 3, 0, 0, null),
                "Iron chestplate alone -> LIGHT");
        // Leather chestplate alone: 1 * 0.40 = 0.40 -> rounded 0 -> NONE_SHIRT
        assertEquals(ArmorGrade.NONE_SHIRT, ArmorGradeResolver.resolveFromWeightedScores(0, 1, 0, 0, null),
                "Leather chestplate alone -> NONE_SHIRT");
        // Iron chest + iron legs: 3 * (0.40 + 0.30) = 2.10 -> rounded 2 -> MEDIUM
        assertEquals(ArmorGrade.MEDIUM, ArmorGradeResolver.resolveFromWeightedScores(0, 3, 3, 0, null),
                "Iron chest+legs -> MEDIUM");
    }

    private static void testPdcOverrideAndBonus() {
        // PDC override forces MEDIUM even when scores are 0
        assertEquals(ArmorGrade.MEDIUM, ArmorGradeResolver.resolveFromWeightedScores(0, 0, 0, 0, ArmorGrade.MEDIUM),
                "PDC armor_grade override takes priority");

        // bonusMultiplier = 1.0 + craftedBonusRate + smithFlatBonus / A_armor
        // For HEAVY (2.40), craftedBonus=0.08, smithBonus=0.10 -> 1.0 + 0.08 + 0.10/2.40
        double expected = 1.0 + 0.08 + (0.10 / 2.40);
        double actual = ArmorGradeResolver.computeBonusMultiplier(ArmorGrade.HEAVY, 0.08, 0.10);
        assertEquals(expected, actual, 1e-12, "Master smith + crafting mastery bonusMultiplier");
    }
}
