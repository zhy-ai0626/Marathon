package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Obstacle;
import com.ycom.entity.RollingObstacle;
import com.ycom.entity.SwingingObstacle;
import com.ycom.entity.VerticalGateObstacle;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ReplayPlayer;
import com.ycom.theme.ObstacleKit;
import com.ycom.theme.TrackTheme;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingObstacleKitObservationTest {

    @AfterEach
    void resetTime() {
        TimeManager.reset();
    }

    @Test
    void liveObservationProjectsSwingingRollingAndVerticalGateSignatureHazards() {
        TrainingRun run = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 999999L, 600, 0, true, false, true, 3,
                false, TrackTheme.CLASSIC_UKIYO_E, ObstacleKit.CHINESE);
        var session = run.session();
        assertEquals(ObstacleKit.CHINESE, session.obstacleKit());

        // Swinging lantern at center lane z=16.5 (~0.75s away -> 1/4 period) swings right (+5.6m),
        // so lane +1 is projected as LANE_BLOCK even though center x=0 at t=0.
        session.addWorldObject(new SwingingObstacle(0.0, 16.5));
        // Rolling drum in lane -1 at z=32.0 reports effective closing distance < raw geometric gap.
        double rawRollZ = 32.0;
        session.addWorldObject(new RollingObstacle(-Config.LANE_WIDTH, rawRollZ));

        TrainingRun.Result step = run.step(TrainingRun.Action.KEEP);
        List<String> types = step.observation().obstacleTypes();
        assertEquals("LANE_BLOCK", types.get(0));
        assertEquals("LANE_BLOCK", types.get(2));

        // RollingObstacle depth = 2.4 -> halfDepth = 1.2; after 3 ticks playerFront ~= 1.5
        double expectedEffectiveMax = ((rawRollZ + RollingObstacle.HEAD_START_METERS - 1.2) - 1.5)
                * Config.BASE_SPEED / (Config.BASE_SPEED + RollingObstacle.ROLL_SPEED) + 0.5;
        assertTrue(step.observation().obstacleDistances().get(0) < expectedEffectiveMax,
                "rolling obstacle effective distance should reflect faster approach");

        // VerticalGateObstacle starts stowed (phase=0.62 -> stowed until ~1.3s world time):
        // at z=10.0 (~0.45s away) it stays stowed through arrival, so lane 0 stays open.
        TrainingRun gateRun = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 999999L, 600, 0, false, false, true, 3);
        gateRun.session().addWorldObject(new VerticalGateObstacle(0.0, 10.0, true));
        TrainingRun.Result stowedRes = gateRun.step(TrainingRun.Action.KEEP);
        assertEquals("NONE", stowedRes.observation().obstacleTypes().get(1));

        // Static block with same geometry at z=10.0 is reported as LANE_BLOCK.
        gateRun.session().addWorldObject(new Obstacle(Config.LANE_WIDTH, 0.0, 10.0,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                javafx.scene.paint.Color.DARKRED, Obstacle.AvoidMethod.CHANGE_LANE));
        TrainingRun.Result blockRes = gateRun.step(TrainingRun.Action.KEEP);
        assertEquals("LANE_BLOCK", blockRes.observation().obstacleTypes().get(2));
    }

    @Test
    void themeKitRotationMatchesReplayPlayerBitIdenticallyAcrossZones() {
        TrainingRun run = TrainingRun.forEndless(
                Config.Difficulty.MEDIUM, 90086L, 3600, 0, true, false, true, 3,
                true, TrackTheme.CLASSIC_UKIYO_E, null);
        TrainingRun.Result res = run.initialState();
        int step = 0;
        TrainingRun.Action[] acts = {
                TrainingRun.Action.KEEP, TrainingRun.Action.LEFT, TrainingRun.Action.RIGHT,
                TrainingRun.Action.JUMP, TrainingRun.Action.SLIDE
        };
        while (!res.terminated() && !res.truncated()) {
            res = run.step(acts[step % acts.length]);
            step++;
        }
        Replay replay = ReplayCodec.fromJson(ReplayCodec.toJson(run.replay()));
        assertNotNull(replay);
        ReplayPlayer.Result playback = ReplayPlayer.simulate(replay);
        assertEquals(replay.header().durationTicks(), playback.ticksSimulated());
        assertEquals(replay.header().finalScore(), playback.finalScore());
        assertEquals(replay.header().finalDistance(), playback.finalDistance());
    }
}
