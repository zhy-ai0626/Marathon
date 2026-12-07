package com.ycom.ai;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.GameObject;
import com.ycom.entity.MovingObstacle;
import com.ycom.entity.Obstacle;
import com.ycom.entity.Player;
import com.ycom.entity.RollingObstacle;
import com.ycom.entity.SwingingObstacle;
import com.ycom.entity.VerticalGateObstacle;
import com.ycom.system.GameSession;
import com.ycom.training.TrainingRun;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/**
 * Shared live-world observation collector and 122-dim Endless v3 feature encoder.
 *
 * <p>Used both by {@link TrainingRun} during headless Python training/evaluation
 * and by {@link AiActionInput} during pure-Java in-game inference so there is
 * zero observation drift between training and deployment.</p>
 */
public final class EndlessV3Observer {

    public static final int INPUT_SIZE = 122;
    public static final int ACTION_COUNT = 5;
    public static final double OBSERVATION_RANGE_METERS = TrainingRun.OBSERVATION_RANGE_METERS;
    public static final double COIN_COUNT_WINDOW_METERS = TrainingRun.COIN_COUNT_WINDOW_METERS;

    private static final String[] OBSTACLE_TYPES = {
            "NONE", "LANE_BLOCK", "JUMP_OBSTACLE", "SLIDE_OBSTACLE"
    };
    private static final String[] PICKUP_ITEM_TYPES = {
            "MAGNET", "ENERGY_DRINK", "TREADMILL", "REVIVAL_CAPSULE", "RANDOM_ITEM"
    };
    private static final double MAGNET_DURATION_SECONDS = 10.0;
    private static final double BOOST_DURATION_SECONDS = 3.0;
    private static final double MULTIPLIER_DURATION_SECONDS = 10.0;

    private EndlessV3Observer() {}

    /** Observes a live {@link GameSession} with v3 extended features and pickups enabled. */
    public static TrainingRun.Observation observeLiveSession(GameSession session) {
        return observeLiveSession(session, true, true, true);
    }

    /** Observes a live {@link GameSession} with caller-controlled optional blocks. */
    public static TrainingRun.Observation observeLiveSession(GameSession session, boolean fiveActions,
                                                             boolean pickupObs, boolean extendedObs) {
        Player player = session.player();
        double playerFront = player.getZ() + player.getDepth() / 2.0;
        double playerRear = player.getZ() - player.getDepth() / 2.0;
        List<Double> distances = new ArrayList<>(List.of(
                OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS));
        List<String> types = fiveActions ? new ArrayList<>(List.of("NONE", "NONE", "NONE")) : List.of();
        List<Double> tailDistances = extendedObs ? new ArrayList<>(List.of(0.0, 0.0, 0.0)) : null;
        List<Double> secondDistances = extendedObs
                ? new ArrayList<>(List.of(OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS))
                : null;
        List<String> secondTypes = extendedObs ? new ArrayList<>(List.of("NONE", "NONE", "NONE")) : null;

        observeLiveWorld(session, player, playerFront, playerRear, fiveActions, extendedObs,
                distances, types, tailDistances, secondDistances, secondTypes);

        TrainingRun.PickupObservation pickups = pickupObs
                ? observePickups(session, playerFront, playerRear)
                : null;
        TrainingRun.ExtendedObservation extended = extendedObs
                ? new TrainingRun.ExtendedObservation(
                        List.copyOf(tailDistances),
                        List.copyOf(secondDistances),
                        List.copyOf(secondTypes),
                        player.velocityY(),
                        player.slideRemainingSeconds(),
                        player.floorY())
                : null;
        return new TrainingRun.Observation(
                player.getX(),
                player.lane(),
                Config.BASE_SPEED * TimeManager.getWorldRate(),
                List.copyOf(distances),
                player.getY(),
                player.isSliding(),
                List.copyOf(types),
                pickups,
                extended);
    }

