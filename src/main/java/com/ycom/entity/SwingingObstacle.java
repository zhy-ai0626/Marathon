package com.ycom.entity;

import com.ycom.core.Config;
import javafx.scene.paint.Color;

/**
 * A lantern string that swings across the track. It is a lane block that
 * drifts sideways, so the player can either time a pass while it is away
 * from their lane or change lane like against a static block.
 *
 * <p>Strictly no harder than the static block it replaces: the swing keeps
 * the lane free for part of every cycle, and the swept footprint never
 * exceeds the neighbouring lane's edge.</p>
 */
public class SwingingObstacle extends Obstacle {

    /** Half-width of the lateral sweep, in lanes. */
    public static final double SWEEP_LANES = 1.4;
    /** Seconds for one full left-right-left cycle. */
    public static final double PERIOD_SECONDS = 3.2;

    private final double centerX;
    private double time;

    public SwingingObstacle(double x, double z) {
        super(x, 0.0, z,
                Config.LANE_BLOCK_WIDTH * 0.85, Config.LANE_BLOCK_HEIGHT, 1.8,
                Color.web("#d92b2b"), AvoidMethod.CHANGE_LANE, Variant.SWINGING);
        this.centerX = x;
    }

    @Override
    public void update(double worldDt, EntityUpdateContext context) {
        super.update(worldDt, context);
        time += worldDt;
        double omega = 2.0 * Math.PI / PERIOD_SECONDS;
        setX(centerX + Config.LANE_WIDTH * SWEEP_LANES * Math.sin(omega * time));
    }

    /** Horizontal centre after {@code seconds} more world time (for tests/AI probes). */
    public double xAfter(double seconds) {
        double omega = 2.0 * Math.PI / PERIOD_SECONDS;
        return centerX + Config.LANE_WIDTH * SWEEP_LANES * Math.sin(omega * (time + seconds));
    }

    public double centerX() {
        return centerX;
    }
}
