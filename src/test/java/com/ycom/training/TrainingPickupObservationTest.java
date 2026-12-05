package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Coin;
import com.ycom.entity.EnergyDrink;
import com.ycom.entity.Magnet;
import com.ycom.entity.RandomItem;
import com.ycom.entity.RevivalCapsule;
import com.ycom.entity.Treadmill;
import com.ycom.util.Json;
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
}
