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

        // Moving obstacle sweeping around x=0 reaches x~+4.0 at player arrival (~0.65-1.0s ahead),
        // so lane +1 must be marked LANE_BLOCK even while the sweeper is still near center x=0.
        session.addWorldObject(new MovingObstacle(0.0, 17.5));

        // Container paired with an accessible ramp in lane -1 ahead of the player stays open ("NONE").
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 20.0,
                Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                Color.GRAY, Obstacle.AvoidMethod.RAMP));
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 25.5,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        // Standalone container without a ramp in lane 0 IS a real barrier ("LANE_BLOCK").
        session.addWorldObject(new Obstacle(0.0, 0.0, 25.5,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        TrainingRun.Result next = run.step(TrainingRun.Action.KEEP);
        List<String> types = next.observation().obstacleTypes();
        assertEquals("NONE", types.get(0));
        assertEquals("LANE_BLOCK", types.get(1));
        assertEquals("LANE_BLOCK", types.get(2));
        assertTrue(next.observation().obstacleDistances().get(1) > 18.0,
                "standalone container distance should be reported, was " + next.observation().obstacleDistances().get(1));
    }

    @Test
    void liveObservationReportsRampContainerAsBlockedOncePlayerPassesRampOnGround() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 1L, 600);
        var session = run.session();

        // Container + ramp in lane 0 where player has already passed the ramp entrance at ground level
        // (stepped LEFT off lane 0 so floorY == 0.0 while playerFront >= containerFront - 1.0).
        session.addWorldObject(new Obstacle(0.0, 0.0, 0.5,
                Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                Color.GRAY, Obstacle.AvoidMethod.RAMP));
        session.addWorldObject(new Obstacle(0.0, 0.0, 6.0,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        TrainingRun.Result next = run.step(TrainingRun.Action.LEFT);
        assertEquals("LANE_BLOCK", next.observation().obstacleTypes().get(1));
    }

    @Test
    void liveObservationKeepsRampContainerOpenAcrossTopOfRampDeadZone() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 1L, 600);
        var session = run.session();

        // Ramp center at z=10.0 (spans z=8..12), container center at z=15.5 (front at z=12.0).
        session.addWorldObject(new Obstacle(0.0, 0.0, 10.0,
                Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                Color.GRAY, Obstacle.AvoidMethod.RAMP));
        session.addWorldObject(new Obstacle(0.0, 0.0, 15.5,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        boolean reachedRoof = false;
        for (int i = 0; i < 12; i++) {
            TrainingRun.Result res = run.step(TrainingRun.Action.KEEP);
            org.junit.jupiter.api.Assertions.assertFalse(res.terminated(),
                    "straight run up ramp should not crash at tick " + res.physicsTicks());
            org.junit.jupiter.api.Assertions.assertNotEquals("LANE_BLOCK", res.observation().obstacleTypes().get(1),
                    "ramp/container in lane 0 should never flip to phantom LANE_BLOCK at y=" + res.observation().y());
            if (res.observation().y() >= Config.RAMP_HEIGHT - 0.1) {
                reachedRoof = true;
            }
        }
        assertTrue(reachedRoof, "player should reach container roof smoothly");
    }

    @Test
    void liveObservationBlocksAdjacentRampContainerOnceRampMidpointPassed() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 1L, 600);
        var session = run.session();

        // Ramp+container in lane +1 with ramp center already behind playerFront.
        session.addWorldObject(new Obstacle(Config.LANE_WIDTH, 0.0, 0.5,
                Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                Color.GRAY, Obstacle.AvoidMethod.RAMP));
        session.addWorldObject(new Obstacle(Config.LANE_WIDTH, 0.0, 6.0,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));

        TrainingRun.Result next = run.step(TrainingRun.Action.KEEP);
        assertEquals("LANE_BLOCK", next.observation().obstacleTypes().get(2));
    }
}
