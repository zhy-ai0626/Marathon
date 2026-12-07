package com.ycom.state;

/**
 * Outcome of a finished run, passed from PLAYING to GAMEOVER as the state
 * payload. Carries the run's three missions and the coin reward earned
 * from the completed ones so the game-over screen can show them.
 */
public record GameResult(
        int finalScore,
        boolean isWin,
        boolean newHighScore,
        java.util.List<com.ycom.system.mission.Mission> missions,
        int missionReward,
        com.ycom.core.GameMode mode,
        int distanceMeters,
        int survivalSeconds,
        boolean newDistanceRecord,
        boolean newTimeRecord,
        boolean aiDemo
) {
    public GameResult(int finalScore, boolean isWin, boolean newHighScore,
                      java.util.List<com.ycom.system.mission.Mission> missions,
                      int missionReward,
                      com.ycom.core.GameMode mode,
                      int distanceMeters,
                      int survivalSeconds,
                      boolean newDistanceRecord,
                      boolean newTimeRecord) {
        this(finalScore, isWin, newHighScore, missions, missionReward,
                mode, distanceMeters, survivalSeconds, newDistanceRecord, newTimeRecord, false);
    }

    public GameResult(int finalScore, boolean isWin, boolean newHighScore,
                      java.util.List<com.ycom.system.mission.Mission> missions,
                      int missionReward) {
        this(finalScore, isWin, newHighScore, missions, missionReward,
                com.ycom.core.GameMode.TARGET_RUN, 0, 0, false, false, false);
    }
}
