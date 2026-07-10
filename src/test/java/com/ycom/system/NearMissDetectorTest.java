package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.Obstacle;
import com.ycom.event.EventBus;
import com.ycom.event.NearMissEvent;
import com.ycom.world.GameWorld;
import javafx.scene.paint.Color;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NearMissDetectorTest {

    private GameWorld world;
    private EventBus eventBus;
    private NearMissDetector detector;
    private List<NearMissEvent> events;

    @BeforeEach
    void setUp() {
        world = new GameWorld();
        eventBus = new EventBus();
        detector = new NearMissDetector(world, eventBus);
        events = new ArrayList<>();
        eventBus.subscribe(NearMissEvent.class, events::add);
    }

    private Obstacle obstacle(double x, double z, Obstacle.AvoidMethod method) {
        Obstacle obs = new Obstacle(x, 0.0, z, 2.0, 2.0, 2.0, Color.RED, method);
        // Bypass addObject(): pending objects only merge during world.update(),
        // which needs a live InputSystem/Scene.
        world.getObjects().add(obs);
        return obs;
    }

    @Test
    void sameLanePassedObstaclePublishesExactlyOnce() {
        Obstacle obs = obstacle(world.getPlayer().getX(), world.getPlayer().getZ() - 5.0, Obstacle.AvoidMethod.JUMP);

        detector.update();
        assertEquals(1, events.size());
        assertEquals(obs.id, events.get(0).obstacleId());
        assertEquals("JUMP", events.get(0).avoidMethod());

        detector.update();
        assertEquals(1, events.size());
    }

    @Test
    void differentLanePassDoesNotCount() {
        obstacle(world.getPlayer().getX() + Config.LANE_WIDTH, world.getPlayer().getZ() - 5.0, Obstacle.AvoidMethod.JUMP);
        detector.update();
        assertTrue(events.isEmpty());
    }

    @Test
    void obstacleAheadDoesNotCount() {
        obstacle(world.getPlayer().getX(), world.getPlayer().getZ() + 5.0, Obstacle.AvoidMethod.SLIDE);
        detector.update();
        assertTrue(events.isEmpty());
    }

    @Test
    void changeLaneObstacleIsIgnored() {
        obstacle(world.getPlayer().getX(), world.getPlayer().getZ() - 5.0, Obstacle.AvoidMethod.CHANGE_LANE);
        detector.update();
        assertTrue(events.isEmpty());
    }
}
