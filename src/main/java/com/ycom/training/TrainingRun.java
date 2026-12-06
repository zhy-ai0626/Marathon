package com.ycom.training;

import com.ycom.account.PlayerSkin;
import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.core.TimeManager;
import com.ycom.entity.GameObject;
import com.ycom.entity.MovingObstacle;
import com.ycom.entity.Obstacle;
import com.ycom.entity.Player;
import com.ycom.entity.RollingObstacle;
import com.ycom.entity.SwingingObstacle;
import com.ycom.entity.VerticalGateObstacle;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayRecorder;
import com.ycom.settings.GameAction;
import com.ycom.settings.InputBuffer;
import com.ycom.system.ActionInput;
import com.ycom.system.EntitySpec;
import com.ycom.system.EntityType;
import com.ycom.system.GameSession;
import com.ycom.theme.ObstacleKit;
import com.ycom.theme.TrackTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One headless episode. Run only one active episode per JVM because the game clock is shared. */
public final class TrainingRun {
    public static final int TICKS_PER_ACTION = 6;
    public static final double OBSERVATION_RANGE_METERS = 60.0;
    public static final double COIN_COUNT_WINDOW_METERS = 30.0;
    static final int MAX_START_SPEED_SECONDS = 60;

    public enum Action {
        KEEP(null), LEFT(GameAction.MOVE_LEFT), RIGHT(GameAction.MOVE_RIGHT),
        JUMP(GameAction.JUMP), SLIDE(GameAction.SLIDE);

        private final GameAction key;

        Action(GameAction key) {
            this.key = key;
        }
    }

    private static final class StepInput implements ActionInput {
        private Action action = Action.KEEP;
        private final InputBuffer jump = new InputBuffer();
        private final InputBuffer slide = new InputBuffer();

        void tick(Action requested) {
            action = requested;
            jump.tick(requested == Action.JUMP);
            slide.tick(requested == Action.SLIDE);
        }

        @Override
        public boolean isActionJustPressed(GameAction key) {
            return action.key != null && action.key == key;
        }

        @Override
        public boolean consumeBufferedAction(GameAction key) {
            return switch (key) {
                case JUMP -> jump.consume();
                case SLIDE -> slide.consume();
                default -> isActionJustPressed(key);
            };
        }

        @Override
        public boolean hasBufferedAction(GameAction key) {
            return switch (key) {
                case JUMP -> jump.isBuffered();
                case SLIDE -> slide.isBuffered();
                default -> false;
            };
        }
    }

    public record PickupObservation(
            List<Double> coinDistances,
            List<Integer> coinCounts30m,
            List<Boolean> coinHigh,
            List<Double> itemDistances,
            List<String> itemTypes,
            double magnetRemaining,
            double boostRemaining,
            double multiplierRemaining,
            double baseSpeed,
            int capsules) {}

    public record ExtendedObservation(
            List<Double> obstacleTailDistances,
            List<Double> secondObstacleDistances,
            List<String> secondObstacleTypes,
            double velocityY,
            double slideRemaining,
            double floorY) {}

    public record Observation(double x, int lane, double speed, List<Double> obstacleDistances,
                              double y, boolean sliding, List<String> obstacleTypes,
                              PickupObservation pickups, ExtendedObservation extended) {
        public Observation(double x, int lane, double speed, List<Double> obstacleDistances,
                           double y, boolean sliding, List<String> obstacleTypes,
                           PickupObservation pickups) {
            this(x, lane, speed, obstacleDistances, y, sliding, obstacleTypes, pickups, null);
        }
    }

    public record Result(Observation observation, double reward, boolean terminated, boolean truncated,
                         int physicsTicks, double distanceMeters, Player.VerticalActions verticalActions,
                         String collisionType) {}

    private final int tickLimit;
    private final boolean fiveActions;
    private final boolean pickupObs;
    private final boolean autoCapsuleRevive;
    private final boolean extendedObs;
    private final int ticksPerAction;
    private final boolean useThemeKits;
    private final TrackTheme startTheme;
    private final long endlessSeed;
    private int currentZone;
    private final List<EntitySpec> obstacles;
    private final GameSession session;
    private final ReplayRecorder recorder;
    private final StepInput input = new StepInput();
    private int firstUpcoming;
    private boolean died;
    private int revives;
    private double firstDeathDistanceMeters = -1.0;
    private boolean revivedThisStep;

    public TrainingRun(TrainingCourse course, long seed) {
        this(course, seed, course.tickLimit(), false);
    }

    public TrainingRun(TrainingCourse course, long seed, int tickLimit, boolean fiveActions) {
        this(course, seed, tickLimit, fiveActions, 0);
    }

