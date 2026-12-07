package com.ycom.ai;

import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.replay.ReplayPlayer;
import com.ycom.theme.TrackTheme;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AiGhostSimulatorTest {

    @Test
    void simulatesCompetentDeterministicGhostWithBitIdenticalReplayPlayback() {
        long seed = 92_001L;
        int limitTicks = 3_600; // 60 s cap

        long t0 = System.nanoTime();
        AiGhostSimulator.Result run1 = AiGhostSimulator.simulate(
                Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed, TrackTheme.CLASSIC_UKIYO_E, limitTicks);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;

        assertNotNull(run1.trace());
        assertNotNull(run1.replay());
        assertTrue(run1.ticksSimulated() > 0);
        assertEquals(run1.ticksSimulated(), run1.trace().length());
        assertTrue(run1.finalDistance() > 300,
                "Expected pure-Java AI to run well past 300 m, got " + run1.finalDistance() + " m");
        assertTrue(elapsedMs < 3_000,
                "Expected AI pre-simulation < 3000 ms, took " + elapsedMs + " ms");

        // Verify bit-for-bit ReplayPlayer parity.
        ReplayPlayer.Result playback = ReplayPlayer.simulate(run1.replay());
        assertEquals(run1.ticksSimulated(), playback.ticksSimulated());
        assertEquals(run1.finalScore(), playback.finalScore());
        assertEquals(run1.finalDistance(), playback.finalDistance());

        // Verify cross-run determinism on the same seed.
        AiGhostSimulator.Result run2 = AiGhostSimulator.simulate(
                Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed, TrackTheme.CLASSIC_UKIYO_E, limitTicks);
        assertEquals(run1.ticksSimulated(), run2.ticksSimulated());
        assertEquals(run1.finalScore(), run2.finalScore());
        assertEquals(run1.finalDistance(), run2.finalDistance());
    }
}
