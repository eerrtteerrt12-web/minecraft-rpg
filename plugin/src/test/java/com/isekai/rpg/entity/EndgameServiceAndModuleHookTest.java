package com.isekai.rpg.entity;

import com.isekai.rpg.TestAssertions;
import com.isekai.rpg.core.IsekaiRpgRuntime;
import com.isekai.rpg.core.JobClass;
import com.isekai.rpg.core.RpgModuleHook;
import com.isekai.rpg.defense.HitLocation;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.isekai.rpg.TestAssertions.*;

public final class EndgameServiceAndModuleHookTest {

    private EndgameServiceAndModuleHookTest() {
    }

    public static List<TestCase> tests() {
        List<TestCase> list = new ArrayList<>();
        register(list, "M3.ModuleHook.serviceLoaderWiresAllServices", EndgameServiceAndModuleHookTest::testServiceLoaderWiresAllServices);
        register(list, "M3.Endgame.angelsCorrosionAndSummonGates", EndgameServiceAndModuleHookTest::testAngelsCorrosionAndSummonGates);
        register(list, "M3.Endgame.defeatScientistRequiresSummonRitual", EndgameServiceAndModuleHookTest::testDefeatScientistRequiresSummonRitual);
        register(list, "M3.Endgame.scientist3PhaseBossMechanics", EndgameServiceAndModuleHookTest::testScientist3PhaseBoss);
        register(list, "M3.Endgame.recordBossHitDoubleMaxValueClampsAndReloadsCleanly", EndgameServiceAndModuleHookTest::testRecordBossHitDoubleMaxClampsAndReloads);
        register(list, "M3.Endgame.defeatLoopStopBranchesJoinClosureAndReload", EndgameServiceAndModuleHookTest::testDefeatBranchesAndJoinClosure);
        register(list, "M3.Endgame.legacyChoiceAndCassianReturnAfterReload", EndgameServiceAndModuleHookTest::testLegacyReturnAndCassianSupport);
        return list;
    }

    private static void testServiceLoaderWiresAllServices() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_sl_");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            assertTrue(rt.hasModuleHook("combat"), "combat hook id discovered");
            assertTrue(rt.hasCombatHook(), "hasCombatHook() true");
            assertTrue(rt.combatHook() != null, "combatHook registered");
            assertTrue(rt.combatService() != null, "combatService registered");
            assertTrue(rt.entityIntelligenceService() != null, "entityIntelligenceService registered");
            assertTrue(rt.endgameService() != null, "endgameService registered");

