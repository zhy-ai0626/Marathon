package com.ycom.system;

import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.MagnetActivatedEvent;
import com.ycom.event.ObstacleDestroyedEvent;
import com.ycom.system.mission.Mission;
import com.ycom.system.mission.MissionService;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissionServiceTest {

    /** Finds a seeded service whose picked missions include {@code description}. */
    private static ServiceWithBus serviceContaining(String description) {
        for (long seed = 0; seed < 200; seed++) {
            EventBus bus = new EventBus();
            MissionService service = new MissionService(bus, new Random(seed));
            for (Mission m : service.missions()) {
                if (m.description().equals(description)) {
                    return new ServiceWithBus(service, bus, m);
                }
            }
        }
        throw new AssertionError("no seed in [0,200) picked mission: " + description);
    }

    private record ServiceWithBus(MissionService service, EventBus bus, Mission mission) {}

    @Test
    void picksExactlyThreeDistinctMissions() {
        MissionService service = new MissionService(new EventBus(), new Random(42));
        assertEquals(MissionService.MISSIONS_PER_RUN, service.missions().size());
        Set<String> descriptions = new HashSet<>();
        for (Mission m : service.missions()) {
            descriptions.add(m.description());
        }
        assertEquals(MissionService.MISSIONS_PER_RUN, descriptions.size());
    }

    @Test
    void coinMissionCompletesAfterEnoughCoinEvents() {
        ServiceWithBus s = serviceContaining("COLLECT 25 COINS");
        for (int i = 0; i < 24; i++) {
            s.bus().publish(new CoinCollectedEvent(i, 1, 10));
        }
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new CoinCollectedEvent(99, 1, 10));
        assertTrue(s.mission().isCompleted());
        assertEquals("25 / 25", s.mission().progressText());
    }

    @Test
    void distanceMissionAdvancesViaUpdate() {
        ServiceWithBus s = serviceContaining("RUN 1500 METERS");
        s.service().update(700.0, 0);
        assertEquals(700, s.mission().progress());
        assertFalse(s.mission().isCompleted());
        s.service().update(1600.0, 0);
        assertTrue(s.mission().isCompleted());
        // Progress clamps at the target.
        assertEquals(1500, s.mission().progress());
    }

    @Test
    void scoreMissionAdvancesViaUpdateAndNeverRegresses() {
        ServiceWithBus s = serviceContaining("REACH 3000 SCORE");
        s.service().update(0.0, 2000);
        assertEquals(2000, s.mission().progress());
        s.service().update(0.0, 1500);
        assertEquals(2000, s.mission().progress());
        s.service().update(0.0, 3200);
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void powerUpMissionCountsActivations() {
        ServiceWithBus s = serviceContaining("GRAB 3 POWER-UPS");
        s.bus().publish(new MagnetActivatedEvent(1, 1, 5.0));
        s.bus().publish(new MagnetActivatedEvent(2, 1, 5.0));
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new MagnetActivatedEvent(3, 1, 5.0));
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void smashMissionCountsDestroyedObstacles() {
        ServiceWithBus s = serviceContaining("SMASH 2 OBSTACLES WHILE BOOSTED");
        s.bus().publish(new ObstacleDestroyedEvent(1, 1, 0, 0, 0, 1, 1, 1, 0.5, 0.5, 0.5));
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new ObstacleDestroyedEvent(2, 1, 0, 0, 0, 1, 1, 1, 0.5, 0.5, 0.5));
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void completedRewardCoinsSumsOnlyCompletedMissions() {
        ServiceWithBus s = serviceContaining("COLLECT 25 COINS");
        assertEquals(0, s.service().completedRewardCoins());
        for (int i = 0; i < 25; i++) {
            s.bus().publish(new CoinCollectedEvent(i, 1, 10));
        }
        assertEquals(s.mission().rewardCoins(), s.service().completedRewardCoins());
    }

    @Test
    void missionProgressClampsAndIgnoresNonPositiveAmounts() {
        Mission m = new Mission("TEST", 5, 10);
        m.addProgress(0);
        m.addProgress(-3);
        assertEquals(0, m.progress());
        m.addProgress(99);
        assertEquals(5, m.progress());
        assertTrue(m.isCompleted());
    }
}
