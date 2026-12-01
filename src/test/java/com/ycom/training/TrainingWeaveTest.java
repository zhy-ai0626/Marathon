package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ReplayPlayer;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

import static com.ycom.training.TrainingCourse.LANE_WEAVE;
import static com.ycom.training.TrainingRun.Action.KEEP;
import static com.ycom.training.TrainingRun.Action.LEFT;
import static com.ycom.training.TrainingRun.Action.RIGHT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingWeaveTest {
    private record Gate(double z, int openLane) {}

    @Test
    void seededWeaveContainsCloseGatesWithAdjacentOpenLanes() {
        List<Gate> gates = gates(41_000);
        assertEquals(gates, gates(41_000));
        assertNotEquals(gates, gates(41_001));

        int closeGates = 0;
        for (int i = 1; i < gates.size(); i++) {
            Gate previous = gates.get(i - 1);
            Gate next = gates.get(i);
            double gap = next.z() - previous.z();
            if (gap < 26) {
                assertTrue(gap >= 13 && gap <= 17);
                assertEquals(1, Math.abs(next.openLane() - previous.openLane()));
                closeGates++;
            } else {
                assertTrue(gap <= 33);
            }
        }
        assertTrue(closeGates > 0);
    }

    @Test
    void delayedLaneChangesClearTightGatesWithRealPhysics() {
        for (long firstSeed : new long[]{41_000, 51_000}) {
            for (long seed = firstSeed; seed < firstSeed + 20; seed++) {
                TrainingRun run = new TrainingRun(LANE_WEAVE, seed);
                TrainingRun.Result result = followKnownOpenLanes(run, gates(seed));
                assertTrue(result.truncated(),
                        "seed %d collided at %.2f m".formatted(seed, result.distanceMeters()));
                assertEquals(LANE_WEAVE.tickLimit(), result.physicsTicks());
            }
        }
    }

    @Test
    void weaveReplaySelectsItsOwnCourseByVersion() {
        long seed = 41_000;
        TrainingRun run = new TrainingRun(LANE_WEAVE, seed);
        TrainingRun.Result result = followKnownOpenLanes(run, gates(seed));
        var replay = ReplayCodec.fromJson(ReplayCodec.toJson(run.replay()));
        assertEquals(LANE_WEAVE, TrainingCourse.fromReplayMode(replay.header().mode()));
        var playback = ReplayPlayer.simulate(replay);
        assertEquals(result.physicsTicks(), playback.ticksSimulated());
        assertEquals(result.distanceMeters(), playback.trace().at(playback.ticksSimulated() - 1).z());
    }

    private static List<Gate> gates(long seed) {
        TreeMap<Double, List<Integer>> blocked = new TreeMap<>();
        LANE_WEAVE.obstacles(seed).forEach(spec ->
                blocked.computeIfAbsent(spec.relZ, z -> new ArrayList<>()).add(spec.lane));
        List<Gate> gates = new ArrayList<>();
        blocked.forEach((z, lanes) -> {
            assertEquals(2, lanes.size());
            // Lane labels sum to zero across the full width of the track.
            gates.add(new Gate(z, -lanes.getFirst() - lanes.getLast()));
        });
        return gates;
    }

    private static TrainingRun.Result followKnownOpenLanes(TrainingRun run, List<Gate> gates) {
        double clearance = (Config.PLAYER_DEPTH + Config.LANE_BLOCK_DEPTH) / 2.0;
        int gateIndex = 0;
        TrainingRun.Result result = run.initialState();
        while (!result.terminated() && !result.truncated()) {
            while (gateIndex < gates.size() && result.distanceMeters() >= gates.get(gateIndex).z() + clearance) {
                gateIndex++;
            }
            int lane = result.observation().lane();
            int target = gateIndex < gates.size() ? gates.get(gateIndex).openLane() : lane;
            result = run.step(target < lane ? LEFT : target > lane ? RIGHT : KEEP);
        }
        return result;
    }
}