    TrainingRun(TrainingCourse course, long seed, int tickLimit, boolean fiveActions, int startSpeedSeconds) {
        this(course, seed, tickLimit, fiveActions, startSpeedSeconds, false, TICKS_PER_ACTION);
    }

    TrainingRun(TrainingCourse course, long seed, int tickLimit, boolean fiveActions, int startSpeedSeconds,
                boolean extendedObs, int ticksPerAction) {
        this.tickLimit = tickLimit;
        this.fiveActions = fiveActions || course == TrainingCourse.MIXED_ACTIONS;
        this.pickupObs = false;
        this.autoCapsuleRevive = false;
        this.extendedObs = extendedObs;
        this.ticksPerAction = validateTicksPerAction(ticksPerAction);
        this.useThemeKits = false;
        this.startTheme = TrackTheme.CLASSIC_UKIYO_E;
        this.endlessSeed = seed;
        obstacles = course.obstacles(seed, tickLimit);
        session = GameSession.forObstacleCourse(TrainingCourse.DIFFICULTY, seed, obstacles, false,
                () -> died = true, startSpeedSeconds);
        // The standard replay header always uses the normal starting speed.
        recorder = startSpeedSeconds == 0 ? new ReplayRecorder(seed, course.replayMode(),
                TrainingCourse.DIFFICULTY.name(), TrackTheme.CLASSIC_UKIYO_E.name(), PlayerSkin.CLASSIC.id(),
                null, null, false, 0, 0) : null;
    }

    private TrainingRun(Config.Difficulty difficulty, long seed, int tickLimit, int startSpeedSeconds,
                        boolean pickupObs, boolean autoCapsuleRevive,
                        boolean extendedObs, int ticksPerAction,
                        boolean useThemeKits, TrackTheme startTheme, ObstacleKit fixedKit) {
        Config.Difficulty diff = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        this.tickLimit = tickLimit;
        this.fiveActions = true;
        this.pickupObs = pickupObs;
        this.autoCapsuleRevive = autoCapsuleRevive;
        this.extendedObs = extendedObs;
        this.ticksPerAction = validateTicksPerAction(ticksPerAction);
        this.useThemeKits = useThemeKits;
        this.startTheme = startTheme == null ? TrackTheme.CLASSIC_UKIYO_E : startTheme;
        this.endlessSeed = seed;
        this.obstacles = null;
        this.session = GameSession.forEndlessTraining(diff, seed, false, this::onPlayerDied, startSpeedSeconds);
        if (fixedKit != null) {
            this.session.setObstacleKit(fixedKit);
        } else if (useThemeKits) {
            this.session.setObstacleKit(this.startTheme.definition().obstacleKit());
        }
        this.recorder = startSpeedSeconds == 0
                ? new ReplayRecorder(seed, GameMode.ENDLESS.name(), diff.name(),
                        this.startTheme.name(), PlayerSkin.CLASSIC.id(),
                        null, GameMode.ENDLESS_RULES_VERSION, false, 0, 0)
                : null;
    }

    private static int validateTicksPerAction(int ticksPerAction) {
        if (ticksPerAction < 1 || ticksPerAction > TICKS_PER_ACTION) {
            throw new IllegalArgumentException(
                    "ticksPerAction must be an integer from 1 through " + TICKS_PER_ACTION + ".");
        }
        return ticksPerAction;
    }

    /** Creates a headless episode running real Endless v2 gameplay. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit) {
        return forEndless(difficulty, seed, tickLimit, 0);
    }

    /** Creates a headless Endless v2 episode starting at {@code startSpeedSeconds} on the curve. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit, int startSpeedSeconds) {
        return forEndless(difficulty, seed, tickLimit, startSpeedSeconds, false);
    }

    /** Creates a headless Endless v2 episode with optional pickup/coin observations. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit,
                                         int startSpeedSeconds, boolean pickupObs) {
        return forEndless(difficulty, seed, tickLimit, startSpeedSeconds, pickupObs, false);
    }

    /** Creates a headless Endless v2 episode with optional pickup observations and auto capsule revive. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit,
                                         int startSpeedSeconds, boolean pickupObs, boolean autoCapsuleRevive) {
        return forEndless(difficulty, seed, tickLimit, startSpeedSeconds, pickupObs, autoCapsuleRevive,
                false, TICKS_PER_ACTION);
    }

    /** Creates a headless Endless v2 episode with optional v3 extended observation and decision stride. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit,
                                         int startSpeedSeconds, boolean pickupObs, boolean autoCapsuleRevive,
                                         boolean extendedObs, int ticksPerAction) {
        return forEndless(difficulty, seed, tickLimit, startSpeedSeconds, pickupObs, autoCapsuleRevive,
                extendedObs, ticksPerAction, false, null, null);
    }

    /** Creates a headless Endless v2 episode with optional 11-map {@link ObstacleKit} biome rotation. */
    public static TrainingRun forEndless(Config.Difficulty difficulty, long seed, int tickLimit,
                                         int startSpeedSeconds, boolean pickupObs, boolean autoCapsuleRevive,
                                         boolean extendedObs, int ticksPerAction,
                                         boolean useThemeKits, TrackTheme startTheme, ObstacleKit fixedKit) {
        if (tickLimit <= 0 || tickLimit > Replay.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Invalid endless episode tick limit: " + tickLimit);
        }
        return new TrainingRun(difficulty, seed, tickLimit, startSpeedSeconds, pickupObs, autoCapsuleRevive,
                extendedObs, ticksPerAction, useThemeKits, startTheme, fixedKit);
    }

