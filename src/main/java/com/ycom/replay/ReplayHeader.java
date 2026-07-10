package com.ycom.replay;

/**
 * Versioned metadata of one recorded run.
 * dailyDate and rulesVersion are null for non-daily runs.
 */
public record ReplayHeader(
        int formatVersion, String gameVersion, long seed, String mode, String difficulty,
        String theme, String skin, int tickRate, long startedAtEpochMs, int durationTicks,
        String dailyDate, String rulesVersion, boolean headStart,
        int startingCoins, int startingCapsules, int finalScore, int finalDistance) {}
