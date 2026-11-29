package com.isekai.rpg;

import com.isekai.rpg.combat.HitLocationAndCombatTest;
import com.isekai.rpg.combat.M1JointAndSyncTest;
import com.isekai.rpg.combat.M3aCodecAndJointTest;
import com.isekai.rpg.combat.M3aMovementAndAttackTest;
import com.isekai.rpg.combat.M3aStatsAndGearStaminaTest;
import com.isekai.rpg.combat.M3aSweepDamageAndLockonTest;
import com.isekai.rpg.combat.M3bClashDeflectAndCounterTest;
import com.isekai.rpg.combat.M3bDefenseAndVitalsTest;
import com.isekai.rpg.combat.M3bStaggerAndBalanceTest;
import com.isekai.rpg.combat.M3cCurvedDerivativeCatchTest;
import com.isekai.rpg.combat.M3cGolemAndPatternTest;
import com.isekai.rpg.combat.M3cRegressionTest;
import com.isekai.rpg.combat.M3cTelegraphAndAutoDodgeTest;
import com.isekai.rpg.combat.M3dHumanoidPvpAndCircleTest;
import com.isekai.rpg.combat.M3dInsightAndPveInterruptionTest;
import com.isekai.rpg.combat.M3dRangedAndJudgmentLogTest;
import com.isekai.rpg.entity.EndgameServiceAndModuleHookTest;
import com.isekai.rpg.entity.EntityIntelligenceAndDoomTest;
import com.isekai.rpg.magic.V2MagicTrialTest;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java 21 unit test runner executing all M3 combat, entity intelligence,
 * doom counter, endgame, and ServiceLoader integration tests.
 */
public final class M3AllTestsRunner {

    private M3AllTestsRunner() {
    }

    public static void main(String[] args) {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));

        List<TestAssertions.TestCase> allTests = new ArrayList<>();
        allTests.addAll(HitLocationAndCombatTest.tests());
        allTests.addAll(M1JointAndSyncTest.tests());
        allTests.addAll(EntityIntelligenceAndDoomTest.tests());
        allTests.addAll(EndgameServiceAndModuleHookTest.tests());
        allTests.addAll(M3aCodecAndJointTest.tests());
        allTests.addAll(M3aStatsAndGearStaminaTest.tests());
        allTests.addAll(M3aMovementAndAttackTest.tests());
        allTests.addAll(M3aSweepDamageAndLockonTest.tests());
        allTests.addAll(M3bDefenseAndVitalsTest.tests());
        allTests.addAll(M3bClashDeflectAndCounterTest.tests());
        allTests.addAll(M3bStaggerAndBalanceTest.tests());
        allTests.addAll(M3cGolemAndPatternTest.tests());
        allTests.addAll(M3cTelegraphAndAutoDodgeTest.tests());
        allTests.addAll(M3cCurvedDerivativeCatchTest.tests());
        allTests.addAll(M3cRegressionTest.tests());
        allTests.addAll(M3dHumanoidPvpAndCircleTest.tests());
        allTests.addAll(M3dInsightAndPveInterruptionTest.tests());
        allTests.addAll(M3dRangedAndJudgmentLogTest.tests());
        allTests.addAll(M5V1TrialToolsTest.tests());
        allTests.addAll(V2MagicTrialTest.tests());

        int passed = 0;
        int failed = 0;
        for (TestAssertions.TestCase tc : allTests) {
            try {
                tc.body().run();
                passed++;
                System.out.println("[PASS] " + tc.name());
            } catch (Throwable t) {
                failed++;
                System.err.println("[FAIL] " + tc.name() + " -> " + t.getMessage());
                t.printStackTrace(System.err);
            }
        }

        int total = allTests.size();
        System.out.println(String.format("M3 SUMMARY: total=%d, passed=%d, failed=%d", total, passed, failed));
        if (total == 0 || failed > 0) {
            System.exit(1);
        }
    }
}
