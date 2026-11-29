package com.isekai.rpg.entity;

/**
 * Immutable snapshot of the global sentient-death doom counter.
 */
public record DoomCounterSnapshot(
        long sentientDeaths,
        long threshold,
        boolean apocalypseTriggered,
        boolean loopStopped
) {
}
