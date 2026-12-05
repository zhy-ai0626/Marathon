package com.ycom.replay;

import com.ycom.core.Config;
import com.ycom.core.DailySeed;
import com.ycom.core.GameMode;
import com.ycom.system.GameSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
                null, GameMode.ENDLESS_RULES_VERSION, false, 0, 0);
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

    @Test
    void legacyEndlessReplayReproducesExactOriginalScoreAndDistance() {
        long seed = 20260710L;
        List<Replay.Event> events = List.of(
                new Replay.Event(60, Replay.Action.MOVE_LEFT),
                new Replay.Event(180, Replay.Action.JUMP),
                new Replay.Event(300, Replay.Action.MOVE_RIGHT),
                new Replay.Event(420, Replay.Action.SLIDE));

        var legacyRecorder = new ReplayRecorder(seed, GameMode.ENDLESS.name(), Config.Difficulty.MEDIUM.name(),
                "CLASSIC_UKIYO_E", "classic", null, null, false, 0, 0);
        var legacyFinished = new AtomicReference<Replay>();
        GameSession[] legacySession = new GameSession[1];
        legacySession[0] = GameSession.forReplay(Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed,
                0, 0, false, false, () -> legacyFinished.set(legacyRecorder.finish(
                        legacySession[0].ticks(), legacySession[0].score(), legacySession[0].distanceMeters())));
        var legacyInput = new ScriptedInput(events);
        for (int t = 0; t < 3600 && legacyFinished.get() == null; t++) {
            legacyInput.tick(t);
            legacyRecorder.sample(legacyInput, t);
            legacySession[0].update(Config.FIXED_TIMESTEP_SECONDS, legacyInput);
        }
        Replay legacyReplay = legacyFinished.get() != null
                ? legacyFinished.get()
                : legacyRecorder.finish(legacySession[0].ticks(), legacySession[0].score(), legacySession[0].distanceMeters());

        Replay parsedLegacy = ReplayCodec.fromJson(ReplayCodec.toJson(legacyReplay));
        assertNotNull(parsedLegacy);
        ReplayPlayer.Result legacyPlayback = ReplayPlayer.simulate(parsedLegacy);
        assertEquals(legacyReplay.header().durationTicks(), legacyPlayback.ticksSimulated());
        assertEquals(legacyReplay.header().finalScore(), legacyPlayback.finalScore());
        assertEquals(legacyReplay.header().finalDistance(), legacyPlayback.finalDistance());

        // Same seed & inputs under endless-v2 uses v2 rules and also replays identically.
        var v2Recorder = new ReplayRecorder(seed, GameMode.ENDLESS.name(), Config.Difficulty.MEDIUM.name(),
                "CLASSIC_UKIYO_E", "classic", null, GameMode.ENDLESS_RULES_VERSION, false, 0, 0);
        var v2Finished = new AtomicReference<Replay>();
        GameSession[] v2Session = new GameSession[1];
        v2Session[0] = GameSession.forReplay(Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed,
                0, 0, false, true, () -> v2Finished.set(v2Recorder.finish(
                        v2Session[0].ticks(), v2Session[0].score(), v2Session[0].distanceMeters())));
        var v2Input = new ScriptedInput(events);
        for (int t = 0; t < 3600 && v2Finished.get() == null; t++) {
            v2Input.tick(t);
            v2Recorder.sample(v2Input, t);
            v2Session[0].update(Config.FIXED_TIMESTEP_SECONDS, v2Input);
        }
        Replay v2Replay = v2Finished.get() != null
                ? v2Finished.get()
                : v2Recorder.finish(v2Session[0].ticks(), v2Session[0].score(), v2Session[0].distanceMeters());
        ReplayPlayer.Result v2Playback = ReplayPlayer.simulate(v2Replay);
        assertEquals(v2Replay.header().durationTicks(), v2Playback.ticksSimulated());
        assertEquals(v2Replay.header().finalScore(), v2Playback.finalScore());
        assertEquals(v2Replay.header().finalDistance(), v2Playback.finalDistance());
    }

    @Test
    void targetRunAndDailyReplaysReproduceExactly() {
        long targetSeed = 12345L;
        var targetRecorder = new ReplayRecorder(targetSeed, GameMode.TARGET_RUN.name(),
                Config.Difficulty.MEDIUM.name(), "CLASSIC_UKIYO_E", "classic",
                null, null, false, 0, 0);
        var targetDied = new AtomicBoolean(false);
        GameSession targetSession = new GameSession(Config.Difficulty.MEDIUM, GameMode.TARGET_RUN, targetSeed,
                0, 0, false, () -> targetDied.set(true), true);
        targetSession.player().setReviveInvincible(true);
        var targetInput = new ScriptedInput(List.of());
        for (int t = 0; t < 36000 && !targetDied.get() && !targetSession.isWinReached(); t++) {
            targetInput.tick(t);
            targetRecorder.sample(targetInput, t);
            targetSession.update(Config.FIXED_TIMESTEP_SECONDS, targetInput);
        }
        assertTrue(targetSession.isWinReached(), "target run should still win at GAME_WIN_SCORE");
        assertTrue(targetSession.score() >= Config.GAME_WIN_SCORE);

        var challenge = DailySeed.challengeFor(DailySeed.todayUtc());
        var dailyRecorder = new ReplayRecorder(challenge.seed(), GameMode.DAILY.name(),
                Config.Difficulty.MEDIUM.name(), "CLASSIC_UKIYO_E", "classic",
                challenge.date().toString(), challenge.rulesVersion(), false, 0, 0);
        var dailyFinished = new AtomicReference<Replay>();
        GameSession[] dailySession = new GameSession[1];
        dailySession[0] = new GameSession(Config.Difficulty.MEDIUM, GameMode.DAILY, challenge.seed(),
                0, 0, false, () -> dailyFinished.set(dailyRecorder.finish(
                        dailySession[0].ticks(), dailySession[0].score(), dailySession[0].distanceMeters())), true);
        var dailyInput = new ScriptedInput(List.of(new Replay.Event(30, Replay.Action.MOVE_RIGHT)));
        for (int t = 0; t < 2000 && dailyFinished.get() == null; t++) {
            dailyInput.tick(t);
            dailyRecorder.sample(dailyInput, t);
            dailySession[0].update(Config.FIXED_TIMESTEP_SECONDS, dailyInput);
        }
        Replay dailyReplay = dailyFinished.get() != null
                ? dailyFinished.get()
                : dailyRecorder.finish(dailySession[0].ticks(), dailySession[0].score(), dailySession[0].distanceMeters());
        assertFalse(dailySession[0].isWinReached());
        ReplayPlayer.Result dailyPlayback = ReplayPlayer.simulate(dailyReplay);
        assertEquals(dailyReplay.header().durationTicks(), dailyPlayback.ticksSimulated());
        assertEquals(dailyReplay.header().finalScore(), dailyPlayback.finalScore());
        assertEquals(dailyReplay.header().finalDistance(), dailyPlayback.finalDistance());
    }

    @Test
    void cliMainVerifiesMatchingReplayFile(@TempDir Path tempDir) throws IOException {
        Replay raw = replay(2026L, 120);
        ReplayPlayer.Result simulated = ReplayPlayer.simulate(raw);
        ReplayHeader exactHeader = new ReplayHeader(
                raw.header().formatVersion(), raw.header().gameVersion(), raw.header().seed(),
                raw.header().mode(), raw.header().difficulty(), raw.header().theme(),
                raw.header().skin(), raw.header().tickRate(), raw.header().startedAtEpochMs(),
                simulated.ticksSimulated(), raw.header().dailyDate(), raw.header().rulesVersion(),
                raw.header().headStart(), raw.header().startingCoins(), raw.header().startingCapsules(),
                simulated.finalScore(), simulated.finalDistance());
        Path file = tempDir.resolve("exact.replay.json");
        Files.writeString(file, ReplayCodec.toJson(new Replay(exactHeader, raw.events())));
        ReplayPlayer.main(new String[]{file.toString()});
        assertTrue(Files.isRegularFile(file));
    }
}
