package com.ycom.system;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RunDirectorTest {

    @Test
    void warmupCoversTheFirstTwelveSeconds() {
        assertEquals(RunDirector.Chapter.WARMUP, RunDirector.chapterAt(0.0));
        assertEquals(RunDirector.Chapter.WARMUP,
                RunDirector.chapterAt(RunDirector.WARMUP_SECONDS - 0.001));
    }

    @Test
    void chapterBoundariesFollowRhythmPursuitSprint() {
        double w = RunDirector.WARMUP_SECONDS;
        assertEquals(RunDirector.Chapter.RHYTHM, RunDirector.chapterAt(w));
        assertEquals(RunDirector.Chapter.RHYTHM,
                RunDirector.chapterAt(w + RunDirector.RHYTHM_SECONDS - 0.001));
        assertEquals(RunDirector.Chapter.PURSUIT,
                RunDirector.chapterAt(w + RunDirector.RHYTHM_SECONDS));
        assertEquals(RunDirector.Chapter.PURSUIT,
                RunDirector.chapterAt(w + RunDirector.RHYTHM_SECONDS
                        + RunDirector.PURSUIT_SECONDS - 0.001));
        assertEquals(RunDirector.Chapter.SPRINT,
                RunDirector.chapterAt(w + RunDirector.RHYTHM_SECONDS
                        + RunDirector.PURSUIT_SECONDS));
        assertEquals(RunDirector.Chapter.SPRINT,
                RunDirector.chapterAt(w + RunDirector.CYCLE_SECONDS - 0.001));
    }

    @Test
    void cycleRepeatsAfterSprintWithoutReturningToWarmup() {
        double w = RunDirector.WARMUP_SECONDS;
        assertEquals(RunDirector.Chapter.RHYTHM,
                RunDirector.chapterAt(w + RunDirector.CYCLE_SECONDS));
        for (int k = 0; k < 5; k++) {
            double offset = w + k * RunDirector.CYCLE_SECONDS;
            assertEquals(RunDirector.chapterAt(w + 1.0),
                    RunDirector.chapterAt(offset + 1.0), "cycle " + k);
            assertEquals(RunDirector.chapterAt(w + RunDirector.RHYTHM_SECONDS + 1.0),
                    RunDirector.chapterAt(offset + RunDirector.RHYTHM_SECONDS + 1.0),
                    "cycle " + k);
        }
    }

    @Test
    void labelsAreNonEmptyAndDistinct() {
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (RunDirector.Chapter c : RunDirector.Chapter.values()) {
            assertTrue(c.label != null && !c.label.isBlank());
            labels.add(c.label);
        }
        assertEquals(RunDirector.Chapter.values().length, labels.size());
    }

    @Test
    void dangerMultipliersBreatheAroundOne() {
        assertTrue(RunDirector.Chapter.WARMUP.dangerMultiplier
                < RunDirector.Chapter.RHYTHM.dangerMultiplier);
        assertTrue(RunDirector.Chapter.RHYTHM.dangerMultiplier
                < RunDirector.Chapter.PURSUIT.dangerMultiplier);
        assertTrue(RunDirector.Chapter.PURSUIT.dangerMultiplier
                < RunDirector.Chapter.SPRINT.dangerMultiplier);
        assertEquals(1.0, RunDirector.Chapter.PURSUIT.dangerMultiplier, 1e-9);
    }
}