    /** Scans live obstacles in {@code session} and populates nearest/second-nearest per-lane summaries. */
    public static void observeLiveWorld(GameSession session, Player player, double playerFront, double playerRear,
                                        boolean fiveActions, boolean extendedObs,
                                        List<Double> distances, List<String> types,
                                        List<Double> tailDistances, List<Double> secondDistances,
                                        List<String> secondTypes) {
        for (GameObject obj : session.worldObjects()) {
            if (!obj.isActive() || !(obj instanceof Obstacle obs)) {
                continue;
            }
            Obstacle.AvoidMethod method = obs.avoidMethod();
            if (method == Obstacle.AvoidMethod.RAMP) {
                continue;
            }
            if (method == Obstacle.AvoidMethod.CONTAINER && isContainerPassable(session, obs, player, playerFront)) {
                continue;
            }
            double halfDepth = obs.getDepth() / 2.0;
            if (obs.getZ() + halfDepth <= playerRear) {
                continue;
            }
            double distance = Math.max(0.0, obs.getZ() - halfDepth - playerFront);
            if (distance >= OBSERVATION_RANGE_METERS) {
                continue;
            }
            double tailDistance = Math.max(0.0, obs.getZ() + halfDepth - playerRear);
            String mappedType = switch (method) {
                case JUMP -> "JUMP_OBSTACLE";
                case SLIDE -> "SLIDE_OBSTACLE";
                case CHANGE_LANE, CONTAINER -> "LANE_BLOCK";
                case RAMP -> "NONE";
            };
            if (obs instanceof MovingObstacle moving) {
                recordSweepingObstacle(moving, playerFront, playerRear, distance, tailDistance, mappedType,
                        moving::predictXAfterWorldTime, fiveActions, extendedObs,
                        distances, types, tailDistances, secondDistances, secondTypes);
                continue;
            }
            if (obs instanceof SwingingObstacle swinging) {
                recordSweepingObstacle(swinging, playerFront, playerRear, distance, tailDistance, mappedType,
                        swinging::xAfter, fiveActions, extendedObs,
                        distances, types, tailDistances, secondDistances, secondTypes);
                continue;
            }
            if (obs instanceof VerticalGateObstacle gate) {
                double enterWorldT = Math.max(0.0, (gate.getZ() - halfDepth - playerFront) / Config.BASE_SPEED);
                double exitWorldT = Math.max(enterWorldT, (gate.getZ() + halfDepth - playerRear) / Config.BASE_SPEED);
                boolean blocksWindow = false;
                int samples = 5;
                for (int s = 0; s <= samples; s++) {
                    double dt = enterWorldT + (exitWorldT - enterWorldT) * s / samples;
                    if (gate.willBlockAfter(dt)) {
                        blocksWindow = true;
                        break;
                    }
                }
                if (!blocksWindow) {
                    continue;
                }
            }
            double obsDistance = distance;
            double obsTailDistance = tailDistance;
            if (obs instanceof RollingObstacle) {
                double scale = Config.BASE_SPEED / (Config.BASE_SPEED + RollingObstacle.ROLL_SPEED);
                obsDistance = distance * scale;
                obsTailDistance = tailDistance * scale;
            }
            double laneTolerance = Math.max(Config.LANE_WIDTH / 2.0, (obs.getWidth() + Config.PLAYER_WIDTH) / 2.0);
            for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
                if (Math.abs(obs.getX() - lane * Config.LANE_WIDTH) <= laneTolerance) {
                    recordLaneObstacle(lane - Config.MIN_LANE, obsDistance, obsTailDistance, mappedType,
                            fiveActions, extendedObs, distances, types, tailDistances, secondDistances, secondTypes);
                }
            }
        }
    }

    /** Inserts an obstacle entry into Top-1 / Top-2 per-lane tracking arrays. */
    public static void recordLaneObstacle(int laneIndex, double distance, double tailDistance, String typeName,
                                          boolean fiveActions, boolean extendedObs,
                                          List<Double> distances, List<String> types,
                                          List<Double> tailDistances, List<Double> secondDistances,
                                          List<String> secondTypes) {
        double firstDist = distances.get(laneIndex);
        if (distance < firstDist) {
            if (extendedObs) {
                secondDistances.set(laneIndex, firstDist);
                secondTypes.set(laneIndex, firstDist < OBSERVATION_RANGE_METERS && fiveActions
                        ? types.get(laneIndex) : "NONE");
                tailDistances.set(laneIndex, tailDistance);
            }
            distances.set(laneIndex, distance);
            if (fiveActions) {
                types.set(laneIndex, typeName);
            }
        } else if (extendedObs && distance < secondDistances.get(laneIndex)) {
            secondDistances.set(laneIndex, distance);
            secondTypes.set(laneIndex, typeName);
        }
    }

    /** Collects nearest coins, items, and active power-up timers from a live session. */
    public static TrainingRun.PickupObservation observePickups(GameSession session, double playerFront, double playerRear) {
        List<Double> coinDistances = new ArrayList<>(List.of(
                OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS));
        List<Integer> coinCounts30m = new ArrayList<>(List.of(0, 0, 0));
        List<Boolean> coinHigh = new ArrayList<>(List.of(false, false, false));
        List<Double> itemDistances = new ArrayList<>(List.of(
                OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS));
        List<String> itemTypes = new ArrayList<>(List.of("NONE", "NONE", "NONE"));

        for (GameObject obj : session.worldObjects()) {
            if (!obj.isActive()) {
                continue;
            }
            GameObject.ObjectKind kind = obj.kind();
            if (kind == GameObject.ObjectKind.PLAYER || kind == GameObject.ObjectKind.OBSTACLE) {
                continue;
            }
            double halfDepth = obj.getDepth() / 2.0;
            if (obj.getZ() + halfDepth <= playerRear) {
                continue;
            }
            double distance = Math.max(0.0, obj.getZ() - halfDepth - playerFront);
            if (distance >= OBSERVATION_RANGE_METERS) {
                continue;
            }
            int lane = Math.max(Config.MIN_LANE, Math.min(Config.MAX_LANE,
                    (int) Math.round(obj.getX() / Config.LANE_WIDTH)));
            int laneIndex = lane - Config.MIN_LANE;
            if (kind == GameObject.ObjectKind.COIN) {
                if (distance <= COIN_COUNT_WINDOW_METERS) {
                    coinCounts30m.set(laneIndex, coinCounts30m.get(laneIndex) + 1);
                }
                if (distance < coinDistances.get(laneIndex)) {
                    coinDistances.set(laneIndex, distance);
                    coinHigh.set(laneIndex, obj.getY() >= Config.PLAYER_STANDING_HEIGHT);
                }
            } else {
                if (distance < itemDistances.get(laneIndex)) {
                    itemDistances.set(laneIndex, distance);
                    itemTypes.set(laneIndex, kind.name());
                }
            }
        }

        double magnetRemaining = session.effectRemainingSeconds("magnet");
        double boostRemaining = session.effectRemainingSeconds("boost");
        double multiplierRemaining = session.effectRemainingSeconds("score_multiplier");
        double baseSpeed = Config.BASE_SPEED * TimeManager.getDifficultyTimeScale();
        return new TrainingRun.PickupObservation(
                List.copyOf(coinDistances),
                List.copyOf(coinCounts30m),
                List.copyOf(coinHigh),
                List.copyOf(itemDistances),
                List.copyOf(itemTypes),
                magnetRemaining,
                boostRemaining,
                multiplierRemaining,
                baseSpeed,
                session.capsules());
    }

    /** Encodes a live {@link GameSession} directly into the 122-float v3 feature vector. */
    public static float[] encodeSession(GameSession session, int prevAction) {
        return encode(observeLiveSession(session), prevAction);
    }

    /**
     * Encodes an {@link TrainingRun.Observation} into the exact 122-float vector expected by
     * {@code ai/dqn.py#encode_observation_v3}.
     */
    public static float[] encode(TrainingRun.Observation obs, int prevAction) {
        float[] f = new float[INPUT_SIZE];
        int idx = 0;

        int lane = obs.lane();
        double speed = obs.speed();
        List<Double> distances = obs.obstacleDistances();
        List<String> obsTypes = (obs.obstacleTypes() == null || obs.obstacleTypes().isEmpty())
                ? List.of("NONE", "NONE", "NONE") : obs.obstacleTypes();
        double y = obs.y();
        boolean sliding = obs.sliding();
        TrainingRun.ExtendedObservation ext = obs.extended();
        List<Double> tails = ext != null ? ext.obstacleTailDistances() : List.of(0.0, 0.0, 0.0);
        List<Double> dists2 = ext != null ? ext.secondObstacleDistances()
                : List.of(OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS);
        List<String> types2 = ext != null ? ext.secondObstacleTypes() : List.of("NONE", "NONE", "NONE");
        double velY = ext != null ? ext.velocityY() : 0.0;
        double slideRem = ext != null ? ext.slideRemaining() : 0.0;
        double floorY = ext != null ? ext.floorY() : 0.0;
        TrainingRun.PickupObservation p = obs.pickups();
        double baseSpeed = p != null ? p.baseSpeed() : speed;
        boolean grounded = Math.abs(y - floorY) <= 0.05;
        boolean onElevated = floorY > 0.05;
        double ttcWindow = Math.max(speed * 0.60, 1.0);

        // 1. Global player state + prev_action (18 dims)
        f[idx++] = (float) (obs.x() / 4.0);
        f[idx++] = lane == -1 ? 1.0f : 0.0f;
        f[idx++] = lane == 0 ? 1.0f : 0.0f;
        f[idx++] = lane == 1 ? 1.0f : 0.0f;
        f[idx++] = (float) (speed / 35.0);
        f[idx++] = (float) (baseSpeed / 35.0);
        f[idx++] = (float) (y / 3.3);
        f[idx++] = (float) (velY / 20.0);
        f[idx++] = (float) (floorY / 3.3);
        f[idx++] = grounded ? 1.0f : 0.0f;
        f[idx++] = sliding ? 1.0f : 0.0f;
        f[idx++] = (float) Math.min(slideRem / 0.75, 1.0);
        f[idx++] = onElevated ? 1.0f : 0.0f;
        for (int a = 0; a < ACTION_COUNT; a++) {
            f[idx++] = prevAction == a ? 1.0f : 0.0f;
        }

        // 2. Absolute 3-lane Top-1 & Top-2 obstacle block (3 * 13 = 39 dims)
        for (int i = 0; i < 3; i++) {
            double d1 = distances.get(i);
            double d2 = dists2.get(i);
            String t1 = obsTypes.get(i);
            String t2 = types2.get(i);
            f[idx++] = (float) Math.min(d1 / 60.0, 1.0);
            f[idx++] = (float) Math.min(d1 / 15.0, 1.0);
            f[idx++] = (float) Math.min(d1 / ttcWindow, 1.0);
            f[idx++] = (float) Math.min(tails.get(i) / 15.0, 1.0);
            for (String cat : OBSTACLE_TYPES) {
                f[idx++] = cat.equals(t1) ? 1.0f : 0.0f;
            }
            f[idx++] = (float) Math.min(d2 / 60.0, 1.0);
            for (String cat : OBSTACLE_TYPES) {
                f[idx++] = cat.equals(t2) ? 1.0f : 0.0f;
            }
        }

        // 3. Ego-centric relative 3-slot summary: current (0), left (-1), right (+1) (3 * 11 = 33 dims)
        int curIdx = lane + 1;
        int[] offsets = {0, -1, 1};
        for (int offset : offsets) {
            int target = curIdx + offset;
            if (target >= 0 && target < 3) {
                double d1 = distances.get(target);
                double d2 = dists2.get(target);
                String t1 = obsTypes.get(target);
                String t2 = types2.get(target);
                f[idx++] = 1.0f;
                f[idx++] = (float) Math.min(d1 / 15.0, 1.0);
                f[idx++] = (float) Math.min(d1 / ttcWindow, 1.0);
                f[idx++] = (float) Math.min(tails.get(target) / 15.0, 1.0);
                for (String cat : OBSTACLE_TYPES) {
                    f[idx++] = cat.equals(t1) ? 1.0f : 0.0f;
                }
                f[idx++] = (float) Math.min(d2 / 30.0, 1.0);
                f[idx++] = "LANE_BLOCK".equals(t2) ? 1.0f : 0.0f;
                f[idx++] = ("JUMP_OBSTACLE".equals(t2) || "SLIDE_OBSTACLE".equals(t2)) ? 1.0f : 0.0f;
            } else {
                f[idx++] = 0.0f;
                f[idx++] = 0.0f;
                f[idx++] = 0.0f;
                f[idx++] = 1.0f;
                f[idx++] = 0.0f;
                f[idx++] = 1.0f;  // out-of-bounds wall = LANE_BLOCK
                f[idx++] = 0.0f;
                f[idx++] = 0.0f;
                f[idx++] = 0.0f;
                f[idx++] = 1.0f;
                f[idx++] = 0.0f;
            }
        }

        // 4. Pickup & active effect block (32 dims)
        if (p == null) {
            f[idx++] = 1.0f; f[idx++] = 1.0f; f[idx++] = 1.0f;
            f[idx++] = 0.0f; f[idx++] = 0.0f; f[idx++] = 0.0f;
            f[idx++] = 0.0f; f[idx++] = 0.0f; f[idx++] = 0.0f;
            f[idx++] = 1.0f; f[idx++] = 1.0f; f[idx++] = 1.0f;
            idx += 3 * PICKUP_ITEM_TYPES.length;
            f[idx++] = 0.0f; f[idx++] = 0.0f; f[idx++] = 0.0f;
            f[idx++] = (float) (speed / 30.0);
            f[idx] = 0.0f;
        } else {
            for (int i = 0; i < 3; i++) {
                f[idx++] = (float) Math.min(p.coinDistances().get(i) / 60.0, 1.0);
            }
            for (int i = 0; i < 3; i++) {
                f[idx++] = (float) Math.min(p.coinCounts30m().get(i) / 10.0, 1.0);
            }
            for (int i = 0; i < 3; i++) {
                f[idx++] = Boolean.TRUE.equals(p.coinHigh().get(i)) ? 1.0f : 0.0f;
            }
            for (int i = 0; i < 3; i++) {
                f[idx++] = (float) Math.min(p.itemDistances().get(i) / 60.0, 1.0);
            }
            for (int i = 0; i < 3; i++) {
                String itemType = p.itemTypes().get(i);
                for (String cat : PICKUP_ITEM_TYPES) {
                    f[idx++] = cat.equals(itemType) ? 1.0f : 0.0f;
                }
            }
            f[idx++] = (float) Math.min(p.magnetRemaining() / MAGNET_DURATION_SECONDS, 1.0);
            f[idx++] = (float) Math.min(p.boostRemaining() / BOOST_DURATION_SECONDS, 1.0);
            f[idx++] = (float) Math.min(p.multiplierRemaining() / MULTIPLIER_DURATION_SECONDS, 1.0);
            f[idx++] = (float) (p.baseSpeed() / 30.0);
            f[idx] = (float) Math.min(p.capsules(), 1.0);
        }
        return f;
    }

    private static void recordSweepingObstacle(Obstacle obs, double playerFront, double playerRear,
                                               double distance, double tailDistance, String mappedType,
                                               DoubleUnaryOperator xPredictor,
                                               boolean fiveActions, boolean extendedObs,
                                               List<Double> distances, List<String> types,
                                               List<Double> tailDistances, List<Double> secondDistances,
                                               List<String> secondTypes) {
        double halfDepth = obs.getDepth() / 2.0;
        double enterWorldT = Math.max(0.0, (obs.getZ() - halfDepth - playerFront) / Config.BASE_SPEED);
        double exitWorldT = Math.max(enterWorldT, (obs.getZ() + halfDepth - playerRear) / Config.BASE_SPEED);
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        int samples = 5;
        for (int s = 0; s <= samples; s++) {
            double dt = enterWorldT + (exitWorldT - enterWorldT) * s / samples;
            double px = xPredictor.applyAsDouble(dt);
            minX = Math.min(minX, px);
            maxX = Math.max(maxX, px);
        }
        double hitHalfWidth = (obs.getWidth() + Config.PLAYER_WIDTH) / 2.0 + 0.15;
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            double laneX = lane * Config.LANE_WIDTH;
            if (laneX >= minX - hitHalfWidth && laneX <= maxX + hitHalfWidth) {
                recordLaneObstacle(lane - Config.MIN_LANE, distance, tailDistance, mappedType,
                        fiveActions, extendedObs, distances, types, tailDistances, secondDistances, secondTypes);
            }
        }
    }

    private static boolean isContainerPassable(GameSession session, Obstacle container, Player player, double playerFront) {
        double containerFront = container.getZ() - container.getDepth() / 2.0;
        boolean aligned = Math.abs(player.getX() - container.getX()) <= container.getWidth() / 2.0;
        if (aligned && player.floorY() > 0.0 && containerFront - playerFront <= Config.RAMP_DEPTH + 0.5) {
            return true;
        }
        Obstacle ramp = findPairedRamp(session, container);
        if (ramp == null) {
            return false;
        }
        return aligned ? playerFront < containerFront : playerFront < ramp.getZ();
    }

    private static Obstacle findPairedRamp(GameSession session, Obstacle container) {
        for (GameObject obj : session.worldObjects()) {
            if (!obj.isActive() || !(obj instanceof Obstacle ramp)
                    || ramp.avoidMethod() != Obstacle.AvoidMethod.RAMP) {
                continue;
            }
            if (Math.abs(ramp.getX() - container.getX()) <= 0.5
                    && ramp.getZ() < container.getZ()
                    && container.getZ() - ramp.getZ() <= Config.RAMP_Z_OFFSET + 1.5) {
                return ramp;
            }
        }
        return null;
    }
}
