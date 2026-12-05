package com.ycom.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DifficultyCurveTest {

    @Test
    void timeScaleStartsAtInitialForEachDifficulty() {
        for (Config.Difficulty d : Config.Difficulty.values()) {
            assertEquals(d.initialTimeScale, DifficultyCurve.timeScale(d, 0.0), 1e-9);
        }
    }

    @Test
    void timeScaleIsMonotonicNonDecreasing() {
        Config.Difficulty d = Config.Difficulty.MEDIUM;
        double prev = DifficultyCurve.timeScale(d, 0.0);
        for (double t = 1.0; t <= 600.0; t += 1.0) {
            double cur = DifficultyCurve.timeScale(d, t);
            assertTrue(cur >= prev, "timeScale must not decrease at t=" + t);
            prev = cur;
        }
    }

    @Test
    void timeScaleClampsAtMax() {
        for (Config.Difficulty d : Config.Difficulty.values()) {
            assertEquals(Config.MAX_TIME_SCALE, DifficultyCurve.timeScale(d, 1e6), 1e-9);
        }
    }

    @Test
    void timeScaleStaysWithinOneLegacyStepOfOldCurve() {
        Config.Difficulty d = Config.Difficulty.MEDIUM;
        for (double t = 0.0; t <= 300.0; t += 0.5) {
            double stepCount = Math.floor(t / Config.TIME_SCALE_STEP_INTERVAL);
            double legacy = Math.min(Config.MAX_TIME_SCALE,
                    d.initialTimeScale + stepCount * Config.TIME_SCALE_STEP_AMOUNT);
            double continuous = DifficultyCurve.timeScale(d, t);
            assertTrue(Math.abs(continuous - legacy) <= Config.TIME_SCALE_STEP_AMOUNT + 1e-9,
                    "continuous curve should stay within one step of legacy at t=" + t);
        }
    }

    @Test
    void nullDifficultyFallsBackToDefault() {
        assertEquals(DifficultyCurve.timeScale(Config.DEFAULT_DIFFICULTY, 10.0),
                DifficultyCurve.timeScale(null, 10.0), 1e-9);
        assertEquals(DifficultyCurve.dangerBudget(Config.DEFAULT_DIFFICULTY, 10.0),
                DifficultyCurve.dangerBudget(null, 10.0), 1e-9);
    }

    @Test
    void dangerBudgetBasePerDifficultyAndOrdering() {
        double easy = DifficultyCurve.dangerBudget(Config.Difficulty.EASY, 0.0);
        double medium = DifficultyCurve.dangerBudget(Config.Difficulty.MEDIUM, 0.0);
        double hard = DifficultyCurve.dangerBudget(Config.Difficulty.HARD, 0.0);
        assertEquals(0.35, easy, 1e-9);
        assertEquals(0.50, medium, 1e-9);
        assertEquals(0.65, hard, 1e-9);
        assertTrue(easy < medium && medium < hard);
    }

    @Test
    void dangerBudgetGrowsThenCaps() {
        Config.Difficulty d = Config.Difficulty.MEDIUM;
        double atStart = DifficultyCurve.dangerBudget(d, 0.0);
        double atHalf = DifficultyCurve.dangerBudget(d, DifficultyCurve.BUDGET_GROWTH_SECONDS / 2.0);
        double atFull = DifficultyCurve.dangerBudget(d, DifficultyCurve.BUDGET_GROWTH_SECONDS);
        double atLate = DifficultyCurve.dangerBudget(d, DifficultyCurve.BUDGET_GROWTH_SECONDS * 10.0);
        assertTrue(atHalf > atStart);
        assertEquals(atStart + DifficultyCurve.BUDGET_GROWTH_AMOUNT, atFull, 1e-9);
        assertEquals(atFull, atLate, 1e-9);
    }

    @Test
    void endlessTimeScaleExceedsStandardCapMonotonicallyAndCapsAtEndlessMax() {
        for (Config.Difficulty d : Config.Difficulty.values()) {
            double prev = DifficultyCurve.timeScale(d, true, 0.0);
            assertEquals(DifficultyCurve.timeScale(d, 0.0), prev, 1e-9);
            for (double t = 5.0; t <= 1200.0; t += 5.0) {
                double cur = DifficultyCurve.timeScale(d, true, t);
                assertTrue(cur >= prev, "endless timeScale must not decrease at t=" + t);
                prev = cur;
            }
            assertTrue(prev > Config.MAX_TIME_SCALE, "endless must exceed standard cap for " + d);
            assertTrue(prev <= Config.ENDLESS_MAX_TIME_SCALE + 1e-9);
            assertEquals(Config.ENDLESS_MAX_TIME_SCALE, DifficultyCurve.timeScale(d, true, 1e6), 1e-9);
        }
    }

    @Test
    void endlessDangerBudgetContinuesGrowingPast120Seconds() {
        Config.Difficulty d = Config.Difficulty.MEDIUM;
        double atStandardCap = DifficultyCurve.dangerBudget(d, true, DifficultyCurve.BUDGET_GROWTH_SECONDS);
        assertEquals(DifficultyCurve.dangerBudget(d, DifficultyCurve.BUDGET_GROWTH_SECONDS), atStandardCap, 1e-9);
        double at300s = DifficultyCurve.dangerBudget(d, true, 300.0);
        double at600s = DifficultyCurve.dangerBudget(d, true, 600.0);
        assertTrue(at300s > atStandardCap);
        assertTrue(at600s > at300s);
        assertTrue(DifficultyCurve.dangerBudget(d, true, 1e6) <= Config.ENDLESS_MAX_DANGER_BUDGET + 1e-9);
    }

    @Test
    void effectiveDifficultyAndFillerScalingFollowEndlessRules() {
        assertEquals(Config.Difficulty.EASY, DifficultyCurve.effectiveDifficulty(Config.Difficulty.EASY, false, 300.0));
        assertEquals(Config.Difficulty.MEDIUM, DifficultyCurve.effectiveDifficulty(Config.Difficulty.EASY, true, 120.0));
        assertEquals(Config.Difficulty.HARD, DifficultyCurve.effectiveDifficulty(Config.Difficulty.EASY, true, 240.0));
        assertEquals(Config.Difficulty.HARD, DifficultyCurve.effectiveDifficulty(Config.Difficulty.MEDIUM, true, 180.0));

        assertEquals(Config.FILLER_CHUNKS_PER_SCENE_BLOCK, DifficultyCurve.fillerChunksBetweenScenes(false, 600.0));
        assertEquals(Config.FILLER_CHUNKS_PER_SCENE_BLOCK, DifficultyCurve.fillerChunksBetweenScenes(true, 0.0));
        assertEquals(Config.ENDLESS_MIN_FILLER_CHUNKS, DifficultyCurve.fillerChunksBetweenScenes(true, 600.0));

        assertEquals(1, DifficultyCurve.endlessTier(0.0));
        assertEquals(2, DifficultyCurve.endlessTier(60.0));
        assertEquals(3, DifficultyCurve.endlessTier(120.0));
    }
}
