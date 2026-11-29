package com.isekai.rpg.entity;

import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.content.TranslationService;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.isekai.rpg.TestAssertions.*;

public final class EntityIntelligenceAndDoomTest {

    private EntityIntelligenceAndDoomTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3.Entity.all21SentientAndAll33NonSentient", EntityIntelligenceAndDoomTest::testCanonicalLists);
        register(list, "M3.Entity.namespaceCaseAndUnknownNormalization", EntityIntelligenceAndDoomTest::testNormalizationAndUnknown);
        register(list, "M3.Doom.thresholdTriggerAndSlimeExclusion", EntityIntelligenceAndDoomTest::testThresholdTriggerAndExclusion);
        register(list, "M3.Doom.reloadPersistenceAndLegacyFallback", EntityIntelligenceAndDoomTest::testPersistenceAndLegacyFallback);
        register(list, "M3.Doom.reloadPersistenceWithoutManualSaveAt50_299_9999", EntityIntelligenceAndDoomTest::testReloadWithoutSaveAt50_299_9999);
        register(list, "M3.Doom.bulk10000KillsBenchmarkAndCleanup", EntityIntelligenceAndDoomTest::testBulk10000KillsLatencyAndCleanup);
        register(list, "M3.Doom.tailShrinkSyncConfiguredThresholdTruncatesCleanly", EntityIntelligenceAndDoomTest::testTailShrinkSyncThresholdTruncatesCleanly);
        register(list, "M3.Doom.tailShrinkLinkEndgameServiceTruncatesCleanly", EntityIntelligenceAndDoomTest::testTailShrinkLinkEndgameTruncatesCleanly);
        register(list, "M3.Doom.configYamlThresholdOverride", EntityIntelligenceAndDoomTest::testConfigThresholdOverride);
        register(list, "M3.Doom.concurrentThreadSafety", EntityIntelligenceAndDoomTest::testConcurrentDeathRecording);
        return list;
    }

    private static void testCanonicalLists() {
        EntityIntelligenceRegistry reg = new EntityIntelligenceRegistry();
        String[] sentient = {
                "PLAYER", "VILLAGER", "WANDERING_TRADER", "PILLAGER", "VINDICATOR", "EVOKER",
                "ILLUSIONER", "WITCH", "PIGLIN", "PIGLIN_BRUTE", "LIZARDMAN", "SKALKIN_WARRIOR",
                "SKALKIN_SHAMAN", "SPIRIT", "FOREST_SPIRIT", "AETHER_SPIRIT", "NPC_HUMAN",
                "BANDIT", "CULTIST", "GOBLIN", "ORC"
        };
        assertEquals(21, sentient.length, "21 sentient types");
        for (String key : sentient) {
            assertTrue(reg.isSentient(key), "Expected sentient: " + key);
        }

        String[] nonSentient = {
                "SLIME", "KING_SLIME", "MAGMA_CUBE", "SILVERFISH", "ENDERMITE", "PHANTOM",
                "SPIDER", "CAVE_SPIDER", "CREEPER", "ZOMBIE", "HUSK", "DROWNED",
                "SKELETON", "STRAY", "BOGGED", "WITHER_SKELETON", "BLAZE", "GHAST",
                "GUARDIAN", "ELDER_GUARDIAN", "SHULKER", "WARDEN", "IRON_GOLEM", "SNOW_GOLEM",
                "COW", "PIG", "SHEEP", "CHICKEN", "HORSE", "WOLF",
                "WILD_BOAR", "ANGEL_OF_DOOM", "SCIENTIST_BOSS"
        };
        assertEquals(33, nonSentient.length, "33 non-sentient types");
        for (String key : nonSentient) {
            assertFalse(reg.isSentient(key), "Expected non-sentient: " + key);
        }
    }

    private static void testNormalizationAndUnknown() {
        EntityIntelligenceRegistry reg = new EntityIntelligenceRegistry();
        assertTrue(reg.isSentient("minecraft:villager"), "minecraft:villager");
        assertTrue(reg.isSentient("isekai:lizardman"), "isekai:lizardman");
        assertTrue(reg.isSentient("  IsEkAi:Forest_Spirit  "), "trimmed mixed-case");
        assertFalse(reg.isSentient("minecraft:slime"), "minecraft:slime");
        assertFalse(reg.isSentient("isekai:king_slime"), "isekai:king_slime");
        assertFalse(reg.isSentient("UNKNOWN_CUSTOM_MOB_XYZ"), "unknown -> false");
        assertFalse(reg.isSentient(""), "blank -> false");
        assertFalse(reg.isSentient(null), "null -> false");
    }

    private static void testThresholdTriggerAndExclusion() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_thresh_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            assertEquals(10000L, ei.getCounterSnapshot().threshold(), "default threshold 10000L");

            for (int i = 0; i < 20; i++) {
                ei.recordEntityDeath("SLIME");
                ei.recordEntityDeath("MAGMA_CUBE");
                ei.recordEntityDeath("ZOMBIE");
            }
            assertEquals(0L, ei.getCounterSnapshot().sentientDeaths(), "non-sentient deaths ignored");

            for (int i = 0; i < 9999; i++) {
                ei.recordEntityDeath(i % 2 == 0 ? "LIZARDMAN" : "SPIRIT");
            }
            DoomCounterSnapshot before = ei.getCounterSnapshot();
            assertEquals(9999L, before.sentientDeaths(), "9999 sentient deaths");
            assertFalse(before.apocalypseTriggered(), "not triggered at threshold - 1");

            String deviceDisplay = rt.translationService().formatAncientDeviceCounter(before.sentientDeaths());
            assertTrue(deviceDisplay.contains("009,999") && !deviceDisplay.contains("10,000"), "device counter formatted without denominator");

            ei.recordEntityDeath("VILLAGER");
            DoomCounterSnapshot exact = ei.getCounterSnapshot();
            assertEquals(10000L, exact.sentientDeaths(), "10000 sentient deaths");
            assertTrue(exact.apocalypseTriggered(), "apocalypse triggered at exact threshold");

            // Post-trigger deaths do not increment past threshold while apocalypse active
            ei.recordEntityDeath("PILLAGER");
            assertEquals(10000L, ei.getCounterSnapshot().sentientDeaths(), "count frozen once apocalypse triggered");
        }
    }

    private static void testPersistenceAndLegacyFallback() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_persist_");
        try (IsekaiRpgRuntime rt1 = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei1 = rt1.entityIntelligenceService();
            ei1.recordEntityDeath("LIZARDMAN");
            ei1.recordEntityDeath("SPIRIT");
            ei1.recordEntityDeath("PLAYER");
            assertTrue(Files.isRegularFile(dir.resolve("doom-state.yml")), "doom-state.yml persisted");
        }

        try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
            assertEquals(3L, rt2.entityIntelligenceService().getCounterSnapshot().sentientDeaths(), "reloaded from doom-state.yml");
            ((WorldDoomCounterService) rt2.entityIntelligenceService()).save();
            assertTrue(Files.isRegularFile(dir.resolve("world-doom.yml")), "world-doom.yml synced on save()");
        }

        // Legacy fallback when only world-doom.yml exists
        Files.deleteIfExists(dir.resolve("doom-state.yml"));
        try (IsekaiRpgRuntime rt3 = IsekaiRpgRuntime.create(dir)) {
            assertEquals(3L, rt3.entityIntelligenceService().getCounterSnapshot().sentientDeaths(), "fallback reload from world-doom.yml");
        }
    }

    private static void testReloadWithoutSaveAt50_299_9999() throws Exception {
        long[] counts = {50L, 299L, 9999L};
        for (long targetCount : counts) {
            Path dir = TestAssertions.createTempDir("m3_doom_nosave_" + targetCount + "_");
            try (IsekaiRpgRuntime rt1 = IsekaiRpgRuntime.create(dir)) {
                EntityIntelligenceService ei1 = rt1.entityIntelligenceService();
                for (long i = 0; i < targetCount; i++) {
                    ei1.recordEntityDeath("VILLAGER");
                }
                assertEquals(targetCount, ei1.getCounterSnapshot().sentientDeaths(), "recorded " + targetCount + " before close()");
            }
            // Reload WITHOUT ever calling save()
            try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
                DoomCounterSnapshot snap = rt2.entityIntelligenceService().getCounterSnapshot();
                assertEquals(targetCount, snap.sentientDeaths(), "reloaded exact " + targetCount + " without save()");
                assertFalse(snap.apocalypseTriggered(), "not yet triggered at " + targetCount);
            }
            deleteDirQuietly(dir);
            assertFalse(Files.exists(dir), "temp dir cleaned cleanly on Windows for n=" + targetCount);
        }
    }

    private static void testBulk10000KillsLatencyAndCleanup() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_bench_");
        long elapsedMs;
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            long t0 = System.nanoTime();
            for (int i = 0; i < 10000; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            long t1 = System.nanoTime();
            elapsedMs = (t1 - t0) / 1_000_000L;
            DoomCounterSnapshot snap = ei.getCounterSnapshot();
            assertEquals(10000L, snap.sentientDeaths(), "10,000 kills reached");
            assertTrue(snap.apocalypseTriggered(), "apocalypse triggered at 10,000");
            assertTrue(elapsedMs < 5000L, "10,000-kill loop should stay well under 5000ms (actual=" + elapsedMs + "ms)");
            System.out.println("  [BENCH] 10,000 VILLAGER deaths persisted in " + elapsedMs + " ms");
        }
        deleteDirQuietly(dir);
        assertFalse(Files.exists(dir), "temp dir deleted cleanly immediately after close()");
    }

    private static void deleteDirQuietly(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ex) {
                    throw new RuntimeException("Failed to delete " + p, ex);
                }
            });
        }
    }

    private static void testTailShrinkSyncThresholdTruncatesCleanly() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_shrink_thresh_");
        WorldDoomCounterService doom = new WorldDoomCounterService(dir, new EntityIntelligenceRegistry());
        assertEquals(10000L, doom.getCounterSnapshot().threshold(), "initial default threshold 10000");

        // Opens FileChannel and writes longer "threshold: 10000" tail
        assertEquals(1L, doom.recordEntityDeath("VILLAGER"), "first kill persisted");
        // Immediately shrink threshold (10000 -> 50) while FileChannel would otherwise be open (<150ms)
        doom.syncConfiguredThreshold(50L);
        assertEquals(2L, doom.recordEntityDeath("VILLAGER"), "second kill persisted with shorter tail");

        String raw = Files.readString(dir.resolve("doom-state.yml"), StandardCharsets.UTF_8);
        Object parsed = new Yaml().load(raw);
        assertTrue(parsed instanceof Map<?, ?>, "doom-state.yml parses cleanly with SnakeYAML");
        Map<?, ?> map = (Map<?, ?>) parsed;
        assertEquals(2L, ((Number) map.get("sentientDeaths")).longValue(), "raw YAML sentientDeaths == 2");
        assertEquals(50L, ((Number) map.get("threshold")).longValue(), "raw YAML threshold == 50");

        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            DoomCounterSnapshot snap = rt.entityIntelligenceService().getCounterSnapshot();
            assertEquals(2L, snap.sentientDeaths(), "reloaded sentientDeaths == 2");
            assertEquals(50L, snap.threshold(), "reloaded threshold == 50");
        }
        deleteDirQuietly(dir);
    }

    private static void testTailShrinkLinkEndgameTruncatesCleanly() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_shrink_link_");
        String longPadding = "p".repeat(512);
        Files.writeString(dir.resolve("doom-state.yml"),
                "sentientDeaths: 1\n"
                        + "threshold: 10000\n"
                        + "apocalypseTriggered: false\n"
                        + "loopStopped: false\n"
                        + "endgame:\n"
                        + "  corrosionStage: 0\n"
                        + "  extraLegacyPadding: " + longPadding + "\n",
                StandardCharsets.UTF_8);

        WorldDoomCounterService doom = new WorldDoomCounterService(dir, new EntityIntelligenceRegistry());
        // Opens FileChannel and writes the >512-byte tail including extraLegacyPadding
        assertEquals(2L, doom.recordEntityDeath("VILLAGER"), "kill before linkEndgameService");
        // Linking EndgameService drops unknown extraLegacyPadding and invalidates cachedTailBytes
        new EndgameService(doom, null);
        // Immediate write produces a much shorter tail
        assertEquals(3L, doom.recordEntityDeath("VILLAGER"), "kill after linkEndgameService");

        String raw = Files.readString(dir.resolve("doom-state.yml"), StandardCharsets.UTF_8);
        assertFalse(raw.contains(longPadding), "stale padding bytes were truncated");
        Object parsed = new Yaml().load(raw);
        assertTrue(parsed instanceof Map<?, ?>, "doom-state.yml parses cleanly via SnakeYAML after tail shrink");
        Map<?, ?> map = (Map<?, ?>) parsed;
        assertEquals(3L, ((Number) map.get("sentientDeaths")).longValue(), "raw YAML sentientDeaths == 3");

        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            DoomCounterSnapshot snap = rt.entityIntelligenceService().getCounterSnapshot();
            assertEquals(3L, snap.sentientDeaths(), "reloaded sentientDeaths == 3");
            assertEquals(10000L, snap.threshold(), "reloaded threshold == 10000");
        }
        deleteDirQuietly(dir);
    }

    private static void testConfigThresholdOverride() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_cfg_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 50\n");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            assertEquals(50L, ei.getCounterSnapshot().threshold(), "config.yml threshold loaded");
            for (int i = 0; i < 50; i++) {
                ei.recordEntityDeath("GOBLIN");
            }
            assertTrue(ei.getCounterSnapshot().apocalypseTriggered(), "triggered at configured 50");
        }
    }

    private static void testConcurrentDeathRecording() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_doom_conc_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            int threads = 4;
            int perThread = 500;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            CountDownLatch start = new CountDownLatch(1);
            for (int t = 0; t < threads; t++) {
                pool.submit(() -> {
                    try {
                        start.await();
                        for (int i = 0; i < perThread; i++) {
                            ei.recordEntityDeath("ORC");
                            ei.recordEntityDeath("SLIME");
                        }
                    } catch (InterruptedException ignored) {
                    }
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS), "concurrent workers finished");
            assertEquals((long) threads * perThread, ei.getCounterSnapshot().sentientDeaths(), "exact concurrent sentient sum");
        }
    }
}
