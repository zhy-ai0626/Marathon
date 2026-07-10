package com.ycom.system;

import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.MagnetActivatedEvent;
import com.ycom.event.NearMissEvent;
import com.ycom.event.ObstacleDestroyedEvent;
import com.ycom.system.mission.Mission;
import com.ycom.system.mission.MissionHistory;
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
        ServiceWithBus s = serviceContaining("收集 25 枚金币");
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
        ServiceWithBus s = serviceContaining("奔跑 1500 米");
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
        ServiceWithBus s = serviceContaining("达到 3000 分");
        s.service().update(0.0, 2000);
        assertEquals(2000, s.mission().progress());
        s.service().update(0.0, 1500);
        assertEquals(2000, s.mission().progress());
        s.service().update(0.0, 3200);
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void powerUpMissionCountsActivations() {
        ServiceWithBus s = serviceContaining("拾取 3 个道具");
        s.bus().publish(new MagnetActivatedEvent(1, 1, 5.0));
        s.bus().publish(new MagnetActivatedEvent(2, 1, 5.0));
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new MagnetActivatedEvent(3, 1, 5.0));
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void smashMissionCountsDestroyedObstacles() {
        ServiceWithBus s = serviceContaining("冲刺撞碎 2 个障碍");
        s.bus().publish(new ObstacleDestroyedEvent(1, 1, 0, 0, 0, 1, 1, 1, 0.5, 0.5, 0.5));
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new ObstacleDestroyedEvent(2, 1, 0, 0, 0, 1, 1, 1, 0.5, 0.5, 0.5));
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void completedRewardCoinsSumsOnlyCompletedMissions() {
        ServiceWithBus s = serviceContaining("收集 25 枚金币");
        assertEquals(0, s.service().completedRewardCoins());
        for (int i = 0; i < 25; i++) {
            s.bus().publish(new CoinCollectedEvent(i, 1, 10));
        }
        assertEquals(s.mission().rewardCoins(), s.service().completedRewardCoins());
    }

    @Test
    void templatePoolHasAtLeastTwelveMissions() {
        assertTrue(MissionService.TEMPLATE_COUNT >= 12,
                "expected >= 12 mission templates, got " + MissionService.TEMPLATE_COUNT);
    }

    @Test
    void nearMissMissionCountsNearMissEvents() {
        ServiceWithBus s = serviceContaining("擦身避开 5 个障碍");
        for (int i = 0; i < 4; i++) {
            s.bus().publish(new NearMissEvent(i, "JUMP"));
        }
        assertFalse(s.mission().isCompleted());
        s.bus().publish(new NearMissEvent(99, "SLIDE"));
        assertTrue(s.mission().isCompleted());
    }

    @Test
    void consecutiveRunsDoNotRepeatMissionsWhilePoolLasts() {
        MissionHistory history = new MissionHistory();
        Random random = new Random(7);
        Set<String> seen = new HashSet<>();
        // 4 runs x 3 missions = 12 <= 13 templates: all must be distinct.
        for (int run = 0; run < 4; run++) {
            MissionService service = new MissionService(new EventBus(), random, history);
            for (Mission m : service.missions()) {
                assertTrue(seen.add(m.description()),
                        "run " + run + " repeated mission: " + m.description());
            }
        }
        assertEquals(12, seen.size());
    }

    @Test
    void pickingKeepsWorkingAfterPoolIsExhausted() {
        MissionHistory history = new MissionHistory();
        Random random = new Random(11);
        // 10 runs far exceed the pool; every run must still get 3 distinct missions.
        for (int run = 0; run < 10; run++) {
            MissionService service = new MissionService(new EventBus(), random, history);
            Set<String> descriptions = new HashSet<>();
            for (Mission m : service.missions()) {
                descriptions.add(m.description());
            }
            assertEquals(MissionService.MISSIONS_PER_RUN, descriptions.size());
        }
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
