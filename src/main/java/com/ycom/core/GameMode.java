package com.ycom.core;

/**
 * How a run ends. TARGET_RUN keeps the classic win condition at
 * {@link Config#GAME_WIN_SCORE}; ENDLESS never wins — the run lasts until
 * the player dies, chasing high score only.
 */
public enum GameMode {
    TARGET_RUN("目标赛"),
    ENDLESS("无尽模式"),
    /** Seeded run on the shared UTC daily course; scores go to the daily board. */
    DAILY("每日挑战");

    public final String label;

    GameMode(String label) {
        this.label = label;
    }

    public boolean winReached(int score) {
        return this == TARGET_RUN && score >= Config.GAME_WIN_SCORE;
    }

    public GameMode next() {
        GameMode[] values = values();
        return values[(ordinal() + 1) % values.length];
    }
}
