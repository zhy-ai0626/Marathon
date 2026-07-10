package com.ycom.core;

/**
 * Continuous difficulty progression for a run, replacing the old discrete
 * step function. Two outputs: the world time-scale ramp (speed) and the
 * "danger budget" — how much obstacle density generation may spend at a
 * given moment. Pure functions of (difficulty, elapsed seconds), so replays
 * and tests stay deterministic.
 */
public final class DifficultyCurve {

    /** Seconds until the danger budget growth is fully paid out. */
    public static final double BUDGET_GROWTH_SECONDS = 120.0;
    /** Extra budget gained over {@link #BUDGET_GROWTH_SECONDS}. */
    public static final double BUDGET_GROWTH_AMOUNT = 0.45;

    private DifficultyCurve() {
    }

    /**
     * Continuous world-speed ramp: linear interpolation of the legacy
     * step function (initial + steps × amount, clamped), so speed rises
     * smoothly instead of jumping every interval.
     */
    public static double timeScale(Config.Difficulty difficulty, double elapsedSeconds) {
        Config.Difficulty d = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        double t = Math.max(0.0, elapsedSeconds);
        double raw = d.initialTimeScale
                + (t / Config.TIME_SCALE_STEP_INTERVAL) * Config.TIME_SCALE_STEP_AMOUNT;
        return clamp(raw, d.initialTimeScale, Config.MAX_TIME_SCALE);
    }

    /**
     * How much chunk danger generation may spend right now. Starts at a
     * difficulty-dependent base and grows linearly for the first
     * {@link #BUDGET_GROWTH_SECONDS} of the run.
     */
    public static double dangerBudget(Config.Difficulty difficulty, double elapsedSeconds) {
        Config.Difficulty d = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        double t = Math.max(0.0, elapsedSeconds);
        double growth = Math.min(1.0, t / BUDGET_GROWTH_SECONDS) * BUDGET_GROWTH_AMOUNT;
        return baseBudget(d) + growth;
    }

    private static double baseBudget(Config.Difficulty d) {
        return switch (d) {
            case EASY -> 0.35;
            case MEDIUM -> 0.50;
            case HARD -> 0.65;
        };
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
