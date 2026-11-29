package com.isekai.rpg.magic;

import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.TestAssertions.TestCase;
import com.isekai.rpg.core.ClassTraitRules;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

public final class V2MagicTrialTest {
    private V2MagicTrialTest() {}

    public static List<TestCase> tests() {
        return List.of(
                new TestCase("M6.Magic.absoluteOutputAndActualInjection", V2MagicTrialTest::output),
                new TestCase("M6.Magic.referenceCatalogAndHeldVariants", V2MagicTrialTest::catalog),
                new TestCase("M6.Magic.runeSingleManaAndConductivityCard", V2MagicTrialTest::rune),
                new TestCase("M6.Trait.epicSlotCapAndInfiniteManaAreSeparate", V2MagicTrialTest::epicTraits));
    }

    private static void output() {
        var shortCast = TrialSpellRules.evaluate(18 + 17 * 0.76, 14, 8);
        TestAssertions.assertTrue(!shortCast.allowed() && shortCast.requested() == 35.0, "8 ticks exceed the limit");
        TestAssertions.assertTrue(shortCast.minimumTicks() == 25, "at least 25 ticks for absolute fire limit");
        TestAssertions.assertTrue(Math.abs(shortCast.absolute() - 11.57888) < 0.0001, "Lv.18 fire absolute limit");
        TestAssertions.assertTrue(!TrialSpellRules.evaluate(30.92, 14, 24).allowed(), "24 ticks below minimum");
        TestAssertions.assertTrue(TrialSpellRules.evaluate(30.92, 14, 25).allowed(), "25 ticks reach absolute limit");
        for (double intelligence : new double[]{30.92, 28.92}) {
            var cast = TrialSpellRules.evaluate(intelligence, 14, 40);
            TestAssertions.assertTrue(cast.allowed() && cast.overload() == 0, "40 ticks are stable");
        }
        TestAssertions.assertTrue(TrialSpellRules.infusedMana(14, 10, 40) == 3.5,
                "interruption at 10 ticks consumes only infused mana");
    }

    private static void catalog() throws Exception {
        var stream = V2MagicTrialTest.class.getResourceAsStream("/magic/v2_1-reference.tsv");
        TestAssertions.assertTrue(stream != null, "catalog packaged");
        Map<String, Integer> counts = new HashMap<>();
        var ids = new HashSet<String>();
        int heldNames = 0;
        int activeTrials = 0;
        try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String row;
            while ((row = reader.readLine()) != null) {
                if (row.startsWith("#")) {
                    continue;
                }
                String[] fields = row.split("\\t", -1);
                TestAssertions.assertTrue(ids.add(fields[1]), "reference ID unique: " + fields[1]);
                counts.merge(fields[0], 1, Integer::sum);
                if (fields[2].equals("hold-name")) {
                    heldNames++;
                    TestAssertions.assertTrue(fields[5].isBlank(), "user naming remains withheld");
                }
                if (fields[2].equals("v1-trial")) {
                    activeTrials++;
                }
            }
        }
        TestAssertions.assertTrue(counts.equals(Map.of("class", 344, "skill", 1227, "variant", 4,
                "item", 193, "trait", 458)), "reference counts");
        TestAssertions.assertTrue(activeTrials == 3 && heldNames == 2, "live slice and withheld names");
    }

    private static void rune() throws Exception {
        try (var reader = new InputStreamReader(V2MagicTrialTest.class.getResourceAsStream(
                "/magic/v2_1-trial-spells.yml"), StandardCharsets.UTF_8)) {
            var row = YamlConfiguration.loadConfiguration(reader).getConfigurationSection("casting.rune");
            double mana = row.getDouble("mana");
            int ticks = row.getInt("injection-ticks");
            TestAssertions.assertTrue(mana == 14 && row.getDouble("included-reserve") == 7, "only 14 mana");
            TestAssertions.assertTrue(Math.abs(row.getDouble("base-conductivity")
                    + row.getDouble("conductivity-delta") - 0.43) < 1.0e-9, "0.25 to 0.43");
            TestAssertions.assertTrue(TrialSpellRules.evaluate(12 + 17 * 0.42, mana, ticks).overload() == 0,
                    "stable at unlock level");
        }
    }

    private static void epicTraits() {
        for (String id : List.of("EPICK_DIVINE_DARK_SWORDSMAN", "EPICK_SPACE_BINDING_CHAIN",
                "EPICK_CHANGE_INFINITY_MAGE")) {
            TestAssertions.assertEquals(10, ClassTraitRules.traitSlotCapacity(id, 6), "Epic grants ten total");
            TestAssertions.assertEquals(10, ClassTraitRules.traitSlotCapacity(id, 9), "Epic does not stack");
        }
        TestAssertions.assertEquals(6, ClassTraitRules.traitSlotCapacity("SWORDSMAN", 5), "six base slots");
        TestAssertions.assertEquals(9, ClassTraitRules.traitSlotCapacity("SWORDSMAN", 9), "existing expansion");
        TestAssertions.assertFalse(ClassTraitRules.hasInfiniteMana("EPICK_SPACE_BINDING_CHAIN"), "other Epic is finite");
        double finite = 30;
        double infinite = 30;
        for (int i = 0; i < 3; i++) {
            finite = ClassTraitRules.afterManaDebit(finite, 14, ClassTraitRules.hasInfiniteMana("MAG_PYROMANCER"));
            infinite = ClassTraitRules.afterManaDebit(infinite, 14,
                    ClassTraitRules.hasInfiniteMana("EPICK_CHANGE_INFINITY_MAGE"));
        }
        TestAssertions.assertEquals(0, finite, 1.0e-9, "normal mana is consumed");
        TestAssertions.assertEquals(30, infinite, 1.0e-9, "infinite mana incurs no debit");
    }
}
