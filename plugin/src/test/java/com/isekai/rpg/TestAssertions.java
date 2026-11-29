package com.isekai.rpg;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Lightweight pure-Java 21 test assertion and registration utilities.
 */
public final class TestAssertions {

    @FunctionalInterface
    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    public record TestCase(String name, ThrowingRunnable body) {
    }

    private TestAssertions() {
    }

    public static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    public static void assertFalse(boolean condition, String message) {
        if (condition) {
            throw new AssertionError(message);
        }
    }

    public static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    public static void assertEquals(int expected, int actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    public static void assertEquals(Object expected, Object actual, String message) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    public static void assertEquals(double expected, double actual, double delta, String message) {
        if (Double.isNaN(expected) || Double.isNaN(actual) || Math.abs(expected - actual) > delta) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ", delta=" + delta + ")");
        }
    }

    public static void assertBitExact(double expected, double actual, String message) {
        if (Double.doubleToLongBits(expected) != Double.doubleToLongBits(actual)) {
            throw new AssertionError(message + " (bit-exact mismatch: expected=" + expected + ", actual=" + actual + ")");
        }
    }

    public static <T extends Throwable> T assertThrows(Class<T> expectedType, ThrowingRunnable action, String message) {
        try {
            action.run();
        } catch (Throwable t) {
            if (expectedType.isInstance(t)) {
                return expectedType.cast(t);
            }
            throw new AssertionError(message + " (threw " + t.getClass().getName() + " instead of " + expectedType.getName() + ")", t);
        }
        throw new AssertionError(message + " (expected " + expectedType.getName() + " but nothing was thrown)");
    }

    public static Path createTempDir(String prefix) throws Exception {
        Path dir = Files.createTempDirectory(prefix);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try {
                        Files.deleteIfExists(p);
                    } catch (IOException ignored) {
                    }
                });
            } catch (IOException ignored) {
            }
        }));
        return dir;
    }

    public static void register(List<TestCase> cases, String name, ThrowingRunnable body) {
        cases.add(new TestCase(name, body));
    }
}
