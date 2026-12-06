package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.EntityUpdateContext;
import com.ycom.entity.GameObject;
import com.ycom.entity.Obstacle;
import com.ycom.entity.RollingObstacle;
import com.ycom.entity.SwingingObstacle;
import com.ycom.entity.VerticalGateObstacle;
import com.ycom.event.EventBus;
import com.ycom.settings.GameAction;
import com.ycom.theme.ObstacleKit;
import com.ycom.world.GameWorld;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The obstacle kit must change how a lane block manifests without changing
 * what the simulation believes it is: every signature hazard stays a
 * CHANGE_LANE block, so observations, replay stats and chunk validation are
 * untouched.
 */
class ObstacleKitTest {

    private static final ActionInput NO_INPUT = new ActionInput() {
        @Override
        public boolean isActionJustPressed(GameAction action) {
            return false;
        }

        @Override
        public boolean consumeBufferedAction(GameAction action) {
            return false;
        }

        @Override
        public boolean hasBufferedAction(GameAction action) {
            return false;
        }
    };

    private static EntityUpdateContext context(GameWorld world) {
        return new EntityUpdateContext(NO_INPUT, new EventBus(), world.getPlayer(),
                Config.FIXED_TIMESTEP_SECONDS, world);
    }

    @Test
    void defaultKitKeepsStaticBlocks() {
        Obstacle obstacle = spawn(ObstacleKit.JAPANESE, 50.0, 0);
        assertEquals(Obstacle.Variant.NONE, obstacle.variant());
        assertEquals(Obstacle.AvoidMethod.CHANGE_LANE, obstacle.avoidMethod());
    }

    @Test
    void everySignatureKitSpawnsItsOwnHazard() {
        assertInstanceOf(SwingingObstacle.class, firstSignatureFor(ObstacleKit.CHINESE));
        assertInstanceOf(RollingObstacle.class, firstSignatureFor(ObstacleKit.AMERICAN));
        VerticalGateObstacle rising = assertInstanceOf(VerticalGateObstacle.class,
                firstSignatureFor(ObstacleKit.DESERT));
        assertTrue(rising.rising());
        VerticalGateObstacle falling = assertInstanceOf(VerticalGateObstacle.class,
                firstSignatureFor(ObstacleKit.SNOW));
        assertFalse(falling.rising());
    }

    @Test
    void kitsWithoutSignatureNeverUpgradeLaneBlocks() {
        for (ObstacleKit kit : List.of(ObstacleKit.JAPANESE, ObstacleKit.URBAN,
                ObstacleKit.TUNNEL, ObstacleKit.LAVA)) {
            assertEquals(ObstacleKit.Signature.NONE, kit.signature(), kit.name());
            for (int z = 20; z < 200; z += 7) {
                assertEquals(Obstacle.Variant.NONE, spawn(kit, z, 0).variant(), kit.name());
            }
        }
    }

    @Test
    void signatureHazardsStayLaneBlocksForObservationsAndValidation() {
        for (ObstacleKit kit : List.of(ObstacleKit.CHINESE, ObstacleKit.AMERICAN,
                ObstacleKit.DESERT, ObstacleKit.SNOW)) {
            Obstacle obstacle = firstSignatureFor(kit);
            assertEquals(Obstacle.AvoidMethod.CHANGE_LANE, obstacle.avoidMethod(), kit.name());
        }
    }

    @Test
    void signatureChoiceIsDeterministicPerSlot() {
        boolean sawSignature = false;
        boolean sawPlain = false;
        for (int lane = -1; lane <= 1; lane++) {
            for (int z = 10; z < 200; z++) {
                boolean first = EntityFactory.signatureSlot(z, lane);
                assertEquals(first, EntityFactory.signatureSlot(z, lane), "z=" + z + " lane=" + lane);
                sawSignature |= first;
                sawPlain |= !first;
            }
        }
        assertTrue(sawSignature, "some slots must become signature hazards");
        assertTrue(sawPlain, "most slots must stay static blocks");
    }

    @Test
    void swingingLanternStaysInsideItsSweep() {
        SwingingObstacle lantern = new SwingingObstacle(0.0, 60.0);
        GameWorld world = new GameWorld();
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 240; i++) {
            lantern.update(Config.FIXED_TIMESTEP_SECONDS, context(world));
            minX = Math.min(minX, lantern.getX());
            maxX = Math.max(maxX, lantern.getX());
        }
        double limit = Config.LANE_WIDTH * SwingingObstacle.SWEEP_LANES;
        assertTrue(maxX <= limit + 0.01, "sweep exceeded on the right: " + maxX);
        assertTrue(minX >= -limit - 0.01, "sweep exceeded on the left: " + minX);
        assertTrue(maxX > 0.5 && minX < -0.5, "lantern must actually cross the centre");
    }

    @Test
    void rollingDrumStartsAheadAndClearsBehindThePlayer() {
        RollingObstacle drum = new RollingObstacle(0.0, 40.0);
        assertEquals(40.0 + RollingObstacle.HEAD_START_METERS, drum.getZ(), 1e-9);

        GameWorld world = new GameWorld();
        double before = drum.getZ();
        drum.update(1.0, context(world));
        assertTrue(drum.getZ() < before, "drum must roll toward the player");
        assertEquals(before - RollingObstacle.ROLL_SPEED, drum.getZ(), 1e-6);

        drum.update(30.0, context(world));
        assertFalse(drum.isActive(), "drum must clear out once it is behind the player");
    }

    @Test
    void verticalGateAlternatesBetweenStowedAndBlocking() {
        VerticalGateObstacle gate = new VerticalGateObstacle(0.0, 60.0, true);
        assertFalse(gate.isBlocking(), "gate must not start inside the player's lane");
        GameWorld world = new GameWorld();

        boolean blocked = false;
        boolean stowedAgain = false;
        for (int i = 0; i < 360; i++) {
            gate.update(Config.FIXED_TIMESTEP_SECONDS, context(world));
            if (gate.isBlocking()) {
                blocked = true;
            } else if (blocked) {
                stowedAgain = true;
            }
        }
        assertTrue(blocked, "gate must block for part of its cycle");
        assertTrue(stowedAgain, "gate must leave the lane free again");
    }

    /** Spawns one lane block through the factory and returns it after the world merge. */
    private static Obstacle spawn(ObstacleKit kit, double z, int lane) {
        GameWorld world = new GameWorld(false);
        EntityFactory factory = new EntityFactory();
        factory.setKit(kit);
        factory.createAndAddToWorld(new EntitySpec(z, lane, EntityType.LANE_BLOCK), 0.0, 0, false, world);
        // addObject() only stages the object; one zero-length tick merges it into the world.
        world.update(0.0, Config.FIXED_TIMESTEP_SECONDS, NO_INPUT, new EventBus());
        List<GameObject> objects = world.getObjects();
        assertEquals(1, objects.size(), "expected exactly one spawned object for " + kit);
        return assertInstanceOf(Obstacle.class, objects.get(0));
    }

    /** Scans forward until the deterministic slot rule picks a signature hazard. */
    private static Obstacle firstSignatureFor(ObstacleKit kit) {
        for (int z = 20; z < 400; z++) {
            if (!EntityFactory.signatureSlot(z, 0)) {
                continue;
            }
            Obstacle obstacle = spawn(kit, z, 0);
            if (obstacle.variant() != Obstacle.Variant.NONE) {
                return obstacle;
            }
        }
        throw new AssertionError("no signature slot found for " + kit);
    }
}
