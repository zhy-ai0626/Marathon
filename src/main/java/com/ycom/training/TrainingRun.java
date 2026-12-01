package com.ycom.training;

import com.ycom.account.PlayerSkin;
import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Player;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayRecorder;
import com.ycom.settings.GameAction;
import com.ycom.settings.InputBuffer;
import com.ycom.system.ActionInput;
import com.ycom.system.EntitySpec;
import com.ycom.system.EntityType;
import com.ycom.system.GameSession;
import com.ycom.theme.TrackTheme;

import java.util.ArrayList;
import java.util.List;

/** One headless episode. Run only one active episode per JVM because the game clock is shared. */
public final class TrainingRun {
    public static final int TICKS_PER_ACTION = 6;
    public static final double OBSERVATION_RANGE_METERS = 60.0;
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

    public record Observation(double x, int lane, double speed, List<Double> obstacleDistances,
                              double y, boolean sliding, List<String> obstacleTypes) {}

    public record Result(Observation observation, double reward, boolean terminated, boolean truncated,
                         int physicsTicks, double distanceMeters, Player.VerticalActions verticalActions,
                         String collisionType) {}

    private final int tickLimit;
    private final boolean fiveActions;
    private final List<EntitySpec> obstacles;
    private final GameSession session;
    private final ReplayRecorder recorder;
    private final StepInput input = new StepInput();
    private int firstUpcoming;
    private boolean died;

    public TrainingRun(TrainingCourse course, long seed) {
        this(course, seed, course.tickLimit(), false);
    }

    public TrainingRun(TrainingCourse course, long seed, int tickLimit, boolean fiveActions) {
        this(course, seed, tickLimit, fiveActions, 0);
    }

    TrainingRun(TrainingCourse course, long seed, int tickLimit, boolean fiveActions, int startSpeedSeconds) {
        this.tickLimit = tickLimit;
        this.fiveActions = fiveActions || course == TrainingCourse.MIXED_ACTIONS;
        obstacles = course.obstacles(seed, tickLimit);
        session = GameSession.forObstacleCourse(TrainingCourse.DIFFICULTY, seed, obstacles, false,
                () -> died = true, startSpeedSeconds);
        // The standard replay header always uses the normal starting speed.
        recorder = startSpeedSeconds == 0 ? new ReplayRecorder(seed, course.replayMode(),
                TrainingCourse.DIFFICULTY.name(), TrackTheme.CLASSIC_UKIYO_E.name(), PlayerSkin.CLASSIC.id(),
                null, null, false, 0, 0) : null;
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
        for (int i = 0; i < TICKS_PER_ACTION && !finished(); i++) {
            input.tick(i == 0 ? action : Action.KEEP);
            if (recorder != null) {
                recorder.sample(input, session.ticks());
            }
            session.update(Config.FIXED_TIMESTEP_SECONDS, input);
        }
        double reward = (session.player().getZ() - startZ) / 10.0;
        return result(died ? reward - 1.0 : reward);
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
        while (firstUpcoming < obstacles.size() && passed(obstacles.get(firstUpcoming), playerRear)) {
            firstUpcoming++;
        }
        List<Double> distances = new ArrayList<>(List.of(
                OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS, OBSERVATION_RANGE_METERS));
        List<String> types = fiveActions ? new ArrayList<>(List.of("NONE", "NONE", "NONE")) : List.of();
        for (int i = firstUpcoming; i < obstacles.size(); i++) {
            EntitySpec obstacle = obstacles.get(i);
            double distance = Math.max(0.0, obstacle.relZ - halfDepth(obstacle.type) - playerFront);
            if (distance >= OBSERVATION_RANGE_METERS) {
                break;
            }
            int laneIndex = obstacle.lane - Config.MIN_LANE;
            if (distance < distances.get(laneIndex)) {
                distances.set(laneIndex, distance);
                if (fiveActions) {
                    types.set(laneIndex, obstacle.type.name());
                }
            }
        }
        return new Observation(player.getX(), player.lane(), Config.BASE_SPEED * TimeManager.getWorldRate(),
                List.copyOf(distances), player.getY(), player.isSliding(), List.copyOf(types));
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
