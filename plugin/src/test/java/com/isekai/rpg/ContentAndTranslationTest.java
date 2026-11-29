package com.isekai.rpg;

import com.isekai.rpg.content.FactionService;
import com.isekai.rpg.content.PrologueService;
import com.isekai.rpg.content.QuestService;
import com.isekai.rpg.content.TextChannel;
import com.isekai.rpg.content.TranslationChannel;
import com.isekai.rpg.content.TranslationService;
import com.isekai.rpg.core.InnerContentService;
import com.isekai.rpg.core.ProfileService;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class ContentAndTranslationTest {

    private ContentAndTranslationTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "Content.translationChannelsAndAncientDeviceFormat", ContentAndTranslationTest::testTranslationAndDeviceCounter);
        register(list, "Content.factionReputationAll7TiersAndBounds", ContentAndTranslationTest::testFactionsAndTiers);
        register(list, "Content.firstQuestStepsCompletionAndRewards", ContentAndTranslationTest::testQuestLifecycle);
        register(list, "Content.prologueMultiProfileAndSpoilerFree", ContentAndTranslationTest::testPrologueAndProfiles);
        return list;
    }

    private static void testTranslationAndDeviceCounter() {
        TranslationService tr = new TranslationService();

        String voice = tr.renderForPlayer(TextChannel.VOICE_CHAT, "도움이 필요합니다", "ko", "en");
        assertFalse(voice.equals("도움이 필요합니다"), "Cross-language VOICE_CHAT translated");
        assertEquals("같은 언어 대화", tr.renderForPlayer(TextChannel.VOICE_CHAT, "같은 언어 대화", "ko", "ko"),
                "Same-language VOICE_CHAT preserved");
        assertEquals("", tr.renderForPlayer(TextChannel.VOICE_CHAT, "", "ko", "en"), "Empty voice preserved");
        assertEquals("   ", tr.renderForPlayer(TextChannel.SIGN, "   ", "ancient", "ko"), "Whitespace sign preserved");

        String signRaw = "§#Kaelith-Vorna // 12";
        String bookRaw = "Vorna-tel-arx: 77";
        String devRaw = "◈⟊⟁-COUNTER: 1240";
        assertEquals(signRaw, tr.renderForPlayer(TextChannel.SIGN, signRaw, "k2_native", "ko"), "SIGN verbatim");
        assertEquals(bookRaw, tr.renderForPlayer(TextChannel.BOOK, bookRaw, "k2_native", "ko"), "BOOK verbatim");
        assertEquals(devRaw, tr.renderForPlayer(TextChannel.ANCIENT_DEVICE, devRaw, "ancient", "ko"), "ANCIENT_DEVICE verbatim");
        assertEquals(signRaw, tr.renderForPlayer(TranslationChannel.TEXT_SIGN, signRaw, "k2_native", "ko"), "TranslationChannel TEXT_SIGN");

        String formatted = tr.formatAncientDeviceCounter(4312L);
        assertEquals("◈ ⌬⍙⍜-Ⅶ  [ 004,312 ]  ⏣ ⎊⍧", formatted, "Ancient device 6-digit zero-padded comma format");
        assertFalse(formatted.contains("/"), "Ancient device counter never shows denominator");
        assertFalse(formatted.contains("사망자"), "Ancient device counter never shows death label");
    }

    private static void testFactionsAndTiers() throws Exception {
        Path dir = createTempDir("isekai_fac_1_");
        ProfileService profiles = new ProfileService(dir);
        FactionService factions = new FactionService(profiles);
        assertEquals(7, FactionService.allFactions().size(), "7 canonical factions");
        assertEquals(FactionService.FACTION_VALENTIA_CROWN, FactionService.normalizeFactionId("KINGDOM_2"), "KINGDOM_2 alias");

        UUID id = UUID.randomUUID();
        assertEquals(0, factions.getReputation(id, "UNKNOWN_FACTION"), "Unknown faction defaults to 0");
        assertEquals(1.00, factions.getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "Neutral multiplier 1.0");

        factions.adjustReputation(id, "KINGDOM_2", 60);
        assertEquals(0.90, factions.getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "FRIENDLY multiplier 0.90");

        factions.adjustReputation(id, "KINGDOM_2", 999999);
        assertEquals(1000, factions.getReputation(id, "KINGDOM_2"), "Upper clamp +1000");
        assertEquals(0.80, factions.getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "ALLIED multiplier 0.80");

        factions.adjustReputation(id, "KINGDOM_2", -1060);
        assertEquals(-60, factions.getReputation(id, "KINGDOM_2"), "1000 - 1060 = -60");
        assertEquals(FactionService.ReputationTier.WARY, factions.getTier(id, "KINGDOM_2"), "WARY tier");
        assertEquals(1.25, factions.getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "WARY multiplier 1.25");

        factions.adjustReputation(id, "KINGDOM_2", -999999);
        assertEquals(-1000, factions.getReputation(id, "KINGDOM_2"), "Lower clamp -1000");
        assertEquals(1.50, factions.getMerchantPriceMultiplier(id, "KINGDOM_2"), 1e-9, "HOSTILE multiplier 1.50");
    }

    private static void testQuestLifecycle() throws Exception {
        Path dir = createTempDir("isekai_q_1_");
        ProfileService profiles = new ProfileService(dir);
        FactionService factions = new FactionService(profiles);
        InnerContentService inner = new InnerContentService(profiles);
        QuestService quests = new QuestService(profiles, factions, inner);
        UUID id = UUID.randomUUID();

        assertEquals("ACTIVE", quests.acceptFirstQuest(id), "First quest accepted");
        assertEquals("ACTIVE", quests.acceptFirstQuest(id), "Accept is idempotent");
        assertEquals("ACTIVE", quests.getQuestState(id, "FIRST_QUEST"), "FIRST_QUEST alias lookup");

        assertFalse(quests.completeFirstQuest(id, false), "Incomplete objectives rejected");
        assertEquals("ACTIVE", quests.getQuestState(id, QuestService.QUEST_FIRST), "Remains ACTIVE");

        quests.markStepCompleted(id, QuestService.STEP_TALK_HARON);
        quests.markStepCompleted(id, QuestService.STEP_CHECK_MIREILLE);
        assertFalse(quests.areFirstQuestStepsCompleted(id), "Missing PATROL_SLIME");
        quests.markStepCompleted(id, QuestService.STEP_PATROL_SLIME);
        assertTrue(quests.areFirstQuestStepsCompleted(id), "All 3 steps complete");

        assertTrue(quests.completeFirstQuest(id, true), "First quest completed");
        assertEquals("COMPLETED", quests.getQuestState(id, QuestService.QUEST_FIRST), "Quest state COMPLETED");
        assertEquals("AVAILABLE", quests.getQuestState(id, QuestService.QUEST_SECOND), "Q002 unlocked");
        assertEquals(25, quests.getReputation(id, "KINGDOM_2"), "valentia_crown +25");
        assertEquals(15, quests.getReputation(id, FactionService.FACTION_PIONEER_GUILD), "pioneer_guild +15");
        assertEquals(50L, profiles.createOrLoad(id).getSilver(), "50 silver granted");
        assertTrue(inner.getAchievements(id).contains(QuestService.ACHIEVEMENT_FIRST_STEP), "Achievement granted");
    }

    private static void testPrologueAndProfiles() throws Exception {
        Path dir = createTempDir("isekai_pro_1_");
        ProfileService profiles = new ProfileService(dir);
        FactionService factions = new FactionService(profiles);
        InnerContentService inner = new InnerContentService(profiles);
        QuestService quests = new QuestService(profiles, factions, inner);
        PrologueService prologue = new PrologueService(profiles, quests);

        UUID id = UUID.randomUUID();
        String first = prologue.onPlayerJoin(id);
        assertTrue(first.contains("PROLOGUE"), "First join enters PROLOGUE");
        String prompt = prologue.getProloguePrompt(id);
        for (String spoiler : new String[]{"패배한 과학자", "실험장", "차원 루프", "멸망의 천사", "scientist", "apocalypse", "실험자"}) {
            assertFalse(prompt.toLowerCase().contains(spoiler.toLowerCase()), "Spoiler leaked: " + spoiler);
        }

        prologue.setOriginContext(id, "연구실", "미완의 책임");
        prologue.completePrologue(id);
        assertTrue(prologue.isPrologueCompleted(id), "Prologue completed");
        assertEquals("ACTIVE", quests.getQuestState(id, QuestService.QUEST_FIRST), "Auto-accepted Q001");
        assertFalse(prologue.onPlayerJoin(id).contains("PROLOGUE_START"), "Returning player skips prologue");

        double[] spawnTrial = prologue.getArrivalSpawn(id);
        assertEquals(363.0, spawnTrial[0], 1e-6, "trial_r00 spawn X");
        assertEquals(69.0, spawnTrial[1], 1e-6, "trial_r00 spawn Y");
        assertEquals(116.0, spawnTrial[2], 1e-6, "trial_r00 spawn Z");

        prologue.setActiveProfile("inland_3816");
        double[] spawnInland = prologue.getArrivalSpawn(id);
        assertEquals(-3805.0, spawnInland[0], 1e-6, "inland_3816 spawn X");
        assertEquals(93.0, spawnInland[1], 1e-6, "inland_3816 spawn Y");
        assertEquals(2372.0, spawnInland[2], 1e-6, "inland_3816 spawn Z");

        prologue.setActiveProfile("world_flat_dev");
        assertEquals("world_flat_dev", prologue.getActiveProfile().worldName(), "world_flat_dev profile registered");
    }
}
