package com.ycom.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class FrameMetricsTest {

    private static long ms(long millis) {
        return millis * 1_000_000L;
    }

    @Test
    void percentilesOverFullWindow() {
        FrameMetrics metrics = new FrameMetrics(100, ms(1000));
        for (long i = 1; i <= 100; i++) {
            metrics.record(ms(i));
        }
        FrameMetrics.Summary summary = metrics.summarize();
        assertEquals(50.0, summary.p50Millis(), 1e-9);
        assertEquals(95.0, summary.p95Millis(), 1e-9);
        assertEquals(99.0, summary.p99Millis(), 1e-9);
    }

    @Test
    void ringBufferKeepsOnlyMostRecentSamples() {
        FrameMetrics metrics = new FrameMetrics(4, ms(1000));
        for (long i = 1; i <= 8; i++) {
            metrics.record(ms(i));
        }
        FrameMetrics.Summary summary = metrics.summarize();
        // Window is {5,6,7,8} ms after wrapping.
        assertEquals(6.0, summary.p50Millis(), 1e-9);
        assertEquals(8.0, summary.p99Millis(), 1e-9);
        assertEquals(8, metrics.sampleCount());
    }

    @Test
    void overBudgetCountsStrictlyAboveBudget() {
        FrameMetrics metrics = new FrameMetrics(8, ms(10));
        metrics.record(ms(9));
        metrics.record(ms(10));
        metrics.record(ms(11));
        metrics.record(ms(25));
        assertEquals(2, metrics.overBudgetCount());
    }

    @Test
    void publishedStaysEmptyUntilSummarize() {
        FrameMetrics metrics = new FrameMetrics(8, ms(10));
        metrics.record(ms(5));
        assertSame(FrameMetrics.Summary.EMPTY, metrics.published());
        metrics.summarize();
        assertEquals(5.0, metrics.published().p50Millis(), 1e-9);
    }
}
