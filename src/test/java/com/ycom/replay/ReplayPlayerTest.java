package com.ycom.replay;

import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.system.GameSession;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayPlayerTest {

    private static Replay replay(long seed, int durationTicks) {
        ReplayHeader header = new ReplayHeader(
                ReplayCodec.FORMAT_VERSION, ReplayCodec.GAME_VERSION, seed, "ENDLESS", "MEDIUM",
                "CLASSIC_UKIYO_E", "DEFAULT", 60, 1783699200000L, durationTicks,
                null, null, false, 0, 0, 0, 0);
        return new Replay(header, List.of(
                new Replay.Event(30, Replay.Action.JUMP),
                new Replay.Event(90, Replay.Action.MOVE_LEFT),
                new Replay.Event(150, Replay.Action.MOVE_RIGHT),
                new Replay.Event(210, Replay.Action.SLIDE)));
    }

    @Test
    void simulateIsDeterministic() {
        Replay replay = replay(20260710L, 600);

        ReplayPlayer.Result first = ReplayPlayer.simulate(replay);
        ReplayPlayer.Result second = ReplayPlayer.simulate(replay);

        assertEquals(first.finalScore(), second.finalScore());
        assertEquals(first.finalDistance(), second.finalDistance());
        assertEquals(first.ticksSimulated(), second.ticksSimulated());
        assertEquals(first.trace().length(), second.trace().length());
        for (int t = 0; t < first.trace().length(); t++) {
            assertEquals(first.trace().at(t), second.trace().at(t), "sample at tick " + t);
        }
    }

    @Test
    void simulateNeverExceedsDurationTicks() {
        ReplayPlayer.Result result = ReplayPlayer.simulate(replay(7L, 120));

        assertTrue(result.ticksSimulated() <= 120);
        assertEquals(result.ticksSimulated(), result.trace().length());
        assertNull(result.trace().at(result.ticksSimulated()));
    }

    @Test
    void nonPositiveDurationSimulatesNothing() {
        ReplayPlayer.Result result = ReplayPlayer.simulate(replay(7L, -5));

        assertEquals(0, result.ticksSimulated());
        assertEquals(0, result.trace().length());
    }

    @Test
    void replaySettledByFatalCollisionIncludesTheWholeTick() {
        long seed = 20260710L;
        var recorder = new ReplayRecorder(seed, "ENDLESS", "MEDIUM", "CLASSIC_UKIYO_E", "DEFAULT",
                null, null, false, 0, 0);
        var finished = new AtomicReference<Replay>();
        GameSession[] live = new GameSession[1];
        live[0] = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed,
                0, 0, false, () -> finished.set(recorder.finish(
                        live[0].ticks(), live[0].score(), live[0].distanceMeters())), true);
        var input = new ScriptedInput(List.of());
        for (int tick = 0; tick < 1000 && finished.get() == null; tick++) {
            input.tick(tick);
            recorder.sample(input, tick);
            live[0].update(Config.FIXED_TIMESTEP_SECONDS, input);
        }

        Replay replay = finished.get();
        assertNotNull(replay);
        assertEquals(live[0].ticks(), replay.header().durationTicks());
        assertEquals(live[0].score(), replay.header().finalScore());
        ReplayPlayer.Result result = ReplayPlayer.simulate(replay);
        assertEquals(replay.header().durationTicks(), result.ticksSimulated());
        assertEquals(replay.header().finalScore(), result.finalScore());
        assertEquals(replay.header().finalDistance(), result.finalDistance());
    }

    @Test
    void traceCacheReusesEquivalentReplaysAndRefreshesForOtherRuns() {
        var player = new ReplayPlayer();
        GhostTrace first = player.traceFor(replay(7L, 120));
        assertSame(first, player.traceFor(replay(7L, 120)));

        GhostTrace other = player.traceFor(replay(7L, 60));
        assertNotSame(first, other);
        assertSame(other, player.traceFor(replay(7L, 60)));
    }
}
