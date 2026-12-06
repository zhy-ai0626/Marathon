package com.ycom.entity;

import com.ycom.event.ObstacleDestroyedEvent;
import com.ycom.event.PlayerHitEvent;
import javafx.scene.paint.Color;

public class Obstacle extends GameObject {
    public enum AvoidMethod {
        JUMP,
        SLIDE,
        CHANGE_LANE,
        CONTAINER,
        RAMP
    }

    /**
     * Presentation/mechanic flavour of a lane block. Every signature variant
     * still uses {@link AvoidMethod#CHANGE_LANE}, so AI observations, replay
     * stats and the conservative lane model keep working unchanged.
     */
    public enum Variant {
        NONE,
        SWINGING,
        ROLLING,
        RISING,
        FALLING
    }

    private final AvoidMethod avoidMethod;
    private final Variant variant;

    public Obstacle(double x, double y, double z, double width, double height, double depth, Color color, AvoidMethod avoidMethod) {
        this(x, y, z, width, height, depth, color, avoidMethod, Variant.NONE);
    }

    public Obstacle(double x, double y, double z, double width, double height, double depth,
                    Color color, AvoidMethod avoidMethod, Variant variant) {
        super(ObjectKind.OBSTACLE, x, y, z, width, height, depth, color);
        this.avoidMethod = avoidMethod;
        this.variant = variant == null ? Variant.NONE : variant;
    }

    @Override
    public void onCollision(CollisionEvent event, EntityUpdateContext context) {
        if (event.other() instanceof Player player) {
            if (avoidMethod == AvoidMethod.RAMP) {
                return;
            }
            if (avoidMethod == AvoidMethod.CONTAINER && player.floorY() > 0.0) {
                return;
            }
            if (player.isInvulnerable()) {
                deactivate();
                context.eventBus().publish(new ObstacleDestroyedEvent(
                        id, player.id,
                        getX(), getY(), getZ(), getWidth(), getHeight(), getDepth(),
                        getColor().getRed(), getColor().getGreen(), getColor().getBlue()
                ));
            } else {
                context.eventBus().publish(new PlayerHitEvent(player.id, id, avoidMethod.name()));
            }
        }
    }

    public AvoidMethod avoidMethod() {
        return avoidMethod;
    }

    public Variant variant() {
        return variant;
    }
}
