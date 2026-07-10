package com.ycom.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameModeTest {

    @Test
    void targetRunWinsExactlyAtWinScore() {
        assertFalse(GameMode.TARGET_RUN.winReached(Config.GAME_WIN_SCORE - 1));
        assertTrue(GameMode.TARGET_RUN.winReached(Config.GAME_WIN_SCORE));
        assertTrue(GameMode.TARGET_RUN.winReached(Config.GAME_WIN_SCORE + 500));
    }

    @Test
    void endlessNeverWins() {
        assertFalse(GameMode.ENDLESS.winReached(0));
        assertFalse(GameMode.ENDLESS.winReached(Config.GAME_WIN_SCORE));
        assertFalse(GameMode.ENDLESS.winReached(Integer.MAX_VALUE));
    }

    @Test
    void dailyNeverWins() {
        assertFalse(GameMode.DAILY.winReached(Config.GAME_WIN_SCORE));
        assertFalse(GameMode.DAILY.winReached(Integer.MAX_VALUE));
    }

    @Test
    void nextCyclesThroughAllModes() {
        assertEquals(GameMode.ENDLESS, GameMode.TARGET_RUN.next());
        assertEquals(GameMode.DAILY, GameMode.ENDLESS.next());
        assertEquals(GameMode.TARGET_RUN, GameMode.DAILY.next());
    }
}
