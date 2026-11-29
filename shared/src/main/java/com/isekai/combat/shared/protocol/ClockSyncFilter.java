package com.isekai.combat.shared.protocol;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;

/**
 * Tick-quantization-immune, coprime-ping clock synchronization filter shared between client and unit tests.
 * Uses min(RTT) and 2nd-largest raw offset over a 16-sample (~1.33s at 83ms cadence) sliding window,
 * asymmetric streak-based regime shift detection, and a +0.20-tick arrival lead for 1-tick early alignment.
 */
public final class ClockSyncFilter {

    public static final int WINDOW_SIZE = 16;
    public static final long PING_CADENCE_NS = 83_000_000L;
    public static final double UPWARD_SHIFT_THRESHOLD_MS = 75.0;
    public static final int UPWARD_SHIFT_STREAK = 6;
    public static final double DOWNWARD_SHIFT_THRESHOLD_MS = 40.0;
    public static final int DOWNWARD_SHIFT_STREAK = 4;
    public static final double ARRIVAL_BOUNDARY_LEAD_TICKS = 0.20;
    public static final int REGIME_MIN_SAMPLES = 10;
    private static final double NANOS_PER_TICK = 50_000_000.0;

    private final Deque<Double> rttSamples = new ArrayDeque<>(WINDOW_SIZE + 1);
    private final Deque<Double> rawOffsetSamples = new ArrayDeque<>(WINDOW_SIZE + 1);

    private int upwardStreak;
    private int downwardStreak;
    private int regimeResetCount;
    private double streakBaselineMinRttMs;
    private double minRttMs;
    private double medianRttMs;
    private double upperRawOffset;
    private double clockOffsetTicks;

    public synchronized void reset() {
        rttSamples.clear();
        rawOffsetSamples.clear();
        upwardStreak = 0;
        downwardStreak = 0;
        regimeResetCount = 0;
        streakBaselineMinRttMs = 0.0;
        minRttMs = 0.0;
        medianRttMs = 0.0;
        upperRawOffset = 0.0;
        clockOffsetTicks = 0.0;
    }

    public synchronized void onPong(long clientSendNanos, long clientRxNanos, long serverTick) {
        double rttMs = Math.max(0.0, (clientRxNanos - clientSendNanos) / 1_000_000.0);
        double rawOffset = (serverTick + 1.0) - (clientRxNanos / NANOS_PER_TICK);

        if (rttSamples.size() >= REGIME_MIN_SAMPLES) {
            double baselineMin = (upwardStreak == 0 && downwardStreak == 0)
                    ? minRttMs
                    : streakBaselineMinRttMs;
            if (rttMs > baselineMin + UPWARD_SHIFT_THRESHOLD_MS) {
                if (upwardStreak == 0) {
                    streakBaselineMinRttMs = minRttMs;
                }
                upwardStreak++;
                downwardStreak = 0;
            } else if (rttMs < baselineMin - DOWNWARD_SHIFT_THRESHOLD_MS) {
                if (downwardStreak == 0) {
                    streakBaselineMinRttMs = minRttMs;
                }
                downwardStreak++;
                upwardStreak = 0;
            } else {
                upwardStreak = 0;
                downwardStreak = 0;
            }
            if (upwardStreak >= UPWARD_SHIFT_STREAK || downwardStreak >= DOWNWARD_SHIFT_STREAK) {
                rttSamples.clear();
                rawOffsetSamples.clear();
                upwardStreak = 0;
                downwardStreak = 0;
                regimeResetCount++;
            }
        }

        rttSamples.addLast(rttMs);
        while (rttSamples.size() > WINDOW_SIZE) {
            rttSamples.removeFirst();
        }
        rawOffsetSamples.addLast(rawOffset);
        while (rawOffsetSamples.size() > WINDOW_SIZE) {
            rawOffsetSamples.removeFirst();
        }

        double[] sortedRtt = toSortedArray(rttSamples);
        this.minRttMs = sortedRtt[0];
        this.medianRttMs = sortedRtt[sortedRtt.length / 2];

        double[] sortedOffsets = toSortedArray(rawOffsetSamples);
        this.upperRawOffset = sortedOffsets.length < 2
                ? sortedOffsets[sortedOffsets.length - 1]
                : sortedOffsets[sortedOffsets.length - 2];

        double oneWayTicks = (this.minRttMs * 0.5) / 50.0;
        this.clockOffsetTicks = this.upperRawOffset + oneWayTicks;
    }

    public synchronized long estimatedServerTick(long nowMonoNanos) {
        if (rawOffsetSamples.isEmpty()) {
            return 0L;
        }
        double ticks = (nowMonoNanos / NANOS_PER_TICK) + clockOffsetTicks;
        return Math.max(0L, (long) Math.floor(ticks));
    }

    public synchronized long predictedArrivalServerTick(long nowMonoNanos) {
        if (rawOffsetSamples.isEmpty()) {
            return 0L;
        }
        double ticks = (nowMonoNanos / NANOS_PER_TICK)
                + upperRawOffset
                + (minRttMs / 50.0)
                + ARRIVAL_BOUNDARY_LEAD_TICKS;
        return Math.max(0L, (long) Math.floor(ticks));
    }

    public synchronized boolean hasSamples() {
        return !rawOffsetSamples.isEmpty();
    }

    public synchronized int sampleCount() {
        return rawOffsetSamples.size();
    }

    public synchronized double minRttMs() {
        return minRttMs;
    }

    public synchronized double medianRttMs() {
        return medianRttMs;
    }

    public synchronized double upperRawOffset() {
        return upperRawOffset;
    }

    public synchronized double clockOffsetTicks() {
        return clockOffsetTicks;
    }

    public synchronized int regimeResetCount() {
        return regimeResetCount;
    }

    private static double[] toSortedArray(Deque<Double> q) {
        double[] arr = new double[q.size()];
        int i = 0;
        for (Double v : q) {
            arr[i++] = v;
        }
        Arrays.sort(arr);
        return arr;
    }
}
