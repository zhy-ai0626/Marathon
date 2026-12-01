package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Player;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.replay.ReplayPlayer;
import com.ycom.system.EntitySpec;
import com.ycom.system.EntityType;
import com.ycom.util.Json;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.ycom.training.TrainingCourse.MIXED_ACTIONS;
import static com.ycom.training.TrainingRun.Action.JUMP;
import static com.ycom.training.TrainingRun.Action.KEEP;
import static com.ycom.training.TrainingRun.Action.LEFT;
import static com.ycom.training.TrainingRun.Action.RIGHT;
import static com.ycom.training.TrainingRun.Action.SLIDE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingMixedActionsTest {
    private record Gate(double z, EntityType type, int openLane) {
        double clearance() {
            double depth = switch (type) {
                case LANE_BLOCK -> Config.LANE_BLOCK_DEPTH;
                case JUMP_OBSTACLE -> Config.JUMP_OBSTACLE_DEPTH;
                case SLIDE_OBSTACLE -> Config.SLIDE_OBSTACLE_DEPTH;
                default -> throw new IllegalStateException("Unexpected gate type " + type);
            };
            return (depth + Config.PLAYER_DEPTH) / 2.0;
        }
    }

    @Test
    void mixedCourseIsSeededAndIncludesEveryGateType() {
        assertEquals(gates(61_000), gates(61_000));
        assertNotEquals(gates(61_000), gates(61_001));
        assertEquals(3, gates(61_000).stream().limit(4).map(Gate::type).distinct().count());
    }

    @Test
    void verticalGatesReportRealHitboxDistanceAndStandingStillCollides() {
        for (EntityType type : List.of(EntityType.JUMP_OBSTACLE, EntityType.SLIDE_OBSTACLE)) {
            long seed = firstGateSeed(type);
            Gate first = gates(seed).getFirst();
            TrainingRun run = new TrainingRun(MIXED_ACTIONS, seed);
            var initial = run.initialState().observation();
            assertEquals(List.of(type.name(), type.name(), type.name()), initial.obstacleTypes());
            assertEquals(first.z() - first.clearance(), initial.obstacleDistances().get(1), 1e-9);
            assertEquals(0.0, initial.y());
            assertFalse(initial.sliding());
            var result = run.initialState();
            while (!result.terminated() && !result.truncated()) {
                result = run.step(KEEP);
            }
            assertTrue(result.terminated());
            assertEquals(type == EntityType.JUMP_OBSTACLE ? "JUMP" : "SLIDE", result.collisionType());
            assertEquals(type.name(), result.observation().obstacleTypes().get(1));
            assertEquals(0.0, result.observation().obstacleDistances().get(1));
        }
    }

    @Test
    void oneJumpCannotClearTheOverheadPairAtAnyApproachDecision() {
        long seed = firstGateSeed(EntityType.SLIDE_OBSTACLE);
        Gate second = gates(seed).get(1);
        double endOfPair = second.z() + second.clearance();
        for (int jumpAt = 0; jumpAt < 20; jumpAt++) {
            TrainingRun run = new TrainingRun(MIXED_ACTIONS, seed);
            var result = run.initialState();
            for (int decision = 0; !result.terminated() && result.distanceMeters() <= endOfPair; decision++) {
                result = run.step(decision == jumpAt ? JUMP : KEEP);
            }
            assertTrue(result.terminated(), "one jump cleared both bars at decision " + jumpAt);
        }
    }

    @Test
    void knownRouteClearsRealPhysicsAndReplaysVerticalInputs() {
        for (long first : new long[]{61_000, 71_000}) {
            for (long seed = first; seed < first + 20; seed++) {
                TrainingRun run = new TrainingRun(MIXED_ACTIONS, seed);
                TrainingRun.Result result = complete(run, gates(seed));
                assertTrue(result.truncated(), "seed %d collided at %.2f m".formatted(seed, result.distanceMeters()));
                assertEquals(MIXED_ACTIONS.tickLimit(), result.physicsTicks());
                if (seed == first) {
                    var replay = ReplayCodec.fromJson(ReplayCodec.toJson(run.replay()));
                    assertEquals(MIXED_ACTIONS.replayMode(), replay.header().mode());
                    assertTrue(replay.events().stream().anyMatch(event -> event.action() == Replay.Action.JUMP));
                    assertTrue(replay.events().stream().anyMatch(event -> event.action() == Replay.Action.SLIDE));
                    assertTrue(result.verticalActions().jumpStarts() > 0);
                    assertTrue(result.verticalActions().slideStarts() > 0);
                    var playback = ReplayPlayer.simulate(replay);
                    assertEquals(result.physicsTicks(), playback.ticksSimulated());
                    assertEquals(result.distanceMeters(), playback.trace().at(playback.ticksSimulated() - 1).z());
                }
            }
        }
    }

    @Test
    void countsJumpOnlyWhenTheBufferedRequestStartsATakeoff() {
        TrainingRun run = new TrainingRun(MIXED_ACTIONS, 61_000);
        var first = run.step(JUMP);
        assertEquals(1, first.verticalActions().jumpStarts());
        assertTrue(first.observation().y() > 0.0);

        var result = run.step(JUMP);
        assertEquals(1, result.verticalActions().jumpStarts());
        double previousY;
        do {
            previousY = result.observation().y();
            result = run.step(KEEP);
        } while (result.observation().y() > 1.4 || result.observation().y() >= previousY);
        assertTrue(result.observation().y() > 0.0, "expected a decision just before landing");
        assertEquals(1, result.verticalActions().jumpStarts(), "request made early in the jump expired");

        result = run.step(JUMP);
        assertEquals(2, result.verticalActions().jumpStarts(), "request made before landing was buffered");
        assertTrue(result.observation().y() > 0.0);
    }

    @Test
    void countsSlideStartsSeparatelyFromExtensions() {
        TrainingRun run = new TrainingRun(MIXED_ACTIONS, 61_000);
        assertEquals(new Player.VerticalActions(0, 1, 0), run.step(SLIDE).verticalActions());
        var result = run.step(SLIDE);
        assertEquals(new Player.VerticalActions(0, 1, 1), result.verticalActions());
        for (int decision = 0; decision < 6; decision++) {
            result = run.step(KEEP);
        }
        assertTrue(result.observation().sliding(), "extension still active after the original timer");
        assertFalse(run.step(KEEP).observation().sliding());
        assertEquals(new Player.VerticalActions(0, 2, 1), run.step(SLIDE).verticalActions());
    }

    @Test
    void wireKeepsLaneOnlyObservationsAndAcceptsMixedJumpAndSlide() throws Exception {
        var replies = wireReplies("""
                {"command":"reset","seed":"61000","course":"LANE_WEAVE"}
                {"command":"step","action":3}
                {"command":"reset","seed":"61000","course":"MIXED_ACTIONS"}
                {"command":"step","action":3}
                {"command":"reset","seed":"61000","course":"MIXED_ACTIONS"}
                {"command":"step","action":4}
                """);
        assertFalse(Json.getObject(replies.getFirst(), "observation").containsKey("obstacleTypes"));
        assertFalse(replies.getFirst().containsKey("verticalActions"));
        assertTrue(replies.get(1).containsKey("error"));
        assertTrue(Json.getObject(replies.get(2), "observation").containsKey("obstacleTypes"));
        var counts = Json.getObject(replies.get(2), "verticalActions");
        assertEquals(0, Json.getInt(counts, "jumpStarts", -1));
        assertEquals(0, Json.getInt(counts, "slideStarts", -1));
        assertEquals(0, Json.getInt(counts, "slideExtensions", -1));
        assertTrue(Json.getDouble(Json.getObject(replies.get(3), "observation"), "y", 0.0) > 0.0);
        assertEquals(1, Json.getInt(Json.getObject(replies.get(3), "verticalActions"), "jumpStarts", -1));
        assertEquals(0, Json.getInt(Json.getObject(replies.get(4), "verticalActions"), "jumpStarts", -1));
        assertTrue(Json.getBool(Json.getObject(replies.get(5), "observation"), "sliding", false));
        assertEquals(1, Json.getInt(Json.getObject(replies.get(5), "verticalActions"), "slideStarts", -1));
    }

    @Test
    void wireAcceptsOnlyWholeSecondsWithinTheReplayLimit() throws IOException {
        var replies = wireReplies("""
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":0}
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":1.5}
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":601}
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":"30"}
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":600}
                {"command":"reset","seed":"61000","course":"SINGLE_GATE","durationSeconds":1}
                {"command":"step","action":2}
                """ + "{\"command\":\"step\",\"action\":0}\n".repeat(9));
        assertTrue(replies.subList(0, 4).stream().allMatch(reply -> reply.containsKey("error")));
        assertFalse(replies.get(4).containsKey("error"));
        assertFalse(Json.getBool(replies.get(replies.size() - 2), "truncated", true));
        assertTrue(Json.getBool(replies.getLast(), "truncated", false));
        assertFalse(Json.getBool(replies.getLast(), "terminated", true));
        assertEquals(60, Json.getInt(replies.getLast(), "physicsTicks", -1));
    }

    @Test
    void fasterTrainingStartOffsetsOnlyTheSpeedCurve() throws IOException {
        var replies = wireReplies("""
                {"command":"reset","seed":"61000","course":"MIXED_ACTIONS","startSpeedSeconds":30}
                {"command":"step","action":0}
                {"command":"reset","seed":"61000","course":"MIXED_ACTIONS","startSpeedSeconds":60}
                {"command":"step","action":0}
                {"command":"replay"}
                {"command":"reset","seed":"61000","course":"MIXED_ACTIONS"}
                """);
        assertEquals(27.5, speed(replies.get(0)), 1e-9);
        assertEquals(0, Json.getInt(replies.get(0), "physicsTicks", -1));
        assertEquals(27.525, speed(replies.get(1)), 1e-9);
        assertEquals(6, Json.getInt(replies.get(1), "physicsTicks", -1));
        assertEquals(35.0, speed(replies.get(2)), 1e-9);
        assertEquals(35.0, speed(replies.get(3)), 1e-9);
        assertEquals(3.5, Json.getDouble(replies.get(3), "distanceMeters", -1), 1e-9);
        assertTrue(Json.getString(replies.get(4), "error", "").contains("startSpeedSeconds"));
        assertEquals(20.0, speed(replies.getLast()), 1e-9);
        assertEquals(0.0, TimeManager.getElapsedTime());
        assertEquals(Json.getList(Json.getObject(replies.getLast(), "observation"), "obstacleDistances"),
                Json.getList(Json.getObject(replies.getFirst(), "observation"), "obstacleDistances"));
    }

    @Test
    void wireValidatesTheTrainingSpeedOffset() throws IOException {
        var replies = wireReplies("""
                {"command":"reset","seed":"61000","startSpeedSeconds":-1}
                {"command":"reset","seed":"61000","startSpeedSeconds":61}
                {"command":"reset","seed":"61000","startSpeedSeconds":15.5}
                {"command":"reset","seed":"61000","startSpeedSeconds":"30"}
                {"command":"reset","seed":"61000","startSpeedSeconds":null}
                {"command":"reset","seed":"61000","startSpeedSeconds":0}
                """);
        assertTrue(replies.subList(0, 5).stream().allMatch(reply -> reply.containsKey("error")));
        assertEquals(20.0, speed(replies.getLast()), 1e-9);
    }

    @Test
    void transferModeAddsFiveActionObservationsWithoutChangingLaneCourses() throws IOException {
        for (TrainingCourse course : List.of(TrainingCourse.LANE_BLOCKS, TrainingCourse.LANE_WEAVE)) {
            assertEquals(1800, course.tickLimit());
            var replies = wireReplies("""
                    {"command":"reset","seed":"61000","course":"%s"}
                    {"command":"step","action":3}
                    {"command":"reset","seed":"61000","course":"%s","fiveActions":true}
                    {"command":"step","action":3}
                    {"command":"reset","seed":"61000","course":"%s","fiveActions":true}
                    {"command":"step","action":4}
                    """.formatted(course.name(), course.name(), course.name()));
            var defaultObservation = Json.getObject(replies.getFirst(), "observation");
            var transferObservation = Json.getObject(replies.get(2), "observation");
            assertFalse(defaultObservation.containsKey("obstacleTypes"));
            assertTrue(replies.get(1).containsKey("error"));
            assertEquals(defaultObservation.get("obstacleDistances"), transferObservation.get("obstacleDistances"));
            var types = Json.getList(transferObservation, "obstacleTypes");
            assertEquals(3, types.size());
            assertTrue(types.contains("LANE_BLOCK"));
            assertTrue(types.stream().allMatch(type -> type.equals("LANE_BLOCK") || type.equals("NONE")));
            assertTrue(Json.getDouble(Json.getObject(replies.get(3), "observation"), "y", 0.0) > 0.0);
            assertEquals(1, Json.getInt(Json.getObject(replies.get(3), "verticalActions"), "jumpStarts", -1));
            assertTrue(Json.getBool(Json.getObject(replies.get(5), "observation"), "sliding", false));
            assertEquals(1, Json.getInt(Json.getObject(replies.get(5), "verticalActions"), "slideStarts", -1));
        }
    }

    @Test
    void wireReportsTheCollisionReasonFromTheGame() throws IOException {
        var replies = wireReplies("""
                {"command":"reset","seed":"61000","course":"SINGLE_GATE"}
                """ + "{\"command\":\"step\",\"action\":0}\n".repeat(20));
        assertFalse(replies.getFirst().containsKey("collisionType"));
        var collision = replies.stream().filter(reply -> Json.getBool(reply, "terminated", false)).findFirst().orElseThrow();
        assertEquals("CHANGE_LANE", Json.getString(collision, "collisionType", ""));
        assertFalse(Json.getBool(collision, "truncated", true));
    }

    @Test
    void longCourseRetainsItsSeededPrefixAndReplaysPastThirtySeconds() {
        long seed = 61_000;
        int tickLimit = 7200;
        List<Gate> defaultGates = gates(seed);
        List<Gate> longGates = gates(MIXED_ACTIONS.obstacles(seed, tickLimit));
        assertEquals(defaultGates, longGates.subList(0, defaultGates.size()));
        assertTrue(longGates.size() > defaultGates.size());

        TrainingRun run = new TrainingRun(MIXED_ACTIONS, seed, tickLimit, false);
        TrainingRun.Result completed = complete(run, longGates);
        assertTrue(completed.truncated(), "collided at %.2f m".formatted(completed.distanceMeters()));
        assertEquals(tickLimit, completed.physicsTicks());
        assertTrue(completed.distanceMeters() > defaultGates.getLast().z());

        Replay replay = ReplayCodec.fromJson(ReplayCodec.toJson(run.replay()));
        ReplayPlayer.Result playback = ReplayPlayer.simulate(replay);
        assertEquals(tickLimit, playback.ticksSimulated());
        assertEquals(replay.header().finalScore(), playback.finalScore());
        assertEquals(replay.header().finalDistance(), playback.finalDistance());
        assertEquals(completed.distanceMeters(), playback.trace().at(tickLimit - 1).z());
    }

    private static long firstGateSeed(EntityType type) {
        for (long seed = 61_000; seed < 61_020; seed++) {
            if (gates(seed).getFirst().type() == type) {
                return seed;
            }
        }
        throw new AssertionError("No test seed starts at " + type);
    }

    private static List<Gate> gates(long seed) {
        return gates(MIXED_ACTIONS.obstacles(seed));
    }

    private static List<Gate> gates(List<EntitySpec> obstacles) {
        var byPosition = new TreeMap<Double, List<EntitySpec>>();
        obstacles.forEach(spec -> byPosition.computeIfAbsent(spec.relZ, z -> new ArrayList<>()).add(spec));
        List<Gate> gates = new ArrayList<>();
        byPosition.forEach((z, row) -> {
            EntityType type = row.getFirst().type;
            int openLane = type == EntityType.LANE_BLOCK ? -row.getFirst().lane - row.getLast().lane : 0;
            gates.add(new Gate(z, type, openLane));
        });
        return gates;
    }

    private static List<Map<String, Object>> wireReplies(String commands) throws IOException {
        var output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));
        return output.toString().lines().map(Json::parseObject).toList();
    }

    private static double speed(Map<String, Object> reply) {
        return Json.getDouble(Json.getObject(reply, "observation"), "speed", -1);
    }

    private static TrainingRun.Result complete(TrainingRun run, List<Gate> gates) {
        int gateIndex = 0;
        TrainingRun.Result result = run.initialState();
        while (!result.terminated() && !result.truncated()) {
            while (result.distanceMeters() >= gates.get(gateIndex).z() + gates.get(gateIndex).clearance()) {
                gateIndex++;
            }
            Gate gate = gates.get(gateIndex);
            double gap = gate.z() - gate.clearance() - result.distanceMeters();
            var observation = result.observation();
            int lane = observation.lane();
            var action = switch (gate.type()) {
                case LANE_BLOCK -> gate.openLane() < lane ? LEFT : gate.openLane() > lane ? RIGHT : KEEP;
                case JUMP_OBSTACLE -> gap <= 6.0 && observation.y() == 0.0 ? JUMP : KEEP;
                case SLIDE_OBSTACLE -> gap <= 4.4 && !observation.sliding() ? SLIDE : KEEP;
                default -> throw new IllegalStateException("Unexpected gate " + gate);
            };
            result = run.step(action);
        }
        return result;
    }
}
