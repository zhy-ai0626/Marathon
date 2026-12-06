package com.ycom.entity;

import com.ycom.core.Config;
import javafx.scene.paint.Color;

/**
 * A lane block that periodically leaves its lane: an obelisk rising out of
 * the sand ({@link Variant#RISING}) or an icicle dropping from above
 * ({@link Variant#FALLING}). Both spend part of every cycle out of the
 * player's body volume, so they are strictly more permissive than a static
 * block at the same spot.
 */
public class VerticalGateObstacle extends Obstacle {

    private static final double RISING_PERIOD = 3.6;
    private static final double FALLING_PERIOD = 2.8;
    /** Fraction of the cycle spent blocking the lane. */
    private static final double BLOCKING_DUTY = 0.5;
    private static final double EDGE = 0.06;

    private final boolean rising;
    private final double period;
    private final double stowedY;
    private double time;

    public VerticalGateObstacle(double x, double z, boolean rising) {
        super(x, 0.0, z,
                Config.LANE_BLOCK_WIDTH * 0.85, Config.LANE_BLOCK_HEIGHT, 1.6,
                rising ? Color.web("#c9a227") : Color.web("#9fe8ff"),
                AvoidMethod.CHANGE_LANE,
                rising ? Variant.RISING : Variant.FALLING);
        this.rising = rising;
        this.period = rising ? RISING_PERIOD : FALLING_PERIOD;
        this.stowedY = rising ? -(Config.LANE_BLOCK_HEIGHT + 0.6) : Config.LANE_BLOCK_HEIGHT * 1.5;
        // Start in the open phase so the first encounter is never a blind hit.
        this.time = period * 0.62;
        setY(stowedY);
    }

    @Override
    public void update(double worldDt, EntityUpdateContext context) {
        super.update(worldDt, context);
        time += worldDt;
        double phase = (time % period) / period;
        double up = blockingAmount(phase);
        setY(stowedY * (1.0 - up));
    }

    /** 1 = fully blocking the lane, 0 = fully stowed. */
    private static double blockingAmount(double phase) {
        if (phase < BLOCKING_DUTY - EDGE) {
            return 1.0;
        }
        if (phase < BLOCKING_DUTY + EDGE) {
            double t = (phase - (BLOCKING_DUTY - EDGE)) / (2.0 * EDGE);
            return 1.0 - t;
        }
        if (phase < 1.0 - EDGE) {
            return 0.0;
        }
        double t = (phase - (1.0 - EDGE)) / EDGE;
        return t;
    }

    public boolean rising() {
        return rising;
    }

    /** True while the gate currently fills the lane. */
    public boolean isBlocking() {
        return Math.abs(getY()) < 0.2;
    }

    /** True if the gate encroaches on the lane after {@code worldSeconds} more world time. */
    public boolean willBlockAfter(double worldSeconds) {
        double phase = ((time + Math.max(0.0, worldSeconds)) % period) / period;
        return blockingAmount(phase) > 0.15;
    }
}
