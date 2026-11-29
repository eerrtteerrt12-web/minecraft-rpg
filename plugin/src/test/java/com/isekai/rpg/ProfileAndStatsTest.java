package com.isekai.rpg;

import com.isekai.rpg.core.HumanCondition;
import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;
import com.isekai.rpg.core.StatType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class ProfileAndStatsTest {

    private ProfileAndStatsTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "ProfileAndStats.initialStatsAndXpFormulaExactInteger", ProfileAndStatsTest::testInitialStatsAndXpFormula);
        register(list, "ProfileAndStats.multiLevelUpAndCapAt50", ProfileAndStatsTest::testMultiLevelUpAndCap);
        register(list, "ProfileAndStats.humanMaxHpAndMaxDefenseFormulas", ProfileAndStatsTest::testHpAndDefenseFormulas);
        register(list, "ProfileAndStats.allocateStatValidation", ProfileAndStatsTest::testAllocateStatValidation);
        register(list, "ProfileAndStats.humanConditionBoundsAndPenaltyFlags", ProfileAndStatsTest::testHumanConditionBounds);
        register(list, "ProfileAndStats.renderStatusTextNullAndValidPlayer", ProfileAndStatsTest::testRenderStatusText);
        register(list, "ProfileAndStats.yamlRoundTripPersistence", ProfileAndStatsTest::testYamlRoundTripPersistence);
        return list;
    }

    private static void testInitialStatsAndXpFormula() throws Exception {
        Path dir = createTempDir("isekai_prof_1_");
        ProfileService service = new ProfileService(dir);
        UUID id = UUID.randomUUID();
        PlayerRpgProfile p = service.createOrLoad(id);

        for (StatType st : StatType.values()) {
            assertEquals(10.0, service.getStat(id, st.name()), 1e-9, "Initial stat " + st);
        }
        assertEquals(1, p.getLevel(), "Initial level");
        assertEquals(115L, PlayerRpgProfile.xpForNext(1), "Lv.1->2 XP exact");
        assertEquals(2500L, PlayerRpgProfile.xpForNext(10), "Lv.10->11 XP exact");
        for (int l = 1; l <= 49; l++) {
            long expected = (long) l * (100L + 15L * l);
            assertEquals(expected, PlayerRpgProfile.xpForNext(l), "xpForNext exact integer at L=" + l);
        }
    }

    private static void testMultiLevelUpAndCap() throws Exception {
        Path dir = createTempDir("isekai_prof_2_");
        ProfileService service = new ProfileService(dir);
        UUID id = UUID.randomUUID();
        service.createOrLoad(id);

        // Lv1->2 needs 115, Lv2->3 needs 260 -> total 375
        int gained = service.grantXp(id, 400L);
        PlayerRpgProfile p = service.createOrLoad(id);
        assertEquals(2, gained, "Should gain 2 levels from 400 XP");
        assertEquals(3, p.getLevel(), "Level should be 3");
        assertEquals(25L, p.getXp(), "Remaining XP should be 25");
        assertEquals(10, p.getAvailableStatPoints(), "Should gain 5 stat points per level");

        // Grant huge XP to verify cap at Lv.50
        service.grantXp(id, 10_000_000L);
        assertEquals(50, p.getLevel(), "Level capped at 50");
        assertEquals(0L, p.getXp(), "XP at max level is 0");
    }

    private static void testHpAndDefenseFormulas() {
        PlayerRpgProfile p = new PlayerRpgProfile(UUID.randomUUID());
        assertEquals(20.0, p.humanMaxHp(), 1e-9, "Base humanMaxHp at VIT=10");
        assertEquals(50.0, p.maxDefense(), 1e-9, "Base maxDefense at DEF=10");

        p.setBaseStat(StatType.VIT, 60.0);
        assertEquals(40.0, p.humanMaxHp(), 1e-9, "VIT=60 reaches cap 40.0");
        p.setBaseStat(StatType.VIT, 10000.0);
        assertEquals(40.0, p.humanMaxHp(), 1e-9, "VIT=10000 capped strictly at 40.0");

        // Vanguard Lv.1: DEF +4 => 14, classDefenseBonus = 25 => 50 + 40 + 25 = 115.0
        p.setJobClass(JobClass.VANGUARD);
        p.setBaseStat(StatType.DEF, 10.0);
        assertEquals(115.0, p.maxDefense(), 1e-9, "Vanguard Lv.1 maxDefense");

        // Minimum floor maxDefense = 20.0
        p.setJobClass(null);
        p.setBaseStat(StatType.DEF, 1.0);
        assertEquals(20.0, p.maxDefense(), 1e-9, "maxDefense floor at 20.0");
    }

    private static void testAllocateStatValidation() throws Exception {
        Path dir = createTempDir("isekai_prof_3_");
        ProfileService service = new ProfileService(dir);
        UUID id = UUID.randomUUID();
        service.createOrLoad(id);

        assertFalse(service.allocateStat(id, "STR", 1), "Cannot allocate with 0 free points");
        service.grantStatPoints(id, 5);
        assertFalse(service.allocateStat(id, "STR", 0), "Cannot allocate 0 points");
        assertFalse(service.allocateStat(id, "STR", -2), "Cannot allocate negative points");
        assertFalse(service.allocateStat(id, "STR", 6), "Cannot allocate more than available points");
        assertTrue(service.allocateStat(id, "STR", 3), "Valid allocation succeeds");
        assertEquals(13.0, service.getStat(id, "STR"), 1e-9, "STR increased by 3");
        assertEquals(2, service.createOrLoad(id).getAvailableStatPoints(), "2 points left");
    }

    private static void testHumanConditionBounds() {
        HumanCondition c = new HumanCondition();
        assertTrue(c.canNaturallyRecoverDefense(), "Initial condition allows recovery");
        c.applyExertion(50.0);
        assertEquals(0.0, c.getHunger(), 1e-9, "Hunger clamped to 0");
        assertEquals(0.0, c.getHydration(), 1e-9, "Hydration clamped to 0");
        assertEquals(100.0, c.getFatigue(), 1e-9, "Fatigue clamped to 100");
        assertTrue(c.isStatPenalizedHunger(), "Hunger penalty active");
        assertTrue(c.isStatPenalizedHydration(), "Hydration penalty active");
        assertTrue(c.isStatPenalizedFatigue(), "Fatigue penalty active");
        assertFalse(c.canNaturallyRecoverDefense(), "Recovery blocked when hungry/dehydrated");

        c.eatCookedFood(100.0, 999);
        c.drinkWater(500.0);
        c.rest(500.0);
        assertEquals(20.0, c.getHunger(), 1e-9, "Hunger capped at 20");
        assertEquals(100.0, c.getHydration(), 1e-9, "Hydration capped at 100");
        assertEquals(0.0, c.getFatigue(), 1e-9, "Fatigue floored at 0");
        assertEquals(600, c.getWellFedSeconds(), "wellFedSeconds capped at 600");
        assertEquals(1.5, c.foodRecoveryMultiplier(), 1e-9, "Well-fed recovery multiplier");
        assertEquals(2.0, c.fatigueRecoveryMultiplier(true), 1e-9, "Resting recovery multiplier");
    }

    private static void testRenderStatusText() throws Exception {
        Path dir = createTempDir("isekai_prof_4_");
        ProfileService service = new ProfileService(dir);
        String nullMsg = service.renderStatusText(null);
        assertTrue(nullMsg != null && !nullMsg.isBlank(), "renderStatusText(null) must be graceful");

        UUID id = UUID.randomUUID();
        String ui = service.renderStatusText(id);
        for (String label : new String[]{"힘", "민첩", "마나", "체력", "손재주", "방어도"}) {
            assertTrue(ui.contains(label), "Status text missing Korean label: " + label);
        }
    }

    private static void testYamlRoundTripPersistence() throws Exception {
        Path dir = createTempDir("isekai_prof_5_");
        UUID id = UUID.randomUUID();
        ProfileService first = new ProfileService(dir);
        first.grantStatPoints(id, 7);
        first.allocateStat(id, "DEF", 4);
        first.setLevel(id, 18);
        first.applyExertion(id, 4.0);
        first.applyDirectHpDamage(id, 3.5);

        assertTrue(Files.isRegularFile(dir.resolve("players").resolve(id + ".yml")), "YAML file persisted");

        ProfileService reloaded = new ProfileService(dir);
        PlayerRpgProfile loaded = reloaded.createOrLoad(id);
        assertEquals(18, loaded.getLevel(), "Persisted level");
        assertEquals(3, loaded.getAvailableStatPoints(), "Persisted free points");
        assertEquals(14.0, reloaded.getStat(id, "DEF"), 1e-9, "Persisted DEF");
        assertEquals(16.0, reloaded.getHunger(id), 1e-9, "Persisted hunger");
        assertEquals(16.5, reloaded.getHp(id), 1e-9, "Persisted HP");
    }
}
