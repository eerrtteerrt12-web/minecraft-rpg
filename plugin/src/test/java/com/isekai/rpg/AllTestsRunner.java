package com.isekai.rpg;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java 21 unit test runner executing all M2 test suites without external JUnit dependencies.
 */
public final class AllTestsRunner {

    private AllTestsRunner() {
    }

    public static void main(String[] args) {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));

        List<TestAssertions.TestCase> allTests = new ArrayList<>();
        allTests.addAll(ProfileAndStatsTest.tests());
        allTests.addAll(UnifiedDefenseServiceTest.tests());
        allTests.addAll(ArmorGradeResolverTest.tests());
        allTests.addAll(ClassAndInnerContentTest.tests());
        allTests.addAll(ContentAndTranslationTest.tests());
        allTests.addAll(RuntimeAndModuleHookTest.tests());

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
        System.out.println(String.format("SUMMARY: total=%d, passed=%d, failed=%d", total, passed, failed));
        if (total == 0 || failed > 0) {
            System.exit(1);
        }
    }
}
