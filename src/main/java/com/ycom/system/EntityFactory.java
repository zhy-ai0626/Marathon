package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.Coin;
import com.ycom.entity.EnergyDrink;
import com.ycom.entity.Magnet;
import com.ycom.entity.MovingObstacle;
import com.ycom.entity.Obstacle;
import com.ycom.entity.RandomItem;
import com.ycom.entity.RevivalCapsule;
import com.ycom.entity.RollingObstacle;
import com.ycom.entity.SwingingObstacle;
import com.ycom.entity.Treadmill;
import com.ycom.entity.VerticalGateObstacle;
import com.ycom.theme.ObstacleKit;
import com.ycom.world.GameWorld;
import javafx.scene.paint.Color;

public class EntityFactory {

    /**
     * One in three lane blocks becomes the map's signature hazard, chosen by a
     * stable hash of (z, lane) so replays and ghosts rebuild the same course.
     */
    private static final int SIGNATURE_EVERY = 3;

    private ObstacleKit kit = ObstacleKit.JAPANESE;

    /** Switches the obstacle language; call on theme/zone changes. */
    public void setKit(ObstacleKit kit) {
        this.kit = kit == null ? ObstacleKit.JAPANESE : kit;
    }

    public ObstacleKit kit() {
        return kit;
    }

    public void createAndAddToWorld(EntitySpec spec, double baseZ, int laneShift, boolean mirror, GameWorld world) {
        int lane = spec.lane;
        if (mirror) lane = -lane;
        lane += laneShift;
        double x = lane * Config.LANE_WIDTH;
        double z = baseZ + spec.relZ;
        
        switch (spec.type) {
            case JUMP_OBSTACLE -> world.addObject(new Obstacle(
                    x, 0.0, z,
                    Config.JUMP_OBSTACLE_WIDTH, Config.JUMP_OBSTACLE_HEIGHT, Config.JUMP_OBSTACLE_DEPTH,
                    Color.ORANGE, Obstacle.AvoidMethod.JUMP));
            case SLIDE_OBSTACLE -> world.addObject(new Obstacle(
                    x, Config.SLIDE_OBSTACLE_Y, z,
                    Config.SLIDE_OBSTACLE_WIDTH, Config.SLIDE_OBSTACLE_HEIGHT, Config.SLIDE_OBSTACLE_DEPTH,
                    Color.CRIMSON, Obstacle.AvoidMethod.SLIDE));
            case LANE_BLOCK -> world.addObject(laneBlock(x, z, lane));
            case MOVING_OBSTACLE -> world.addObject(new MovingObstacle(x, z));
            case CONTAINER_WITH_RAMP -> {
                world.addObject(new Obstacle(
                        x, 0.0, z,
                        Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                        Color.DARKBLUE, Obstacle.AvoidMethod.CONTAINER));
                world.addObject(new Obstacle(
                        x, 0.0, z - Config.RAMP_Z_OFFSET,
                        Config.RAMP_WIDTH, Config.RAMP_HEIGHT, Config.RAMP_DEPTH,
                        Color.GRAY, Obstacle.AvoidMethod.RAMP));
            }
            case COIN -> {
                double y = spec.y > 0.0 ? spec.y : Config.DEFAULT_COIN_Y;
                world.addObject(new Coin(x, y, z));
            }
            case MAGNET -> world.addObject(new Magnet(x, Config.DEFAULT_MAGNET_Y, z));
            case ENERGY_DRINK -> world.addObject(new EnergyDrink(x, Config.DEFAULT_ENERGY_DRINK_Y, z));
            case TREADMILL -> world.addObject(new Treadmill(x, Config.DEFAULT_TREADMILL_Y, z));
            case REVIVAL_CAPSULE -> world.addObject(new RevivalCapsule(x, Config.DEFAULT_REVIVAL_CAPSULE_Y, z));
            case RANDOM_ITEM -> world.addObject(new RandomItem(x, Config.DEFAULT_RANDOM_ITEM_Y, z));
        }
    }

    /** Builds the lane block for the active kit, upgrading some to the signature hazard. */
    private Obstacle laneBlock(double x, double z, int lane) {
        ObstacleKit.Signature signature = kit.signature();
        if (signature != ObstacleKit.Signature.NONE && signatureSlot(z, lane)) {
            return switch (signature) {
                case SWINGING -> new SwingingObstacle(x, z);
                case ROLLING -> new RollingObstacle(x, z);
                case RISING -> new VerticalGateObstacle(x, z, true);
                case FALLING -> new VerticalGateObstacle(x, z, false);
                default -> staticBlock(x, z);
            };
        }
        return staticBlock(x, z);
    }

    private static Obstacle staticBlock(double x, double z) {
        return new Obstacle(x, 0.0, z,
                Config.LANE_BLOCK_WIDTH, Config.LANE_BLOCK_HEIGHT, Config.LANE_BLOCK_DEPTH,
                Color.DARKRED, Obstacle.AvoidMethod.CHANGE_LANE);
    }

    /** Stable per-(z, lane) choice; never depends on RNG or call order. */
    static boolean signatureSlot(double z, int lane) {
        long bits = Double.doubleToLongBits(z);
        long h = bits * 0x9E3779B97F4A7C15L ^ (lane * 0xBF58476D1CE4E5B9L);
        h ^= h >>> 31;
        h *= 0x94D049BB133111EBL;
        h ^= h >>> 29;
        return Math.floorMod(h, SIGNATURE_EVERY) == 0;
    }
}