    public int score() {
        return session.score();
    }

    public int coins() {
        return session.coins();
    }

    public int runCoinsEarned() {
        return session.runCoinsEarned();
    }

    public Map<String, Integer> pickupCounts() {
        return session.pickupCounts();
    }

    public int revives() {
        return revives;
    }

    public double firstDeathDistanceMeters() {
        return firstDeathDistanceMeters >= 0.0 ? firstDeathDistanceMeters : session.player().getZ();
    }

    public boolean pickupObsEnabled() {
        return pickupObs;
    }

    private void onPlayerDied() {
        if (firstDeathDistanceMeters < 0.0) {
            firstDeathDistanceMeters = session.player().getZ();
        }
        if (autoCapsuleRevive && revives < 1 && session.canCapsuleRevive()) {
            if (session.reviveWithCapsule()) {
                revives++;
                revivedThisStep = true;
                if (recorder != null) {
                    recorder.markRevive(true, session.ticks());
                }
                return;
            }
        }
        died = true;
    }

    GameSession session() {
        return session;
    }

    public Result initialState() {
        return result(0.0);
    }

    public Result step(Action action) {
        if (finished()) {
            throw new IllegalStateException("Episode finished. Reset before stepping again.");
        }
        if (!fiveActions && (action == Action.JUMP || action == Action.SLIDE)) {
            throw new IllegalArgumentException("This course only accepts actions 0, 1, and 2.");
        }
        double startZ = session.player().getZ();
        revivedThisStep = false;
        for (int i = 0; i < ticksPerAction && !finished(); i++) {
            input.tick(i == 0 ? action : Action.KEEP);
            if (recorder != null) {
                recorder.sample(input, session.ticks());
            }
            session.update(Config.FIXED_TIMESTEP_SECONDS, input);
            if (useThemeKits && obstacles == null) {
                int zoneNow = Math.max(0, (int) (session.player().getZ() / Config.ENDLESS_ZONE_DISTANCE_METERS));
                if (zoneNow != currentZone) {
                    currentZone = zoneNow;
                    session.setObstacleKit(TrackTheme.endlessZoneTheme(startTheme, endlessSeed, currentZone)
                            .definition().obstacleKit());
                }
            }
        }
        double reward = (session.player().getZ() - startZ) / 10.0;
        if (died || revivedThisStep) {
            reward -= 1.0;
        }
        return result(reward);
    }

    public Replay replay() {
        if (recorder == null) {
            throw new IllegalStateException("Episodes with startSpeedSeconds cannot export a standard replay.");
        }
        if (!finished()) {
            throw new IllegalStateException("Finish the episode before exporting a replay.");
        }
        return recorder.finish(session.ticks(), session.score(), session.distanceMeters());
    }

    private boolean finished() {
        return died || session.ticks() >= tickLimit;
    }

    private Result result(double reward) {
        Player player = session.player();
        return new Result(observe(), reward, died, !died && finished(), session.ticks(), player.getZ(),
                player.verticalActions(), died ? session.lastCollisionType() : null);
    }

