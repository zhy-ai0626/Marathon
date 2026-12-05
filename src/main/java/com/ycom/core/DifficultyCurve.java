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
        return timeScale(difficulty, false, elapsedSeconds);
    }

    /**
     * World-speed ramp with optional endless-mode overtime scaling beyond
     * {@link Config#MAX_TIME_SCALE}.
     */
    public static double timeScale(Config.Difficulty difficulty, boolean endless, double elapsedSeconds) {
        Config.Difficulty d = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        double t = Math.max(0.0, elapsedSeconds);
        double raw = d.initialTimeScale
                + (t / Config.TIME_SCALE_STEP_INTERVAL) * Config.TIME_SCALE_STEP_AMOUNT;
        if (!endless || raw <= Config.MAX_TIME_SCALE) {
            return clamp(raw, d.initialTimeScale, Config.MAX_TIME_SCALE);
        }
        double tCap = Math.max(0.0,
                (Config.MAX_TIME_SCALE - d.initialTimeScale) / Config.TIME_SCALE_STEP_AMOUNT * Config.TIME_SCALE_STEP_INTERVAL);
        double overtime = Math.max(0.0, t - tCap);
        double endlessRaw = Config.MAX_TIME_SCALE
                + Config.ENDLESS_OVERTIME_SCALE * Math.log1p(overtime / Config.ENDLESS_OVERTIME_HALF_LIFE_SECONDS);
        return clamp(endlessRaw, d.initialTimeScale, Config.ENDLESS_MAX_TIME_SCALE);
    }

    /**
     * How much chunk danger generation may spend right now. Starts at a
     * difficulty-dependent base and grows linearly for the first
     * {@link #BUDGET_GROWTH_SECONDS} of the run.
     */
    public static double dangerBudget(Config.Difficulty difficulty, double elapsedSeconds) {
        return dangerBudget(difficulty, false, elapsedSeconds);
    }

    /**
     * Danger budget with optional endless-mode overtime growth past
     * {@link #BUDGET_GROWTH_SECONDS}.
     */
    public static double dangerBudget(Config.Difficulty difficulty, boolean endless, double elapsedSeconds) {
        Config.Difficulty d = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        double t = Math.max(0.0, elapsedSeconds);
        double growth = Math.min(1.0, t / BUDGET_GROWTH_SECONDS) * BUDGET_GROWTH_AMOUNT;
        double base = baseBudget(d) + growth;
        if (!endless || t <= BUDGET_GROWTH_SECONDS) {
            return base;
        }
        double overtime = t - BUDGET_GROWTH_SECONDS;
        double extra = Config.ENDLESS_OVERTIME_BUDGET_SCALE
                * Math.log1p(overtime / Config.ENDLESS_OVERTIME_BUDGET_HALF_LIFE_SECONDS);
        return Math.min(Config.ENDLESS_MAX_DANGER_BUDGET, base + extra);
    }

    /**
     * Escalates the chunk/scene unlock difficulty tier in endless mode as
     * survival time grows.
     */
    public static Config.Difficulty effectiveDifficulty(Config.Difficulty difficulty, boolean endless, double elapsedSeconds) {
        Config.Difficulty d = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        if (!endless) {
            return d;
        }
        double t = Math.max(0.0, elapsedSeconds);
        return switch (d) {
            case EASY -> t >= 240.0 ? Config.Difficulty.HARD
                    : (t >= 120.0 ? Config.Difficulty.MEDIUM : Config.Difficulty.EASY);
            case MEDIUM -> t >= 180.0 ? Config.Difficulty.HARD : Config.Difficulty.MEDIUM;
            case HARD -> Config.Difficulty.HARD;
        };
    }

    /** Number of filler chunks placed between complex scene blocks. */
    public static int fillerChunksBetweenScenes(boolean endless, double elapsedSeconds) {
        if (!endless) {
            return Config.FILLER_CHUNKS_PER_SCENE_BLOCK;
        }
        int reduction = (int) (Math.max(0.0, elapsedSeconds) / Config.ENDLESS_TIER_INTERVAL_SECONDS);
        return Math.max(Config.ENDLESS_MIN_FILLER_CHUNKS, Config.FILLER_CHUNKS_PER_SCENE_BLOCK - reduction);
    }

    /** 1-based endless intensity tier, advancing every {@link Config#ENDLESS_TIER_INTERVAL_SECONDS}. */
    public static int endlessTier(double elapsedSeconds) {
        return 1 + (int) (Math.max(0.0, elapsedSeconds) / Config.ENDLESS_TIER_INTERVAL_SECONDS);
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
