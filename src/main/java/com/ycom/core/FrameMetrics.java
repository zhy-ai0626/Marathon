package com.ycom.core;

import java.util.Arrays;

/**
 * Fixed-capacity ring buffer of frame or tick durations for a single loop.
 * {@link #record(long)} and {@link #summarize()} must be called only by the
 * thread that owns the loop; other threads read the immutable {@link Summary}
 * last published via {@link #published()}, so the mutable buffer never
 * crosses a thread boundary.
 */
public final class FrameMetrics {

    /** Immutable cross-thread view of the recorded window. */
    public record Summary(double p50Millis, double p95Millis, double p99Millis,
                          long overBudgetCount, long sampleCount) {
        public static final Summary EMPTY = new Summary(0.0, 0.0, 0.0, 0L, 0L);
    }

    private final long[] sampleNanos;
    private final long budgetNanos;
    private int size = 0;
    private int next = 0;
    private long overBudgetCount = 0;
    private long sampleCount = 0;
    private volatile Summary published = Summary.EMPTY;

    /**
     * @param capacity    how many recent samples the percentile window keeps
     * @param budgetNanos duration above which a sample counts as over budget;
     *                    {@code 0} disables over-budget counting
     */
    public FrameMetrics(int capacity, long budgetNanos) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive: " + capacity);
        }
        this.sampleNanos = new long[capacity];
        this.budgetNanos = budgetNanos;
    }

    public void record(long durationNanos) {
        sampleNanos[next] = durationNanos;
        next = (next + 1) % sampleNanos.length;
        size = Math.min(size + 1, sampleNanos.length);
        sampleCount++;
        if (budgetNanos > 0 && durationNanos > budgetNanos) {
            overBudgetCount++;
        }
    }

    /** Recomputes percentiles over the current window and publishes them. */
    public Summary summarize() {
        Summary summary;
        if (size == 0) {
            summary = new Summary(0.0, 0.0, 0.0, overBudgetCount, sampleCount);
        } else {
            long[] sorted = Arrays.copyOf(sampleNanos, size);
            Arrays.sort(sorted);
            summary = new Summary(
                    percentileMillis(sorted, 50.0),
                    percentileMillis(sorted, 95.0),
                    percentileMillis(sorted, 99.0),
                    overBudgetCount, sampleCount);
        }
        published = summary;
        return summary;
    }

    /** The summary last published by the owning thread; safe from any thread. */
    public Summary published() {
        return published;
    }

    /** Total samples that exceeded the budget (owning thread only). */
    public long overBudgetCount() {
        return overBudgetCount;
    }

    /** Total samples ever recorded (owning thread only). */
    public long sampleCount() {
        return sampleCount;
    }

    private static double percentileMillis(long[] sorted, double percentile) {
        int index = (int) Math.ceil(percentile / 100.0 * sorted.length) - 1;
        index = Math.max(0, Math.min(sorted.length - 1, index));
        return sorted[index] / 1_000_000.0;
    }
}