            for (RpgModuleHook hook : rt.hooks()) {
                hook.onDisable();
            }
            assertTrue(Files.isRegularFile(dir.resolve("doom-state.yml")), "onDisable flushed doom-state.yml");
            assertTrue(Files.isRegularFile(dir.resolve("world-doom.yml")), "onDisable flushed world-doom.yml");
        }
    }

    private static void testAngelsCorrosionAndSummonGates() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_end_gates_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 10\n");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            EndgameService end = (EndgameService) rt.endgameService();

            assertEquals(0.0, end.getCorrosionLevel(), 1e-9, "corrosion 0 before apocalypse");
            assertEquals(0, end.getRemainingAngels(), "angels 0 before apocalypse");
            assertFalse(end.summonScientist(true), "cannot summon before apocalypse");

            for (int i = 0; i < 10; i++) {
                ei.recordEntityDeath("LIZARDMAN");
            }

            assertEquals(1.0, end.getCorrosionLevel(), 1e-9, "Stage 1 corrosion active");
            assertEquals(7, end.getRemainingAngels(), "7 Angels spawned");
            assertEquals(2, end.advanceCorrosionStage(30), "Stage 2 at 30m with >=4 angels");
            assertEquals(2.0, end.getCorrosionLevel(), 1e-9, "corrosion level 2.0");
            assertEquals(3, end.advanceCorrosionStage(90), "Stage 3 at 90m with angels alive");
            assertEquals(3.0, end.getCorrosionLevel(), 1e-9, "corrosion level 3.0");

            assertFalse(end.summonScientist(true), "blocked while 7 angels remain");
            for (int i = 0; i < 6; i++) {
                end.defeatAngel();
            }
            assertEquals(1, end.getRemainingAngels(), "1 angel left");
            assertFalse(end.summonScientist(true), "blocked while 1 angel remains");

            end.defeatAngel();
            assertEquals(0, end.getRemainingAngels(), "0 angels left");
            assertEquals(7, end.getDefeatedAngelRemnants(), "7 remnants collected");
            assertFalse(end.summonScientist(false), "blocked without anchor core + remnants");
            assertTrue(end.summonScientist(true), "summoned when 0 angels + remnants + core");
        }
    }

    private static void testDefeatScientistRequiresSummonRitual() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_end_ritual_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 5\n");
        UUID brandNewPlayer = UUID.randomUUID();
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            EndgameService end = (EndgameService) rt.endgameService();
            for (int i = 0; i < 5; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            for (int i = 0; i < 7; i++) {
                end.defeatAngel();
            }
            assertEquals(0, end.getRemainingAngels(), "0 angels remaining");
            assertFalse(end.summonScientist(false), "summonScientist(false) rejected");
            assertFalse(end.isScientistSummoned(), "scientistSummoned remains false");

            // A12 regression: defeatScientist() MUST NOT bypass summonScientist(true)
            end.defeatScientist();
            assertFalse(end.isScientistDefeated(), "defeatScientist blocked when scientist not summoned");
            assertFalse(ei.getCounterSnapshot().loopStopped(), "loopStopped remains false");
            assertFalse(end.isWorldClosedToNewPlayers(), "world remains open to new players");
            assertTrue(end.canPlayerJoin(brandNewPlayer), "new player can still join");

            // Now satisfy the ritual properly
            assertTrue(end.summonScientist(true), "summonScientist(true) succeeds");
            end.defeatScientist();
            assertTrue(end.isScientistDefeated(), "scientist defeated after genuine summon");
            assertTrue(ei.getCounterSnapshot().loopStopped(), "loop stopped after genuine defeat");
            assertTrue(end.isWorldClosedToNewPlayers(), "world closed after genuine defeat");
            assertFalse(end.canPlayerJoin(brandNewPlayer), "new player blocked after genuine defeat");
        }
    }

    private static void testScientist3PhaseBoss() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_boss_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 5\n");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            EndgameService end = (EndgameService) rt.endgameService();
            for (int i = 0; i < 5; i++) {
                ei.recordEntityDeath("SPIRIT");
            }
            for (int i = 0; i < 7; i++) {
                end.defeatAngel();
            }
            assertTrue(end.summonScientist(true), "Scientist summoned");
            assertEquals(1, end.getScientistPhase(), "Phase 1 active");

            // Phase 1 adaptive HitLocation barrier
            double firstHead = end.recordBossHit(HitLocation.HEAD, 20.0);
            assertEquals(20.0, firstHead, 1e-6, "First HEAD hit unresisted");
            assertEquals(HitLocation.HEAD, end.getBossAdaptiveBarrierLocation(), "Barrier adapted to HEAD");

            double secondHead = end.recordBossHit(HitLocation.HEAD, 20.0);
            assertEquals(4.0, secondHead, 1e-6, "Repeated HEAD hit resisted to 20%");

            double torso1 = end.recordBossHit(HitLocation.TORSO, 30.0);
            assertEquals(30.0, torso1, 1e-6, "Alternating TORSO hit breaks old barrier");
            assertEquals(HitLocation.TORSO, end.getBossAdaptiveBarrierLocation(), "Barrier shifted to TORSO");

            // Phase 2 & 3 transitions
            end.updateScientistBossHpRatio(0.60);
            assertEquals(2, end.getScientistPhase(), "Phase 2 reached");
            assertTrue(end.isBossPhase2TurretsActive(), "Phase 2 turrets active");

            end.updateScientistBossHpRatio(0.20);
            assertEquals(3, end.getScientistPhase(), "Phase 3 reached");
            assertEquals(45.0, end.getBossResetChantRemainingSeconds(), 1e-6, "45s chant started");
            assertFalse(end.tickPhase3ResetChant(20.0), "Chant still running at 25s");
            assertEquals(25.0, end.getBossResetChantRemainingSeconds(), 1e-6, "25s remaining");

            end.defeatScientist();
            assertTrue(end.isScientistDefeated(), "Scientist defeated before reset completed");
            assertTrue(ei.getCounterSnapshot().loopStopped(), "Loop stopped");
        }
    }

    private static void testRecordBossHitDoubleMaxClampsAndReloads() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_boss_max_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 5\n");
        try (IsekaiRpgRuntime rt = IsekaiRpgRuntime.create(dir)) {
            EntityIntelligenceService ei = rt.entityIntelligenceService();
            EndgameService end = (EndgameService) rt.endgameService();
            for (int i = 0; i < 5; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            for (int i = 0; i < 7; i++) {
                end.defeatAngel();
            }
            assertTrue(end.summonScientist(true), "Scientist summoned");

            double first = end.recordBossHit(HitLocation.HEAD, Double.MAX_VALUE);
            assertTrue(Double.isFinite(first) && first == Double.MAX_VALUE, "first MAX_VALUE hit finite");

            // Repeated hits at MAX_VALUE would sum to Infinity without clamping
            for (int i = 0; i < 5; i++) {
                double hitHead = end.recordBossHit(HitLocation.HEAD, Double.MAX_VALUE);
                assertTrue(Double.isFinite(hitHead) && hitHead <= Double.MAX_VALUE, "repeated HEAD hit finite");
                double hitTorso = end.recordBossHit(HitLocation.TORSO, Double.MAX_VALUE);
                assertTrue(Double.isFinite(hitTorso) && hitTorso <= Double.MAX_VALUE, "repeated TORSO hit finite");
            }

            // Force persistence of bossLocationDamage
            end.setBossPhase(2);
        }

        String raw = Files.readString(dir.resolve("doom-state.yml"), StandardCharsets.UTF_8);
        assertFalse(raw.contains(".inf") || raw.contains("Infinity"), "doom-state.yml must not contain .inf / Infinity");
        Object parsed = new Yaml().load(raw);
        assertTrue(parsed instanceof Map<?, ?>, "doom-state.yml parses cleanly via SnakeYAML");
        Map<?, ?> root = (Map<?, ?>) parsed;
        Map<?, ?> endgameMap = (Map<?, ?>) root.get("endgame");
        Map<?, ?> dmgMap = (Map<?, ?>) endgameMap.get("bossLocationDamage");
        for (Object valObj : dmgMap.values()) {
            double val = ((Number) valObj).doubleValue();
            assertTrue(Double.isFinite(val) && val <= Double.MAX_VALUE, "persisted damage must be finite <= MAX_VALUE");
        }

        try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
            EndgameService end2 = (EndgameService) rt2.endgameService();
            assertEquals(2, end2.getScientistPhase(), "reloaded Phase 2 cleanly");
            assertEquals(5L, rt2.entityIntelligenceService().getCounterSnapshot().sentientDeaths(), "reloaded 5 deaths cleanly");
        }
    }

    private static void testDefeatBranchesAndJoinClosure() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_end_branches_");
        Files.writeString(dir.resolve("config.yml"), "doom:\n  sentient-death-threshold: 5\n");
        UUID existingPlayer = UUID.randomUUID();
        UUID sssPlayer = UUID.randomUUID();
        UUID brandNewPlayer = UUID.randomUUID();

        try (IsekaiRpgRuntime rt1 = IsekaiRpgRuntime.create(dir)) {
            rt1.profileService().createOrLoad(existingPlayer);
            assertTrue(rt1.classService().selectStarterClass(sssPlayer, "APPRENTICE_MAGE"), "SSS candidate starts as apprentice");
            rt1.profileService().setLevel(sssPlayer, 45);
            assertTrue(rt1.classService().advanceClass(sssPlayer, "ARCHMAGE"), "SSS candidate reaches archmage");
            assertTrue(rt1.classService().recordCassianTrialRecognition(sssPlayer), "Cassian recognizes candidate before ending");
            assertTrue(rt1.classService().qualifySssArchmage(sssPlayer), "SSS earned before return");

            EntityIntelligenceService ei = rt1.entityIntelligenceService();
            EndgameService end = (EndgameService) rt1.endgameService();
            assertFalse(end.chooseEndingBranch(sssPlayer, "RETURN"), "qualification alone cannot skip loop end");
            for (int i = 0; i < 5; i++) {
                ei.recordEntityDeath("VILLAGER");
            }
            for (int i = 0; i < 7; i++) {
                end.defeatAngel();
            }
            assertTrue(end.summonScientist(true), "summon Scientist");
            end.defeatScientist();

            assertTrue(ei.getCounterSnapshot().loopStopped(), "loopStopped=true");
            assertEquals(0.0, end.getCorrosionLevel(), 1e-9, "corrosion stops after loopStopped");
            assertTrue(end.isWorldDamagePersisted(), "worldDamagePersisted=true");
            assertTrue(end.canPlayerJoin(existingPlayer), "existing persisted player allowed");
            assertFalse(end.canPlayerJoin(brandNewPlayer), "new player blocked");

            assertFalse(end.chooseEndingBranch(existingPlayer, "RETURN", false), "RETURN blocked without SSS Archmage");
            assertTrue(end.chooseEndingBranch(existingPlayer, "STAY", false), "STAY allowed");
            assertEquals(EndgameService.ReturnResult.NOT_SELECTED, end.executeReturn(existingPlayer, () -> {
                throw new AssertionError("STAY must not trigger a transfer");
            }), "STAY cannot lead to a return");
            assertTrue(end.chooseEndingBranch(sssPlayer, "RETURN", false), "RETURN allowed for SSS_ARCHMAGE player");
            assertTrue(end.chooseEndingBranch(brandNewPlayer, "RETURN", true), "RETURN allowed when SSS_ARCHMAGE available");
            assertEquals(EndgameService.ReturnResult.TRANSFER_FAILED, end.executeReturn(sssPlayer, () -> false),
                    "failed transfer preserves choice without marking return completed");
            assertFalse(end.hasReturned(sssPlayer), "failed move is retryable");
            assertEquals(EndgameService.ReturnResult.RETURNED, end.executeReturn(sssPlayer, () -> true), "retry succeeds");
            assertFalse(end.chooseEndingBranch(sssPlayer, "STAY"), "completed return cannot switch to STAY");
        }

        // Verify persisted closure & choices across runtime reload
        try (IsekaiRpgRuntime rt2 = IsekaiRpgRuntime.create(dir)) {
            EndgameService end2 = (EndgameService) rt2.endgameService();
            assertTrue(rt2.entityIntelligenceService().getCounterSnapshot().loopStopped(), "loopStopped persisted");
            assertTrue(end2.isWorldDamagePersisted(), "worldDamagePersisted persisted");
            assertTrue(end2.canPlayerJoin(existingPlayer), "existing player still allowed after reload");
            assertFalse(end2.canPlayerJoin(brandNewPlayer), "new player still blocked after reload");
            assertEquals("STAY", end2.getEndingChoice(existingPlayer), "STAY choice persisted");
            assertEquals("RETURN", end2.getEndingChoice(sssPlayer), "RETURN choice persisted");
            assertTrue(end2.hasReturned(sssPlayer), "successful transfer persisted");
            assertEquals(EndgameService.ReturnResult.ALREADY_RETURNED, end2.executeReturn(sssPlayer, () -> {
                throw new AssertionError("persisted completion suppresses a second transfer");
            }), "repeat is idempotent after restart");
            assertEquals(EndgameService.ReturnResult.RETURNED, end2.executeReturn(brandNewPlayer, () -> true),
                    "existing trusted supporter API retains authorization across reload");
        }
    }

    private static void testLegacyReturnAndCassianSupport() throws Exception {
        Path dir = TestAssertions.createTempDir("m3_legacy_return_");
        UUID legacySss = UUID.randomUUID();
        UUID oldChoice = UUID.randomUUID();
        UUID cassianPlayer = UUID.randomUUID();
        UUID unqualified = UUID.randomUUID();
        Path playersDir = Files.createDirectories(dir.resolve("players"));
        Files.writeString(playersDir.resolve(legacySss + ".yml"),
                "playerId: " + legacySss + "\nlevel: 44\nactiveClassId: SSS_ARCHMAGE\n");
        Files.writeString(dir.resolve("doom-state.yml"), """
                sentientDeaths: 5
                threshold: 5
                apocalypseTriggered: true
                loopStopped: true
                endgame:
                  scientistDefeated: true
                  worldClosedToNewPlayers: true
                  endingChoices:
                    %s: RETURN
                """.formatted(oldChoice));

        try (IsekaiRpgRuntime runtime = IsekaiRpgRuntime.create(dir)) {
            EndgameService ending = (EndgameService) runtime.endgameService();
            runtime.profileService().createOrLoad(cassianPlayer);
            runtime.profileService().createOrLoad(unqualified);
            assertTrue(ending.hasEndingReturnAuthority(legacySss), "existing class authorizes return");
            assertTrue(ending.chooseEndingBranch(legacySss, "RETURN"), "legacy SSS can select return");
            assertFalse(ending.chooseEndingBranch(unqualified, "RETURN"), "ordinary unqualified profile denied");
            assertFalse(ending.grantCassianReturnSupport(UUID.randomUUID()), "support does not create unknown profiles");
            assertTrue(ending.grantCassianReturnSupport(cassianPlayer), "Cassian assistance recorded separately");
            assertFalse(ending.hasReturned(oldChoice), "an old saved RETURN choice is awaiting transfer");
            assertEquals(EndgameService.ReturnResult.RETURNED, ending.executeReturn(oldChoice, () -> true),
                    "an old authorized choice can still be executed");
        }

        try (IsekaiRpgRuntime runtime = IsekaiRpgRuntime.create(dir)) {
            EndgameService ending = (EndgameService) runtime.endgameService();
            assertTrue(ending.hasEndingReturnAuthority(cassianPlayer), "Cassian support survives reload");
            assertTrue(ending.chooseEndingBranch(cassianPlayer, "RETURN"), "supported character may choose return");
            assertEquals(EndgameService.ReturnResult.RETURNED, ending.executeReturn(cassianPlayer, () -> true),
                    "supported character may execute return");
            assertEquals(null, runtime.classService().getCurrentJobClass(cassianPlayer), "support and return do not grant SSS");
            assertFalse(ending.chooseEndingBranch(unqualified, "RETURN"), "support is specific to the intended character");
            assertEquals(JobClass.SSS_ARCHMAGE, runtime.classService().getCurrentJobClass(legacySss),
                    "old qualification remains unchanged");
        }
    }
}
