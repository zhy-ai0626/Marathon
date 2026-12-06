package com.ycom.entity;

import com.ycom.core.Config;
import javafx.scene.paint.Color;

/**
 * An oil drum that rolls toward the player along the track. It spawns a
 * little further ahead than a static block and closes the gap slightly
 * slower than the world moves, so the warning distance is never shorter
 * than the block it replaces. Once it passes the player it clears out.
 */
public class RollingObstacle extends Obstacle {

    /** Extra head start, in metres, so the approach is never a surprise. */
    public static final double HEAD_START_METERS = 12.0;
    /** Backward roll speed relative to the track. */
    public static final double ROLL_SPEED = 4.0;

    public RollingObstacle(double x, double z) {
        super(x, 0.0, z + HEAD_START_METERS,
                Config.LANE_BLOCK_WIDTH * 0.8, 1.7, 2.4,
                Color.web("#c25a1c"), AvoidMethod.CHANGE_LANE, Variant.ROLLING);
    }

    @Override
    public void update(double worldDt, EntityUpdateContext context) {
        super.update(worldDt, context);
        setZ(getZ() - ROLL_SPEED * worldDt);
        Player player = context.player();
        if (player != null && getZ() < player.getZ() - 14.0) {
            deactivate();
        }
    }
}
