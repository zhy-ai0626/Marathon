package com.ycom.state;

/**
 * Outcome of a finished run, passed from PLAYING to GAMEOVER as the state
 * payload. Carries the run's three missions and the coin reward earned
 * from the completed ones so the game-over screen can show them.
 */
public record GameResult(int finalScore, boolean isWin, boolean newHighScore,
                         java.util.List<com.ycom.system.mission.Mission> missions,
                         int missionReward) {}