    private Observation observe() {
        Player player = session.player();
        double playerFront = player.getZ() + player.getDepth() / 2.0;
        double playerRear = player.getZ() - player.getDepth() / 2.0;
        List<Double> distances = new ArrayList<>(List.of(
                OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS));
        List<String> types = fiveActions ? new ArrayList<>(List.of("NONE", "NONE", "NONE")) : List.of();
        List<Double> tailDistances = extendedObs
                ? new ArrayList<>(List.of(0.0, 0.0, 0.0)) : null;
        List<Double> secondDistances = extendedObs
                ? new ArrayList<>(List.of(OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS)) : null;
        List<String> secondTypes = extendedObs
                ? new ArrayList<>(List.of("NONE", "NONE", "NONE")) : null;

        if (obstacles != null) {
            while (firstUpcoming < obstacles.size() && passed(obstacles.get(firstUpcoming), playerRear)) {
                firstUpcoming++;
            }
            for (int i = firstUpcoming; i < obstacles.size(); i++) {
                EntitySpec obstacle = obstacles.get(i);
                double hd = halfDepth(obstacle.type);
                double distance = Math.max(0.0, obstacle.relZ - hd - playerFront);
                if (distance >= OBSERVATION_RANGE_METERS) {
                    break;
                }
                int laneIndex = obstacle.lane - Config.MIN_LANE;
                double tailDist = Math.max(0.0, obstacle.relZ + hd - playerRear);
                recordLaneObstacle(laneIndex, distance, tailDist, obstacle.type.name(),
                        distances, types, tailDistances, secondDistances, secondTypes);
            }
        } else {
            observeLiveWorld(player, playerFront, playerRear, distances, types,
                    tailDistances, secondDistances, secondTypes);
        }
        PickupObservation pickups = pickupObs ? observePickups(player, playerFront, playerRear) : null;
        ExtendedObservation extended = extendedObs
                ? new ExtendedObservation(
                        List.copyOf(tailDistances),
                        List.copyOf(secondDistances),
                        List.copyOf(secondTypes),
                        player.velocityY(),
                        player.slideRemainingSeconds(),
                        player.floorY())
                : null;
        return new Observation(player.getX(), player.lane(), Config.BASE_SPEED * TimeManager.getWorldRate(),
                List.copyOf(distances), player.getY(), player.isSliding(), List.copyOf(types), pickups, extended);
    }

    private void recordLaneObstacle(int laneIndex, double distance, double tailDistance, String typeName,
                                    List<Double> distances, List<String> types,
                                    List<Double> tailDistances, List<Double> secondDistances, List<String> secondTypes) {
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

    private PickupObservation observePickups(Player player, double playerFront, double playerRear) {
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
        return new PickupObservation(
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

    private void observeLiveWorld(Player player, double playerFront, double playerRear,
                                  List<Double> distances, List<String> types,
                                  List<Double> tailDistances, List<Double> secondDistances, List<String> secondTypes) {
        for (GameObject obj : session.worldObjects()) {
            if (!obj.isActive() || !(obj instanceof Obstacle obs)) {
                continue;
            }
            Obstacle.AvoidMethod method = obs.avoidMethod();
            if (method == Obstacle.AvoidMethod.RAMP) {
                continue;
            }
            if (method == Obstacle.AvoidMethod.CONTAINER && isContainerPassable(obs, player, playerFront)) {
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
                        moving::predictXAfterWorldTime, distances, types, tailDistances, secondDistances, secondTypes);
                continue;
            }
            if (obs instanceof SwingingObstacle swinging) {
                recordSweepingObstacle(swinging, playerFront, playerRear, distance, tailDistance, mappedType,
                        swinging::xAfter, distances, types, tailDistances, secondDistances, secondTypes);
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
                            distances, types, tailDistances, secondDistances, secondTypes);
                }
            }
        }
    }

    private void recordSweepingObstacle(Obstacle obs, double playerFront, double playerRear,
                                        double distance, double tailDistance, String mappedType,
                                        java.util.function.DoubleUnaryOperator xPredictor,
                                        List<Double> distances, List<String> types,
                                        List<Double> tailDistances, List<Double> secondDistances, List<String> secondTypes) {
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
                        distances, types, tailDistances, secondDistances, secondTypes);
            }
        }
    }

    private boolean isContainerPassable(Obstacle container, Player player, double playerFront) {
        double containerFront = container.getZ() - container.getDepth() / 2.0;
        boolean aligned = Math.abs(player.getX() - container.getX()) <= container.getWidth() / 2.0;
        // Already climbing the paired ramp or riding the container roof in this lane.
        if (aligned && player.floorY() > 0.0
                && containerFront - playerFront <= Config.RAMP_DEPTH + 0.5) {
            return true;
        }
        Obstacle ramp = findPairedRamp(container);
        if (ramp == null) {
            return false;
        }
        // Aligned players can ride the ramp smoothly across [containerFront - 1.0, containerFront);
        // adjacent-lane players must switch before passing the ramp midpoint.
        return aligned ? playerFront < containerFront : playerFront < ramp.getZ();
    }

    private Obstacle findPairedRamp(Obstacle container) {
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

    private static boolean passed(EntitySpec obstacle, double playerRear) {
        return obstacle.relZ + halfDepth(obstacle.type) <= playerRear;
    }

    private static double halfDepth(EntityType type) {
        return switch (type) {
            case LANE_BLOCK -> Config.LANE_BLOCK_DEPTH / 2.0;
            case JUMP_OBSTACLE -> Config.JUMP_OBSTACLE_DEPTH / 2.0;
            case SLIDE_OBSTACLE -> Config.SLIDE_OBSTACLE_DEPTH / 2.0;
            default -> throw new IllegalArgumentException("Unsupported training obstacle " + type);
        };
    }
}
