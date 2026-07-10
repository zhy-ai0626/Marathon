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
}
