package com.ycom.core;

public class TimeManager {
    private static double difficultyTimeScale = Config.BASE_TIME_SCALE;
    private static double boostWorldRate = 0.0;
    private static double audioRate = Config.BASE_TIME_SCALE;
    private static double elapsedTime = 0.0;
    private static int startSpeedSeconds;
    private static boolean endlessScaling = false;
    private static Config.Difficulty difficulty = Config.DEFAULT_DIFFICULTY;

    public static void init() {
        reset();
    }

    public static void update(double dt) {
        elapsedTime += dt;

        difficultyTimeScale = DifficultyCurve.timeScale(difficulty, endlessScaling, elapsedTime + startSpeedSeconds);

        if (!isBoostActive()) {
            audioRate = clamp(difficultyTimeScale, 0.1, Config.MAX_BGM_RATE);
        }
    }

    public static double getFixedDt() {
        return Config.FIXED_TIMESTEP_SECONDS;
    }

    public static double getWorldRate() {
        if (boostWorldRate <= 0.0) {
            return difficultyTimeScale;
        }
        if (difficultyTimeScale <= Config.MAX_TIME_SCALE) {
            return boostWorldRate;
        }
        return Math.min(Config.ENDLESS_MAX_BOOST_WORLD_RATE,
                Math.max(boostWorldRate, difficultyTimeScale * Config.ENDLESS_BOOST_MULTIPLIER));
    }

    public static double getDifficultyTimeScale() {
        return difficultyTimeScale;
    }

    public static double getAudioRate() {
        return audioRate;
    }

    public static double getElapsedTime() {
        return elapsedTime;
    }

    public static double getScaledDeltaTime(double dt) {
        return dt * getWorldRate();
    }

    public static void activateBoost(double duration, double worldRate, double bgmRate) {
        if (duration <= 0.0) {
            return;
        }
        boostWorldRate = clamp(worldRate, 0.0, Config.BOOST_WORLD_RATE);
        if (difficultyTimeScale > Config.MAX_TIME_SCALE) {
            audioRate = clamp(Math.max(bgmRate, difficultyTimeScale), 0.1, Config.MAX_BGM_RATE);
        } else {
            audioRate = clamp(bgmRate, 0.0, Config.BOOST_BGM_RATE);
        }
    }

    public static void clearBoost() {
        boostWorldRate = 0.0;
        audioRate = clamp(difficultyTimeScale, 0.1, Config.MAX_BGM_RATE);
    }

    public static double getBoostRemaining() {
        return 0.0;
    }

    public static boolean isBoostActive() {
        return boostWorldRate > 0.0;
    }

    public static void reset() {
        reset(Config.DEFAULT_DIFFICULTY);
    }

    public static void reset(Config.Difficulty selectedDifficulty) {
        reset(selectedDifficulty, false, 0);
    }

    /** Starts further along the speed curve while the simulation clock starts at zero. */
    public static void reset(Config.Difficulty selectedDifficulty, int speedOffsetSeconds) {
        reset(selectedDifficulty, false, speedOffsetSeconds);
    }

    /** Resets time scaling with optional endless overtime progression. */
    public static void reset(Config.Difficulty selectedDifficulty, boolean endless, int speedOffsetSeconds) {
        difficulty = selectedDifficulty == null ? Config.DEFAULT_DIFFICULTY : selectedDifficulty;
        endlessScaling = endless;
        startSpeedSeconds = speedOffsetSeconds;
        difficultyTimeScale = DifficultyCurve.timeScale(difficulty, endlessScaling, startSpeedSeconds);
        boostWorldRate = 0.0;
        audioRate = clamp(difficultyTimeScale, 0.1, Config.MAX_BGM_RATE);
        elapsedTime = 0.0;
    }

    public static Config.Difficulty getDifficulty() {
        return difficulty;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
