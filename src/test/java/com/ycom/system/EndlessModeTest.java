package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.DifficultyCurve;
import com.ycom.core.GameMode;
import com.ycom.core.TimeManager;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayPlayer;
import com.ycom.replay.ReplayRecorder;
import com.ycom.replay.ScriptedInput;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndlessModeTest {

    @AfterEach
    void resetTimeManager() {
        TimeManager.reset();
    }

    @Test
    void endlessSessionNeverTriggersWinAndAcceleratesBeyondStandardCap() {
        GameSession session = new GameSession(
                Config.Difficulty.MEDIUM, GameMode.ENDLESS, 20261202L,
                0, 0, false, () -> {}, true);
        session.player().setReviveInvincible(true);

        ScriptedInput idle = new ScriptedInput(List.of());
        int ticks = 60 * 120;
        for (int t = 0; t < ticks; t++) {
            idle.tick(t);
            session.update(Config.FIXED_TIMESTEP_SECONDS, idle);
        }

        assertTrue(session.score() > Config.GAME_WIN_SCORE,
                "endless run should surpass 10,000 score without ending");
        assertFalse(session.isWinReached(), "endless mode must never have a finish line win");
        assertTrue(TimeManager.getDifficultyTimeScale() > Config.MAX_TIME_SCALE,
                "endless speed must climb past standard MAX_TIME_SCALE");
        var snap = session.snapshot(false, false, 0.0);
        assertEquals(GameMode.ENDLESS, snap.mode());
        assertEquals(DifficultyCurve.endlessTier(120.0), snap.endlessTier());
    }

    @Test
    void endlessSchedulerIsDeterministicAndAllChunksValidAcrossLongHorizon() {
        SceneScheduler a = new SceneScheduler(Config.Difficulty.EASY, new Random(777L), true);
        SceneScheduler b = new SceneScheduler(Config.Difficulty.EASY, new Random(777L), true);
        List<Chunk> seqA = new ArrayList<>();
        for (int i = 0; i < 400; i++) {
            double t = i * 1.5;
            Chunk ca = a.next(t);
            Chunk cb = b.next(t);
            assertSameChunkContents(ca, cb, i);
            assertTrue(ChunkValidator.validate(ca).isEmpty(), "invalid chunk " + ca.name);
            seqA.add(ca);
        }
        assertEquals(400, seqA.size());
    }

    private static void assertSameChunkContents(Chunk ca, Chunk cb, int step) {
        assertEquals(ca.name, cb.name, "endless scheduler diverged at step " + step);
        assertEquals(ca.length, cb.length, 1e-9, "length diverged at step " + step);
        assertEquals(ca.entities.size(), cb.entities.size(), "entity count diverged at step " + step);
        for (int j = 0; j < ca.entities.size(); j++) {
            EntitySpec ea = ca.entities.get(j);
            EntitySpec eb = cb.entities.get(j);
            assertEquals(ea.relZ, eb.relZ, 1e-9);
            assertEquals(ea.lane, eb.lane);
            assertEquals(ea.y, eb.y, 1e-9);
            assertSame(ea.type, eb.type);
        }
    }

    @Test
    void endlessReplayReproducesScoreDistanceAndTicksExactly() {
        long seed = 424242L;
        ReplayRecorder recorder = new ReplayRecorder(
                seed, GameMode.ENDLESS.name(), Config.Difficulty.MEDIUM.name(),
                "CLASSIC_UKIYO_E", "classic", null, GameMode.ENDLESS_RULES_VERSION, false, 0, 0);
        var finished = new java.util.concurrent.atomic.AtomicReference<Replay>();
        GameSession[] live = new GameSession[1];
        live[0] = new GameSession(
                Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed,
                0, 0, false, () -> finished.set(recorder.finish(
                        live[0].ticks(), live[0].score(), live[0].distanceMeters())), true);

        ScriptedInput input = new ScriptedInput(List.of(
                new Replay.Event(60, Replay.Action.MOVE_LEFT),
                new Replay.Event(180, Replay.Action.JUMP),
                new Replay.Event(300, Replay.Action.MOVE_RIGHT),
                new Replay.Event(420, Replay.Action.SLIDE)));
        for (int t = 0; t < 60 * 90 && finished.get() == null; t++) {
            input.tick(t);
            recorder.sample(input, t);
            live[0].update(Config.FIXED_TIMESTEP_SECONDS, input);
        }

        Replay replay = finished.get();
        if (replay == null) {
            replay = recorder.finish(live[0].ticks(), live[0].score(), live[0].distanceMeters());
        }
        ReplayPlayer.Result playback = ReplayPlayer.simulate(replay);
        assertEquals(live[0].ticks(), playback.ticksSimulated());
        assertEquals(live[0].score(), playback.finalScore());
        assertEquals(live[0].distanceMeters(), playback.finalDistance());
    }

    @Test
    void proceduralGeneratorIsValidDeterministicAndCoversAllObstacleTypes() {
        java.util.Set<String> chunkNames = new java.util.HashSet<>();
        java.util.Set<EntityType> seenHazards = java.util.EnumSet.noneOf(EntityType.class);
        Config.Difficulty[] diffs = Config.Difficulty.values();
        double[] times = {0.0, 30.0, 90.0, 240.0, 480.0};

        for (int seed = 0; seed < 1000; seed++) {
            Config.Difficulty d = diffs[seed % diffs.length];
            double t = times[seed % times.length];
            double budget = DifficultyCurve.dangerBudget(d, true, t);
            Chunk c1 = EndlessChunkGenerator.generate(d, budget, t, new Random(seed));
            Chunk c2 = EndlessChunkGenerator.generate(d, budget, t, new Random(seed));
            assertEquals(c1.name, c2.name);
            assertEquals(c1.entities.size(), c2.entities.size());

            List<String> issues = ChunkValidator.validate(c1);
            assertTrue(issues.isEmpty(), "invalid procedural chunk " + c1.name + " seed=" + seed + ": " + issues);
            chunkNames.add(c1.name);
            for (EntitySpec spec : c1.entities) {
                if (ChunkValidator.isHazard(spec.type)) {
                    seenHazards.add(spec.type);
                }
            }
        }

        assertEquals(EndlessChunkGenerator.Archetype.values().length, chunkNames.size(),
                "all procedural archetypes should appear: " + chunkNames);
        assertTrue(seenHazards.contains(EntityType.JUMP_OBSTACLE));
        assertTrue(seenHazards.contains(EntityType.SLIDE_OBSTACLE));
        assertTrue(seenHazards.contains(EntityType.LANE_BLOCK));
        assertTrue(seenHazards.contains(EntityType.MOVING_OBSTACLE));
        assertTrue(seenHazards.contains(EntityType.CONTAINER_WITH_RAMP));
    }

    @Test
    void endlessSchedulerBlendsProceduralAndEndlessSceneChunksCleanly() {
        SceneScheduler scheduler = new SceneScheduler(Config.Difficulty.MEDIUM, new Random(20261202L), true);
        boolean sawProcedural = false;
        boolean sawEndlessChunk = false;
        java.util.Set<String> endlessOnlyNames = java.util.Set.of(
                ChunkLibrary.SLALOM_CHICANE.name,
                ChunkLibrary.TRIPLE_CHOICE_ROW.name,
                ChunkLibrary.TRAIN_CANYON_HURDLES.name,
                ChunkLibrary.SWEEPER_HURDLE_COMBO.name,
                ChunkLibrary.TWIN_RAMP_SPLIT.name,
                ChunkLibrary.STEPPED_TRAIN_WALL.name,
                ChunkLibrary.LOW_HIGH_SPRINT.name,
                ChunkLibrary.SWEEPER_TRAIN_GAUNTLET.name,
                ChunkLibrary.SWEEPER_GATE.name,
                ChunkLibrary.SWEEPER_COIN_RUSH.name,
                ChunkLibrary.RAMP_RIDGE_RUN.name,
                ChunkLibrary.HURDLE_RHYTHM.name,
                ChunkLibrary.BRANCH_GATES_TRIPLE.name,
                ChunkLibrary.RISK_REWARD_GATE.name);

        for (int i = 0; i < 400; i++) {
            Chunk c = scheduler.next(i * 1.2);
            List<String> issues = ChunkValidator.validate(c);
            assertTrue(issues.isEmpty(), "invalid chunk " + c.name + ": " + issues);
            if (c.name.startsWith("ENDLESS_PROC_")) {
                sawProcedural = true;
            }
            if (endlessOnlyNames.contains(c.name)) {
                sawEndlessChunk = true;
            }
        }
        assertTrue(sawProcedural, "endless scheduler should emit procedural filler chunks");
        assertTrue(sawEndlessChunk, "endless scheduler should emit endless scene chunks");
    }
}
