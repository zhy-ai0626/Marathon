package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayCodec;
import com.ycom.theme.ObstacleKit;
import com.ycom.theme.TrackTheme;
import com.ycom.util.Json;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Line-delimited JSON bridge for a Python environment. One command produces one reply. */
public final class TrainingServer {
    private static final int TICKS_PER_SECOND = (int) Math.round(1.0 / Config.FIXED_TIMESTEP_SECONDS);
    private static final int MAX_DURATION_SECONDS = Replay.MAX_DURATION_TICKS / TICKS_PER_SECOND;

    private TrainingRun run;

    public static void main(String[] args) throws IOException {
        com.ycom.resource.AudioManager.setSfxMuted(true);
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
             PrintWriter output = new PrintWriter(System.out, true, StandardCharsets.UTF_8)) {
            serve(input, output);
        }
    }

    static void serve(BufferedReader input, PrintWriter output) throws IOException {
        TrainingServer server = new TrainingServer();
        String line;
        while ((line = input.readLine()) != null) {
            Map<String, Object> response;
            try {
                response = server.handle(Json.parseObject(line));
            } catch (IllegalArgumentException | IllegalStateException ex) {
                String message = ex.getMessage();
                response = Map.of("error", message == null ? "Invalid command." : message);
            }
            // Json.write already escapes newlines inside string values.
            output.println(Json.write(response).replace("\n", ""));
        }
    }

    private Map<String, Object> handle(Map<String, Object> request) {
        return switch (Json.getString(request, "command", "")) {
            case "reset" -> reset(request);
            case "step" -> encode(activeRun().step(action(request.get("action"))), activeRun());
            case "replay" -> Map.of("replay", ReplayCodec.toJson(activeRun().replay()));
            default -> throw new IllegalArgumentException("Expected command reset, step, or replay.");
        };
    }

    private Map<String, Object> reset(Map<String, Object> request) {
        String seed = Json.getString(request, "seed", "");
        String courseName = Json.getString(request, "course", "LANE_BLOCKS");
        Object extendedObs = request.getOrDefault("extendedObs", false);
        if (!(extendedObs instanceof Boolean enableExtendedObs)) {
            throw new IllegalArgumentException("extendedObs must be a boolean.");
        }
        int ticksPerAction = wholeSeconds(request.getOrDefault("ticksPerAction", TrainingRun.TICKS_PER_ACTION),
                "ticksPerAction", 1, TrainingRun.TICKS_PER_ACTION);
        if ("ENDLESS".equals(courseName)) {
            Config.Difficulty difficulty = Config.Difficulty.valueOf(
                    Json.getString(request, "difficulty", Config.DEFAULT_DIFFICULTY.name()));
            int startSpeedSeconds = wholeSeconds(request.getOrDefault("startSpeedSeconds", 0), "startSpeedSeconds",
                    0, 180);
            int tickLimit = request.containsKey("durationSeconds")
                    ? wholeSeconds(request.get("durationSeconds"), "durationSeconds", 1, MAX_DURATION_SECONDS) * TICKS_PER_SECOND
                    : 120 * TICKS_PER_SECOND;
            Object pickupObs = request.getOrDefault("pickupObs", false);
            if (!(pickupObs instanceof Boolean enablePickupObs)) {
                throw new IllegalArgumentException("pickupObs must be a boolean.");
            }
            Object autoCapsuleRevive = request.getOrDefault("autoCapsuleRevive", false);
            if (!(autoCapsuleRevive instanceof Boolean enableAutoCapsuleRevive)) {
                throw new IllegalArgumentException("autoCapsuleRevive must be a boolean.");
            }
            Object useThemeKits = request.getOrDefault("useThemeKits", false);
            if (!(useThemeKits instanceof Boolean enableThemeKits)) {
                throw new IllegalArgumentException("useThemeKits must be a boolean.");
            }
            TrackTheme startTheme = request.containsKey("theme")
                    ? TrackTheme.valueOf(Json.getString(request, "theme", TrackTheme.CLASSIC_UKIYO_E.name()))
                    : TrackTheme.CLASSIC_UKIYO_E;
            ObstacleKit fixedKit = request.containsKey("obstacleKit")
                    ? ObstacleKit.valueOf(Json.getString(request, "obstacleKit", ObstacleKit.JAPANESE.name()))
                    : null;
            run = TrainingRun.forEndless(difficulty, Long.parseLong(seed), tickLimit, startSpeedSeconds,
                    enablePickupObs, enableAutoCapsuleRevive, enableExtendedObs, ticksPerAction,
                    enableThemeKits, startTheme, fixedKit);
            return encode(run.initialState(), run);
        }
        TrainingCourse course = TrainingCourse.valueOf(courseName);
        Object fiveActions = request.getOrDefault("fiveActions", false);
        if (!(fiveActions instanceof Boolean enableFiveActions)) {
            throw new IllegalArgumentException("fiveActions must be a boolean.");
        }
        int startSpeedSeconds = wholeSeconds(request.getOrDefault("startSpeedSeconds", 0), "startSpeedSeconds",
                0, TrainingRun.MAX_START_SPEED_SECONDS);
        int tickLimit = request.containsKey("durationSeconds")
                ? wholeSeconds(request.get("durationSeconds"), "durationSeconds", 1, MAX_DURATION_SECONDS) * TICKS_PER_SECOND
                : course.tickLimit();
        run = new TrainingRun(course, Long.parseLong(seed), tickLimit, enableFiveActions, startSpeedSeconds,
                enableExtendedObs, ticksPerAction);
        return encode(run.initialState(), run);
    }

    private static int wholeSeconds(Object value, String field, int min, int max) {
        if (!(value instanceof Number seconds) || seconds.doubleValue() != seconds.intValue()
                || seconds.intValue() < min || seconds.intValue() > max) {
            throw new IllegalArgumentException(field + " must be an integer from " + min + " through " + max + ".");
        }
        return seconds.intValue();
    }

    private TrainingRun activeRun() {
        if (run == null) {
            throw new IllegalStateException("Reset before starting an episode.");
        }
        return run;
    }

    private static TrainingRun.Action action(Object value) {
        if (!(value instanceof Number number) || number.doubleValue() != number.intValue()) {
            throw new IllegalArgumentException("Action must be an integer from 0 through 4.");
        }
        return switch (number.intValue()) {
            case 0 -> TrainingRun.Action.KEEP;
            case 1 -> TrainingRun.Action.LEFT;
            case 2 -> TrainingRun.Action.RIGHT;
            case 3 -> TrainingRun.Action.JUMP;
            case 4 -> TrainingRun.Action.SLIDE;
            default -> throw new IllegalArgumentException("Action must be an integer from 0 through 4.");
        };
    }

    private static Map<String, Object> encode(TrainingRun.Result result, TrainingRun run) {
        TrainingRun.Observation obs = result.observation();
        Map<String, Object> observation = new LinkedHashMap<>();
        observation.put("x", obs.x());
        observation.put("lane", obs.lane());
        observation.put("speed", obs.speed());
        observation.put("obstacleDistances", obs.obstacleDistances());
        Map<String, Object> reply = new LinkedHashMap<>();
        reply.put("observation", observation);
        reply.put("reward", result.reward());
        reply.put("terminated", result.terminated());
        reply.put("truncated", result.truncated());
        reply.put("physicsTicks", result.physicsTicks());
        reply.put("distanceMeters", result.distanceMeters());
        reply.put("score", run.score());
        if (result.collisionType() != null) {
            reply.put("collisionType", result.collisionType());
        }
        if (!obs.obstacleTypes().isEmpty()) {
            observation.put("y", obs.y());
            observation.put("sliding", obs.sliding());
            observation.put("obstacleTypes", obs.obstacleTypes());
            var counts = result.verticalActions();
            reply.put("verticalActions", Map.of("jumpStarts", counts.jumpStarts(),
                    "slideStarts", counts.slideStarts(), "slideExtensions", counts.slideExtensions()));
        }
        TrainingRun.PickupObservation pickups = obs.pickups();
        if (pickups != null) {
            Map<String, Object> pickupMap = new LinkedHashMap<>();
            pickupMap.put("coinDistances", pickups.coinDistances());
            pickupMap.put("coinCounts30m", pickups.coinCounts30m());
            pickupMap.put("coinHigh", pickups.coinHigh());
            pickupMap.put("itemDistances", pickups.itemDistances());
            pickupMap.put("itemTypes", pickups.itemTypes());
            pickupMap.put("magnetRemaining", pickups.magnetRemaining());
            pickupMap.put("boostRemaining", pickups.boostRemaining());
            pickupMap.put("multiplierRemaining", pickups.multiplierRemaining());
            pickupMap.put("baseSpeed", pickups.baseSpeed());
            pickupMap.put("capsules", pickups.capsules());
            observation.put("pickups", pickupMap);
            reply.put("coins", run.coins());
            reply.put("runCoinsEarned", run.runCoinsEarned());
            reply.put("pickups", run.pickupCounts());
            reply.put("revives", run.revives());
            reply.put("firstDeathDistanceMeters", run.firstDeathDistanceMeters());
        } else if (run.revives() > 0) {
            reply.put("revives", run.revives());
            reply.put("firstDeathDistanceMeters", run.firstDeathDistanceMeters());
        }
        TrainingRun.ExtendedObservation extended = obs.extended();
        if (extended != null) {
            Map<String, Object> extMap = new LinkedHashMap<>();
            extMap.put("obstacleTailDistances", extended.obstacleTailDistances());
            extMap.put("secondObstacleDistances", extended.secondObstacleDistances());
            extMap.put("secondObstacleTypes", extended.secondObstacleTypes());
            extMap.put("velocityY", extended.velocityY());
            extMap.put("slideRemaining", extended.slideRemaining());
            extMap.put("floorY", extended.floorY());
            observation.put("extended", extMap);
        }
        return reply;
    }
}
