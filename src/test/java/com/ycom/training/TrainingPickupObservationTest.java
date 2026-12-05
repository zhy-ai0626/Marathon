package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Coin;
import com.ycom.entity.EnergyDrink;
import com.ycom.entity.Magnet;
import com.ycom.entity.Obstacle;
import com.ycom.entity.RandomItem;
import com.ycom.entity.RevivalCapsule;
import com.ycom.entity.Treadmill;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrainingPickupObservationTest {

    @AfterEach
    void resetTime() {
        TimeManager.reset();
    }

    @Test
    void sameSeedProducesDeterministicPickupObservations() {
        TrainingRun.Action[] actions = {
                TrainingRun.Action.KEEP, TrainingRun.Action.LEFT, TrainingRun.Action.JUMP,
                TrainingRun.Action.RIGHT, TrainingRun.Action.SLIDE
        };

        TrainingRun first = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 84001L, 600, 0, true);
        List<TrainingRun.Result> firstResults = new java.util.ArrayList<>();
        firstResults.add(first.initialState());
        for (int i = 0; i < 20 && !firstResults.getLast().terminated() && !firstResults.getLast().truncated(); i++) {
            firstResults.add(first.step(actions[i % actions.length]));
        }
        int firstCoins = first.runCoinsEarned();
        Map<String, Integer> firstPickups = first.pickupCounts();

        TrainingRun second = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 84001L, 600, 0, true);
        TrainingRun.Result r2 = second.initialState();
        assertEquals(firstResults.getFirst().observation(), r2.observation());
        for (int i = 1; i < firstResults.size(); i++) {
            r2 = second.step(actions[(i - 1) % actions.length]);
            assertEquals(firstResults.get(i).observation(), r2.observation());
        }
        assertEquals(firstCoins, second.runCoinsEarned());
        assertEquals(firstPickups, second.pickupCounts());
    }

    @Test
    void pickupAndCoinCountsMatchGameSessionAndExposeHighCoinFlag() throws IOException {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 999999L, 600, 0, true);
        var session = run.session();

        session.addWorldObject(new Coin(0.0, Config.DEFAULT_COIN_Y, 1.5));
        session.addWorldObject(new Coin(-Config.LANE_WIDTH, 3.3, 22.0));
        session.addWorldObject(new Magnet(0.0, Config.DEFAULT_MAGNET_Y, 4.5));
        session.addWorldObject(new EnergyDrink(0.0, Config.DEFAULT_ENERGY_DRINK_Y, 6.5));
        session.addWorldObject(new Treadmill(0.0, Config.DEFAULT_TREADMILL_Y, 8.5));
        session.addWorldObject(new RevivalCapsule(0.0, Config.DEFAULT_REVIVAL_CAPSULE_Y, 10.5));
        session.addWorldObject(new RandomItem(0.0, Config.DEFAULT_RANDOM_ITEM_Y, 12.5));

        TrainingRun.Result afterFirstStep = run.step(TrainingRun.Action.KEEP);
        assertNotNull(afterFirstStep.observation().pickups());
        assertTrue(afterFirstStep.observation().pickups().coinHigh().get(0));
        assertFalse(afterFirstStep.observation().pickups().coinHigh().get(1));
        assertEquals("MAGNET", afterFirstStep.observation().pickups().itemTypes().get(1));

        for (int i = 0; i < 6; i++) {
            run.step(TrainingRun.Action.KEEP);
        }
        assertEquals(session.coins(), run.coins());
        assertEquals(session.runCoinsEarned(), run.runCoinsEarned());
        assertEquals(session.pickupCounts(), run.pickupCounts());
        assertTrue(run.runCoinsEarned() >= 1);
        assertTrue(run.pickupCounts().get("MAGNET") >= 1);
        assertTrue(run.pickupCounts().get("ENERGY_DRINK") >= 1);
        assertTrue(run.pickupCounts().get("TREADMILL") >= 1);
        assertTrue(run.pickupCounts().get("REVIVAL_CAPSULE") >= 1);
        assertTrue(run.pickupCounts().get("RANDOM_ITEM") >= 1);

        String commands = """
                {"command":"reset","seed":"80000","course":"ENDLESS","difficulty":"MEDIUM","durationSeconds":10,"pickupObs":true}
                {"command":"step","action":0}
                """;
        StringWriter output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));
        var replies = output.toString().lines().map(Json::parseObject).toList();
        assertEquals(2, replies.size());
        Map<String, Object> reply = replies.get(1);
        assertTrue(reply.containsKey("coins"));
        assertTrue(reply.containsKey("runCoinsEarned"));
        assertTrue(reply.containsKey("pickups"));
        assertTrue(reply.containsKey("revives"));
        assertEquals(0, Json.getInt(reply, "revives", -1));
        assertNotNull(Json.getObject(reply, "observation").get("pickups"));
    }

    @Test
    void disabledPickupObsPreservesLegacyServerOutputByteForByte() throws IOException {
        for (String courseCmd : List.of(
                "{\"command\":\"reset\",\"seed\":\"42\",\"course\":\"LANE_BLOCKS\"}",
                "{\"command\":\"reset\",\"seed\":\"42\",\"course\":\"MIXED_ACTIONS\"}",
                "{\"command\":\"reset\",\"seed\":\"80000\",\"course\":\"ENDLESS\",\"difficulty\":\"MEDIUM\",\"durationSeconds\":10}",
                "{\"command\":\"reset\",\"seed\":\"80000\",\"course\":\"ENDLESS\",\"difficulty\":\"MEDIUM\",\"durationSeconds\":10,\"pickupObs\":false}"
        )) {
            StringWriter output = new StringWriter();
            String commands = courseCmd + "\n{\"command\":\"step\",\"action\":0}\n";
            TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));
            for (String line : output.toString().lines().toList()) {
                Map<String, Object> reply = Json.parseObject(line);
                assertFalse(reply.containsKey("coins"));
                assertFalse(reply.containsKey("runCoinsEarned"));
                assertFalse(reply.containsKey("pickups"));
                assertFalse(reply.containsKey("revives"));
                assertFalse(Json.getObject(reply, "observation").containsKey("pickups"));
            }
        }

        TrainingRun off = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 80001L, 600, 0, false);
        assertNull(off.initialState().observation().pickups());
        List<TrainingRun.Result> offResults = new java.util.ArrayList<>();
        List<Integer> offScores = new java.util.ArrayList<>();
        for (int i = 0; i < 30; i++) {
            TrainingRun.Action action = (i % 5 == 2) ? TrainingRun.Action.LEFT : TrainingRun.Action.KEEP;
            TrainingRun.Result res = off.step(action);
            offResults.add(res);
            offScores.add(off.score());
            if (res.terminated() || res.truncated()) {
                break;
            }
        }

        TrainingRun on = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 80001L, 600, 0, true);
        assertNotNull(on.initialState().observation().pickups());
        for (int i = 0; i < offResults.size(); i++) {
            TrainingRun.Action action = (i % 5 == 2) ? TrainingRun.Action.LEFT : TrainingRun.Action.KEEP;
            TrainingRun.Result rOn = on.step(action);
            TrainingRun.Result rOff = offResults.get(i);
            assertEquals(rOff.distanceMeters(), rOn.distanceMeters(), 1e-9);
            assertEquals(offScores.get(i), on.score());
            assertEquals(rOff.physicsTicks(), rOn.physicsTicks());
            assertEquals(rOff.observation().obstacleDistances(), rOn.observation().obstacleDistances());
            assertEquals(rOff.observation().obstacleTypes(), rOn.observation().obstacleTypes());
        }
    }

    @Test
    void baseSpeedRemainsStableDuringBoost() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 999998L, 600, 0, true);
        run.session().addWorldObject(new EnergyDrink(0.0, Config.DEFAULT_ENERGY_DRINK_Y, 1.5));

        TrainingRun.Result afterPickup = run.step(TrainingRun.Action.KEEP);
        TrainingRun.PickupObservation pickups = afterPickup.observation().pickups();
        assertNotNull(pickups);
        assertTrue(pickups.boostRemaining() > 0.0, "boostRemaining should be positive after EnergyDrink");
        double expectedBaseSpeed = Config.BASE_SPEED * TimeManager.getDifficultyTimeScale();
        assertEquals(expectedBaseSpeed, pickups.baseSpeed(), 1e-6);
        assertTrue(afterPickup.observation().speed() > pickups.baseSpeed() + 5.0,
                "actual speed should spike during boost while baseSpeed tracks difficulty curve");
    }

    @Test
    void autoCapsuleReviveConsumesCapsuleDeductsOneRewardRecordsFirstDeathAndCapsAtOneRevive() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 999997L, 3600, 0, true, true);
        var session = run.session();

        session.addWorldObject(new RevivalCapsule(0.0, Config.DEFAULT_REVIVAL_CAPSULE_Y, 2.0));
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            session.addWorldObject(new Obstacle(lane * Config.LANE_WIDTH, 0.0, 11.0,
                    Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                    Color.DARKRED, Obstacle.AvoidMethod.CHANGE_LANE));
        }

        TrainingRun.Result state = run.initialState();
        boolean sawRevivePenalty = false;
        double firstDeathZ = -1.0;
        for (int step = 0; step < 30 && !state.terminated(); step++) {
            state = run.step(TrainingRun.Action.KEEP);
            if (run.revives() == 1 && firstDeathZ < 0.0) {
                firstDeathZ = run.firstDeathDistanceMeters();
                assertFalse(state.terminated(), "first fatal hit while holding capsule must trigger revive");
                assertTrue(state.reward() < 0.0, "revive step must deduct 1.0 reward, got " + state.reward());
                sawRevivePenalty = true;
            }
        }
        assertTrue(sawRevivePenalty, "expected capsule revive to trigger");
        assertEquals(1, run.revives());
        assertEquals(0, session.capsules());

        // Step until past the 5s invincibility window while holding a second capsule; second hit must terminate.
        boolean spawnedSecondWall = false;
        for (int step = 0; step < 120 && !state.terminated(); step++) {
            if (step == 35) {
                session.addWorldObject(new RevivalCapsule(0.0, Config.DEFAULT_REVIVAL_CAPSULE_Y,
                        session.player().getZ() + 2.0));
            }
            if (!session.player().isReviveInvincible() && !spawnedSecondWall && session.player().revivalCount() >= 1) {
                double wallZ = session.player().getZ() + 4.0;
                for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
                    session.addWorldObject(new Obstacle(lane * Config.LANE_WIDTH, 0.0, wallZ,
                            Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                            Color.DARKRED, Obstacle.AvoidMethod.CHANGE_LANE));
                }
                spawnedSecondWall = true;
            }
            state = run.step(TrainingRun.Action.KEEP);
        }
        assertTrue(state.terminated(), "second fatal collision must terminate (max 1 revive per run)");
        assertEquals(1, run.revives());
        assertEquals(firstDeathZ, run.firstDeathDistanceMeters(), 1e-6);
        assertTrue(state.distanceMeters() > firstDeathZ + 10.0);
    }

    @Test
    void autoCapsuleReviveReplayReproducesScoreDistanceAndTicksExactly() {
        TrainingRun run = TrainingRun.forEndless(Config.Difficulty.MEDIUM, 85026L, 3600, 0, true, true);
        TrainingRun.Result state = run.initialState();
        while (!state.terminated() && !state.truncated()) {
            state = run.step(simpleRuleAction(state.observation()));
        }
        assertEquals(1, run.revives());
        assertTrue(state.distanceMeters() > run.firstDeathDistanceMeters() + 5.0);

        Replay replay = run.replay();
        assertTrue(replay.events().stream().anyMatch(e -> e.action() == Replay.Action.REVIVE_CAPSULE));
        Replay decoded = ReplayCodec.fromJson(ReplayCodec.toJson(replay));
        ReplayPlayer.Result playback = ReplayPlayer.simulate(decoded);
        assertEquals(replay.header().durationTicks(), playback.ticksSimulated());
        assertEquals(replay.header().finalScore(), playback.finalScore());
        assertEquals(replay.header().finalDistance(), playback.finalDistance());
    }

    @Test
    void trainingServerAcceptsAutoCapsuleReviveAndRejectsInvalidType() throws IOException {
        String commands = """
                {"command":"reset","seed":"85026","course":"ENDLESS","difficulty":"MEDIUM","durationSeconds":10,"pickupObs":true,"autoCapsuleRevive":true}
                {"command":"step","action":0}
                {"command":"reset","seed":"85026","course":"ENDLESS","autoCapsuleRevive":"yes"}
                """;
        StringWriter output = new StringWriter();
        TrainingServer.serve(new BufferedReader(new StringReader(commands)), new PrintWriter(output));
        var replies = output.toString().lines().map(Json::parseObject).toList();
        assertEquals(3, replies.size());
        assertTrue(replies.get(1).containsKey("firstDeathDistanceMeters"));
        assertTrue(replies.get(2).containsKey("error"));
    }

    private static TrainingRun.Action simpleRuleAction(TrainingRun.Observation obs) {
        int current = obs.lane() + 1;
        String type = obs.obstacleTypes().get(current);
        double gap = obs.obstacleDistances().get(current);
        if ("JUMP_OBSTACLE".equals(type)) {
            return (gap > 0 && gap <= 6.0 && obs.y() <= 1e-6 && !obs.sliding())
                    ? TrainingRun.Action.JUMP : TrainingRun.Action.KEEP;
        }
        if ("SLIDE_OBSTACLE".equals(type)) {
            return (gap > 0 && gap <= 4.4 && obs.y() <= 1e-6 && !obs.sliding())
                    ? TrainingRun.Action.SLIDE : TrainingRun.Action.KEEP;
        }
        double speed = obs.speed();
        double rem = Math.abs(obs.lane() * 4.0 - obs.x()) / 4.0;
        if (gap > speed * (0.55 + 0.10 * rem)) {
            return TrainingRun.Action.KEEP;
        }
        int best = current;
        double bestDist = -1.0;
        for (int t = 0; t < 3; t++) {
            int turns = Math.abs(t - current);
            double d = obs.obstacleDistances().get(t);
            if (turns == 0 || d <= speed * (0.25 + 0.12 * turns)) {
                continue;
            }
            if (turns == 2 && obs.obstacleDistances().get(1) <= speed * 0.25) {
                continue;
            }
            if (d > bestDist) {
                bestDist = d;
                best = t;
            }
        }
        if (best < current) return TrainingRun.Action.LEFT;
        if (best > current) return TrainingRun.Action.RIGHT;
        return TrainingRun.Action.KEEP;
    }
}
