package com.isekai.rpg;

import com.isekai.rpg.core.ClassService;
import com.isekai.rpg.core.InnerContentService;
import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.PlayerRpgProfile;
import com.isekai.rpg.core.ProfileService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class ClassAndInnerContentTest {

    private ClassAndInnerContentTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "ClassAndInner.all28ClassesAndAliases", ClassAndInnerContentTest::testAll28ClassesAndAliases);
        register(list, "ClassAndInner.tierAdvancementLevelGates", ClassAndInnerContentTest::testTierAdvancementGates);
        register(list, "ClassAndInner.hiddenClassesAndExtraStats", ClassAndInnerContentTest::testHiddenClasses);
        register(list, "ClassAndInner.sssQualificationAndLegacyProfile", ClassAndInnerContentTest::testSssQualification);
        register(list, "ClassAndInner.codexIdempotencyMilestonesAndPersistence", ClassAndInnerContentTest::testCodexAndMilestones);
        register(list, "ClassAndInner.collectionMasteryTiersAndAchievements", ClassAndInnerContentTest::testMasteryCollectionAchievements);
        return list;
    }

    private static void testAll28ClassesAndAliases() throws Exception {
        assertEquals(28, JobClass.values().length, "JobClass catalog has exactly 28 entries");
        assertEquals(null, JobClass.fromAlias("SQUIRE"), "Legacy SQUIRE rejected per E2E T2-F7-03");
        assertEquals(JobClass.APPRENTICE_MAGE, JobClass.fromAlias("APPRENTICE"), "APPRENTICE alias");
        assertEquals(JobClass.SPIRIT_BOUND, JobClass.fromAlias("SOUL_WEAVER"), "SOUL_WEAVER alias");

        Path dir = createTempDir("isekai_cls_1_");
        ProfileService profiles = new ProfileService(dir);
        InnerContentService inner = new InnerContentService(profiles);
        ClassService classes = new ClassService(profiles, inner);
        UUID id = UUID.randomUUID();

        assertTrue(classes.selectStarterClass(id, "SWORDSMAN"), "Select SWORDSMAN");
        assertEquals("SWORDSMAN", classes.getCurrentClass(id), "Preserve selected class");
        assertFalse(classes.selectStarterClass(id, "GOD_MODE"), "Reject unknown class");
        assertFalse(classes.selectStarterClass(id, "SQUIRE"), "Reject legacy SQUIRE class");
        assertEquals("SWORDSMAN", classes.getCurrentClass(id), "Unknown/legacy class does not overwrite current");
    }

    private static void testTierAdvancementGates() throws Exception {
        Path dir = createTempDir("isekai_cls_2_");
        ProfileService profiles = new ProfileService(dir);
        InnerContentService inner = new InnerContentService(profiles);
        ClassService classes = new ClassService(profiles, inner);
        UUID id = UUID.randomUUID();

        classes.selectStarterClass(id, "SWORDSMAN");
        assertFalse(classes.advanceClass(id, "KNIGHT"), "Lv.1 cannot advance to Tier-2 KNIGHT");

        profiles.setLevel(id, 15);
        assertFalse(classes.advanceClass(id, "ARCHMAGE"), "SWORDSMAN cannot advance to mage branch");
        assertTrue(classes.advanceClass(id, "KNIGHT"), "Lv.15 SWORDSMAN advances to KNIGHT");
        assertEquals("KNIGHT", classes.getCurrentClass(id), "Current class KNIGHT");

        assertFalse(classes.advanceClass(id, "BASTION_KNIGHT"), "Lv.15 cannot advance to Tier-3");
        profiles.setLevel(id, 30);
        assertTrue(classes.advanceClass(id, "BASTION_KNIGHT"), "Lv.30 KNIGHT advances to BASTION_KNIGHT");
    }

    private static void testHiddenClasses() throws Exception {
        Path dir = createTempDir("isekai_cls_3_");
        ProfileService profiles = new ProfileService(dir);
        InnerContentService inner = new InnerContentService(profiles);
        ClassService classes = new ClassService(profiles, inner);

        UUID u1 = UUID.randomUUID();
        assertTrue(classes.getExtraStats(u1).isEmpty(), "Regular player has no extra stats");
        assertTrue(classes.unlockHiddenClass(u1, "SOUL_WEAVER"), "Unlock SOUL_WEAVER");
        Map<String, Double> extra1 = classes.getExtraStats(u1);
        assertTrue(extra1.containsKey("RESONANCE"), "SOUL_WEAVER unlocks RESONANCE");

        UUID u2 = UUID.randomUUID();
        assertTrue(classes.unlockHiddenClass(u2, "RELIC_SCHOLAR"), "Unlock RELIC_SCHOLAR");
        assertTrue(classes.getExtraStats(u2).containsKey("INSIGHT"), "RELIC_SCHOLAR unlocks INSIGHT");

        UUID u3 = UUID.randomUUID();
        assertFalse(classes.unlockHiddenClass(u3, "SSS_ARCHMAGE"), "unknown player cannot unlock SSS");
        assertFalse(profiles.hasPersistedProfile(u3), "SSS denial does not create an unknown profile");
    }

    private static void testSssQualification() throws Exception {
        Path dir = createTempDir("isekai_sss_");
        ProfileService profiles = new ProfileService(dir);
        ClassService classes = new ClassService(profiles, new InnerContentService(profiles));
        UUID mage = UUID.randomUUID();
        assertTrue(classes.selectStarterClass(mage, "APPRENTICE_MAGE"), "new mage enters the existing progression");
        profiles.setLevel(mage, 44);
        assertTrue(classes.advanceClass(mage, "ARCHMAGE"), "existing upper advancement");
        assertTrue(classes.recordCassianTrialRecognition(mage), "tower recognition recorded before ending");
        assertFalse(classes.qualifySssArchmage(mage), "recognition alone cannot bypass Lv.45");
        profiles.setLevel(mage, 45);
        profiles.grantXp(mage, 12);

        UUID sage = UUID.randomUUID();
        classes.selectStarterClass(sage, "APPRENTICE_MAGE");
        profiles.setLevel(sage, 45);
        assertTrue(classes.advanceClass(sage, "ARCHMAGE"), "grand sage advances from apprentice");
        assertTrue(classes.advanceClass(sage, "GRAND_SAGE"), "grand sage advances from archmage");
        assertFalse(classes.unlockHiddenClass(sage, "SSS_ARCHMAGE"), "legacy unlock call cannot bypass recognition");
        assertTrue(classes.recordCassianTrialRecognition(sage), "recognition also applies to GRAND_SAGE");

        UUID swordsman = UUID.randomUUID();
        classes.selectStarterClass(swordsman, "SWORDSMAN");
        profiles.setLevel(swordsman, 45);
        assertTrue(classes.recordCassianTrialRecognition(swordsman), "story recognition can be recorded independently");
        assertFalse(classes.qualifySssArchmage(swordsman), "other classes are rejected");
        assertEquals(JobClass.SWORDSMAN, classes.getCurrentJobClass(swordsman), "denial does not change class");

        UUID legacy = UUID.randomUUID();
        Files.writeString(dir.resolve("players").resolve(legacy + ".yml"),
                "playerId: " + legacy + "\nlevel: 44\nactiveClassId: SSS_ARCHMAGE\n");
        ProfileService reloadedProfiles = new ProfileService(dir);
        ClassService reloaded = new ClassService(reloadedProfiles, new InnerContentService(reloadedProfiles));
        assertTrue(reloadedProfiles.createOrLoad(mage).isCassianTrialRecognized(), "recognition survives restart");
        assertTrue(reloaded.qualifySssArchmage(mage), "recognized Lv.45 ARCHMAGE qualifies before any ending");
        assertTrue(reloaded.qualifySssArchmage(sage), "recognized Lv.45 GRAND_SAGE qualifies");
        assertTrue(reloaded.qualifySssArchmage(legacy), "legacy SSS class remains available without a new recognition flag");
        assertFalse(reloadedProfiles.createOrLoad(legacy).isCassianTrialRecognized(), "legacy qualification does not invent recognition");
        var savedMage = new ProfileService(dir).createOrLoad(mage);
        assertEquals(JobClass.SSS_ARCHMAGE, savedMage.getJobClass(), "awarded class survives restart");
        assertEquals(1.0, savedMage.getExtraStats().get("AETHER_AUTHORITY"), 1e-9, "earned SSS grants authority");
        assertEquals(45, savedMage.getLevel(), "qualifying retains level");
        assertEquals(12L, savedMage.getXp(), "qualifying retains experience");
    }

    private static void testCodexAndMilestones() throws Exception {
        Path dir = createTempDir("isekai_cls_4_");
        ProfileService profiles1 = new ProfileService(dir);
        InnerContentService inner1 = new InnerContentService(profiles1);
        ClassService classes1 = new ClassService(profiles1, inner1);
        UUID id = UUID.randomUUID();

        assertTrue(classes1.recordCodex(id, "LIZARDMAN"), "First codex record returns true");
        assertFalse(classes1.recordCodex(id, "LIZARDMAN"), "Duplicate codex record returns false");
        for (int i = 2; i <= 10; i++) {
            assertTrue(classes1.recordCodex(id, "ENTRY_" + i), "Record codex " + i);
        }
        assertEquals(1, profiles1.createOrLoad(id).getAvailableStatPoints(), "10-entry codex milestone grants +1 stat point");

        ProfileService profiles2 = new ProfileService(dir);
        ClassService classes2 = new ClassService(profiles2, new InnerContentService(profiles2));
        assertEquals(10, classes2.getCodexEntries(id).size(), "Codex entries persisted");
    }

    private static void testMasteryCollectionAchievements() throws Exception {
        Path dir = createTempDir("isekai_cls_5_");
        ProfileService profiles = new ProfileService(dir);
        InnerContentService inner = new InnerContentService(profiles);
        ClassService classes = new ClassService(profiles, inner);
        UUID id = UUID.randomUUID();

        assertThrows(IllegalArgumentException.class, () -> classes.addCraftingMasteryXp(id, -10), "Negative mastery XP rejected");
        classes.addCraftingMasteryXp(id, 300);
        assertEquals(300, classes.getCraftingMasteryXp(id), "Mastery XP accumulated");
        assertEquals(InnerContentService.MasteryTier.ARTISAN,
                inner.getMasteryTier(id, PlayerRpgProfile.MasteryDiscipline.SMITHING), "300 XP -> ARTISAN tier");
        assertEquals(0.04, inner.getCraftedBonusRate(id, PlayerRpgProfile.MasteryDiscipline.SMITHING), 1e-9, "ARTISAN bonus rate 4%");

        assertTrue(inner.completeCollectionSet(id, "농가 촌락 세트"), "Collection set completed");
        assertFalse(inner.completeCollectionSet(id, "농가 촌락 세트"), "Collection set idempotent");

        assertTrue(inner.grantAchievement(id, "셔츠의 기적", 2), "Achievement granted once");
        assertFalse(inner.grantAchievement(id, "셔츠의 기적", 2), "Duplicate achievement does not re-grant stat points");
        assertEquals(2, profiles.createOrLoad(id).getAvailableStatPoints(), "Achievement stat bonus granted exactly once");
    }
}
