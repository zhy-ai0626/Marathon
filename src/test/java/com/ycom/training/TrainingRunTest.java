package com.ycom.training;

import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ReplayPlayer;
import com.ycom.util.Json;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.List;

import static com.ycom.training.TrainingRun.Action.KEEP;
import static com.ycom.training.TrainingRun.Action.RIGHT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingRunTest {
    @Test
    void singleGateStopsStraightRunnerAndLetsAnEarlyLaneChangePass() {
        TrainingRun straight = new TrainingRun(TrainingCourse.SINGLE_GATE, 42);
        assertEquals(List.of(60.0, 22.0, 60.0), straight.initialState().observation().obstacleDistances());
        TrainingRun.Result collision = finish(straight, KEEP);
        assertTrue(collision.terminated());
        assertFalse(collision.truncated());
        assertTrue(collision.reward() < 0);
        assertThrows(IllegalStateException.class, () -> straight.step(KEEP));

        TrainingRun dodge = new TrainingRun(TrainingCourse.SINGLE_GATE, 42);
        TrainingRun.Result firstMove = dodge.step(RIGHT);
        assertEquals(1, firstMove.observation().lane());
        assertEquals(TrainingRun.TICKS_PER_ACTION, firstMove.physicsTicks());
        assertTrue(firstMove.observation().x() > 0 && firstMove.observation().x() < 4.0);
        TrainingRun.Result survived = finish(dodge, KEEP);
        assertFalse(survived.terminated());
        assertTrue(survived.truncated());
        assertEquals(TrainingCourse.SINGLE_GATE.tickLimit(), survived.physicsTicks());
        assertTrue(survived.distanceMeters() > collision.distanceMeters());
        assertEquals(List.of(new Replay.Event(0, Replay.Action.MOVE_RIGHT)), dodge.replay().events());
    }

    @Test
    void generatedCourseAndExportedReplayReproduceTheEpisode() {
        long seed = 10000L;
        TrainingRun first = new TrainingRun(TrainingCourse.LANE_BLOCKS, seed);
        TrainingRun.Result firstResult = finish(first, RIGHT);
        Replay exported = ReplayCodec.fromJson(ReplayCodec.toJson(first.replay()));

        TrainingRun second = new TrainingRun(TrainingCourse.LANE_BLOCKS, seed);
        assertEquals(firstResult, finish(second, RIGHT));
        assertEquals(exported.events(), second.replay().events());

        ReplayPlayer.Result playback = ReplayPlayer.simulate(exported);
        assertEquals(exported.header().finalScore(), playback.finalScore());
        assertEquals(exported.header().finalDistance(), playback.finalDistance());
        assertEquals(firstResult.physicsTicks(), playback.ticksSimulated());
        assertEquals(firstResult.distanceMeters(), playback.trace().at(playback.ticksSimulated() - 1).z());
    }

    @Test
    void bridgeEmitsExactlyOneJsonLineForEachCommand() throws IOException {
        String commands = """
                {"command":"step","action":2}
                {"command":"reset","seed":"-9223372036854775808","course":"SINGLE_GATE"}
                {"command":"step","action":1.5}
                {"command":"step","action":2}
                """;
        StringWriter output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));

        var replies = output.toString().lines().map(Json::parseObject).toList();
        assertEquals(4, replies.size());
        assertTrue(replies.get(0).containsKey("error"));
        assertEquals(0, Json.getInt(replies.get(1), "physicsTicks", -1));
        assertTrue(replies.get(2).containsKey("error"));
        assertEquals(6, Json.getInt(replies.get(3), "physicsTicks", -1));
        assertEquals(1, Json.getInt(Json.getObject(replies.get(3), "observation"), "lane", 0));
    }

    private static TrainingRun.Result finish(TrainingRun run, TrainingRun.Action firstAction) {
        TrainingRun.Result result = run.step(firstAction);
        while (!result.terminated() && !result.truncated()) {
            result = run.step(KEEP);
        }
        return result;
    }
}
