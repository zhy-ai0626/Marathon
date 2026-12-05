package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.core.TimeManager;
import com.ycom.entity.MovingObstacle;
import com.ycom.entity.Obstacle;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ReplayPlayer;
import com.ycom.util.Json;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingEndlessTest {

    @AfterEach
    void resetTime() {
        TimeManager.reset();
    }

    @Test
    void endlessTrainingRunExportsReplayThatReproducesScoreDistanceAndTicks() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 80000L, 600);
        TrainingRun.Result state = run.initialState();
        assertEquals(List.of("NONE", "NONE", "NONE"), state.observation().obstacleTypes());

        int steps = 0;
        while (!state.terminated() && !state.truncated()) {
            TrainingRun.Action action = switch (steps % 4) {
                case 0 -> TrainingRun.Action.LEFT;
                case 1 -> TrainingRun.Action.JUMP;
                case 2 -> TrainingRun.Action.RIGHT;
                default -> TrainingRun.Action.SLIDE;
            };
            state = run.step(action);
            steps++;
        }

        Replay replay = run.replay();
        assertEquals(GameMode.ENDLESS.name(), replay.header().mode());
        assertEquals(GameMode.ENDLESS_RULES_VERSION, replay.header().rulesVersion());

        Replay decoded = ReplayCodec.fromJson(ReplayCodec.toJson(replay));
        assertNotNull(decoded);
        ReplayPlayer.Result playback = ReplayPlayer.simulate(decoded);
        assertEquals(replay.header().durationTicks(), playback.ticksSimulated());
        assertEquals(replay.header().finalScore(), playback.finalScore());
        assertEquals(replay.header().finalDistance(), playback.finalDistance());
    }

    @Test
    void trainingServerSupportsEndlessResetStepAndReplay() throws IOException {
        String commands = """
                {"command":"reset","seed":"80000","course":"ENDLESS","difficulty":"MEDIUM","durationSeconds":10}
                {"command":"step","action":3}
                {"command":"step","action":0}
                """;
        StringWriter output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));

        var replies = output.toString().lines().map(Json::parseObject).toList();
        assertEquals(3, replies.size());
        assertEquals(0, Json.getInt(replies.get(0), "physicsTicks", -1));
        assertNotNull(Json.getObject(replies.get(0), "observation").get("obstacleTypes"));
        assertEquals(6, Json.getInt(replies.get(1), "physicsTicks", -1));
        assertTrue(Json.getInt(replies.get(2), "score", -1) >= 0);
        assertTrue(Json.getInt(Json.getObject(replies.get(2), "verticalActions"), "jumpStarts", 0) >= 1);
    }

    @Test
    void liveObservationHandlesSweepingObstaclesRampsAndContainersCorrectly() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 1L, 600);
        var session = run.session();

        // Moving obstacle sweeping around x=0 (after 6 ticks x~0.96) stays mapped to lane 0,
        // and one sweeping around x=2.0 (after 6 ticks x~2.96) maps to lane 1 instead of vanishing.
        session.addWorldObject(new MovingObstacle(0.0, 22.0));
        session.addWorldObject(new MovingObstacle(2.0, 24.0));

        // Ramp in lane -1 should be omitted, while ground-level container appears as LANE_BLOCK.
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 20.0,
                Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                Color.GRAY, Obstacle.AvoidMethod.RAMP));
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 25.5,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        TrainingRun.Result next = run.step(TrainingRun.Action.KEEP);
        List<String> types = next.observation().obstacleTypes();
        assertEquals("LANE_BLOCK", types.get(0));
        assertEquals("LANE_BLOCK", types.get(1));
        assertEquals("LANE_BLOCK", types.get(2));
        // Ramp at z=20 must NOT shadow the container at z=25.5 (playerZ is ~2.0, front ~2.5).
        assertTrue(next.observation().obstacleDistances().get(0) > 18.0,
                "ramp should be ignored so container distance is reported, was " + next.observation().obstacleDistances().get(0));
    }
}
