package com.ycom.entity;

import com.ycom.core.Config;
import javafx.scene.paint.Color;

/**
 * A lane-block that sweeps sideways across the track, so it cannot be
 * jumped or slid under — the player must time a lane change through the
 * gap it leaves behind.
 *
 * <p>Sweeps sinusoidally around its spawn x with an amplitude of one lane
 * width, covering all three lanes when spawned in the center. Collision
 * and rendering are inherited from {@link Obstacle} (CHANGE_LANE), so the
 * existing renderer draws it as a train and a boosted player still smashes
 * through it.
 */
public class MovingObstacle extends Obstacle {

    /** Full lane-to-lane sweep amplitude. */
    public static final double SWEEP_AMPLITUDE = Config.LANE_WIDTH;
    /** Seconds for one full left-right-left cycle. */
    public static final double SWEEP_PERIOD_SECONDS = 2.6;

    private final double centerX;
    private double time;

    public MovingObstacle(double x, double z) {
        super(x, 0.0, z,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.MEDIUMPURPLE, AvoidMethod.CHANGE_LANE);
        this.centerX = x;
    }

    @Override
    public void update(double worldDt, EntityUpdateContext context) {
        super.update(worldDt, context);
        time += worldDt;
        double omega = 2.0 * Math.PI / SWEEP_PERIOD_SECONDS;
        setX(centerX + SWEEP_AMPLITUDE * Math.sin(omega * time));
    }

    /** Predicts the horizontal center X after {@code deltaWorldSeconds} of world-scaled time. */
    public double predictXAfterWorldTime(double deltaWorldSeconds) {
        double omega = 2.0 * Math.PI / SWEEP_PERIOD_SECONDS;
        return centerX + SWEEP_AMPLITUDE * Math.sin(omega * (time + deltaWorldSeconds));
    }
}
