package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingExtendedObservationTest {

    @AfterEach
    void resetTime() {
        TimeManager.reset();
    }

    @Test
    void extendedObsDisabledKeepsLegacyServerJsonWithoutExtendedField() throws IOException {
        String commands = """
                {"command":"reset","seed":"80000","course":"ENDLESS","difficulty":"MEDIUM","durationSeconds":10}
                {"command":"step","action":0}
                """;
        StringWriter output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));

        var replies = output.toString().lines().map(Json::parseObject).toList();
        assertEquals(2, replies.size());
        assertNull(Json.getObject(replies.get(0), "observation").get("extended"));
        assertNull(Json.getObject(replies.get(1), "observation").get("extended"));
    }

    @Test
    void extendedObsReportsTopTwoObstaclesTailDistancesAndVerticalPhysics() {
        TrainingRun run = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 999999L, 600, 0, true, false, true, 3);
        var session = run.session();

        // Lane -1: 7m LANE_BLOCK overlapping right in front of player (front at z=0.5, tail at z=7.5)
        // plus a second JUMP_OBSTACLE behind it at z=16.0 (front at 15.4).
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 4.0,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKRED, Obstacle.AvoidMethod.CHANGE_LANE));
        session.addWorldObject(new Obstacle(-Config.LANE_WIDTH, 0.0, 16.0,
                Config.JUMP_OBSTACLE_WIDTH, Config.JUMP_OBSTACLE_HEIGHT, Config.JUMP_OBSTACLE_DEPTH,
                Color.ORANGE, Obstacle.AvoidMethod.JUMP));

        // Step once with JUMP (3 ticks).
        TrainingRun.Result jumped = run.step(TrainingRun.Action.JUMP);
        TrainingRun.ExtendedObservation ext = jumped.observation().extended();
        assertNotNull(ext);
        assertEquals(3, jumped.physicsTicks());
        assertTrue(jumped.observation().y() > 0.0);
        assertTrue(ext.velocityY() > 0.0);
        assertEquals(0.0, ext.slideRemaining(), 1e-9);
        assertEquals(0.0, ext.floorY(), 1e-9);

        // Lane -1 has primary obstacle at 0.0 (passing alongside it) with positive tail distance,
        // and secondary obstacle visible behind it as JUMP_OBSTACLE!
        assertEquals("LANE_BLOCK", jumped.observation().obstacleTypes().get(0));
        assertEquals(0.0, jumped.observation().obstacleDistances().get(0), 1e-6);
        assertTrue(ext.obstacleTailDistances().get(0) > 4.0,
                "tail distance should report remaining length of overlapping block, was " + ext.obstacleTailDistances().get(0));
        assertEquals("JUMP_OBSTACLE", ext.secondObstacleTypes().get(0));
        assertTrue(ext.secondObstacleDistances().get(0) > 10.0 && ext.secondObstacleDistances().get(0) < 20.0);

        // Verify slideRemaining decreases properly.
        TrainingRun slideRun = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 999999L, 600, 0, true, false, true, 3);
        TrainingRun.Result slid = slideRun.step(TrainingRun.Action.SLIDE);
        assertTrue(slid.observation().sliding());
        assertTrue(slid.observation().extended().slideRemaining() > 0.65);
        assertTrue(slid.observation().extended().slideRemaining() < Config.SLIDE_DURATION);
    }

    @Test
    void ticksPerActionThreeReproducesReplayBitIdentically() throws IOException {
        TrainingRun run = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 90000L, 600, 0, true, false, true, 3);
        TrainingRun.Result res = run.initialState();
        int stepIdx = 0;
        TrainingRun.Action[] pattern = {
                TrainingRun.Action.KEEP, TrainingRun.Action.LEFT, TrainingRun.Action.JUMP,
                TrainingRun.Action.RIGHT, TrainingRun.Action.SLIDE
        };
        while (!res.terminated() && !res.truncated()) {
            res = run.step(pattern[stepIdx % pattern.length]);
            stepIdx++;
        }
        Replay replay = ReplayCodec.fromJson(ReplayCodec.toJson(run.replay()));
        assertNotNull(replay);
        ReplayPlayer.Result playback = ReplayPlayer.simulate(replay);
        assertEquals(replay.header().durationTicks(), playback.ticksSimulated());
        assertEquals(replay.header().finalScore(), playback.finalScore());
        assertEquals(replay.header().finalDistance(), playback.finalDistance());

        // Verify TrainingServer accepts extendedObs + ticksPerAction and validates invalid values.
        String commands = """
                {"command":"reset","seed":"90000","course":"ENDLESS","difficulty":"MEDIUM","durationSeconds":10,"pickupObs":true,"extendedObs":true,"ticksPerAction":3}
                {"command":"step","action":0}
                {"command":"reset","seed":"90000","course":"ENDLESS","ticksPerAction":7}
                """;
        StringWriter out = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(out));
        var replies = out.toString().lines().map(Json::parseObject).toList();
        assertEquals(3, replies.size());
        assertNotNull(Json.getObject(replies.get(0), "observation").get("extended"));
        assertEquals(3, Json.getInt(replies.get(1), "physicsTicks", -1));
        assertTrue(replies.get(2).containsKey("error"));
        assertThrows(IllegalArgumentException.class, () ->
                TrainingRun.forEndless(Config.Difficulty.MEDIUM, 1L, 600, 0, false, false, true, 0));
    }
}
