package com.ycom.system.mission;

import com.ycom.event.BoostActivatedEvent;
import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.MagnetActivatedEvent;
import com.ycom.event.NearMissEvent;
import com.ycom.event.ObstacleDestroyedEvent;
import com.ycom.event.RevivalCollectedEvent;
import com.ycom.event.ScoreMultiplierActivatedEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

/**
 * Picks three random missions for one run and tracks their progress.
 *
 * <p>Event-driven goals (coins, power-ups, near-misses, smashed obstacles)
 * advance via {@link EventBus} subscriptions registered at construction;
 * distance and score goals advance through {@link #update}. The completed
 * missions' coin rewards are added to the wallet at run settlement via
 * {@link #completedRewardCoins()}.
 *
 * <p>Successive runs avoid repeating templates: picks are recorded in a
 * {@link MissionHistory} (shared across runs for the real game, injectable
 * for tests) and templates used in the last {@link MissionHistory#WINDOW_RUNS}
 * runs are only chosen once fresher ones have run out.
 */
public final class MissionService {

    public static final int MISSIONS_PER_RUN = 3;
    public static final int TEMPLATE_COUNT = 13;

    private static final MissionHistory SHARED_HISTORY = new MissionHistory();

    private final List<Mission> missions;
    private final List<Mission> distanceMissions = new ArrayList<>();
    private final List<Mission> scoreMissions = new ArrayList<>();

    public MissionService(EventBus eventBus) {
        this(eventBus, new Random(), SHARED_HISTORY);
    }

    /** Seeded but still sharing the cross-run template history (production runs). */
    public static MissionService seededShared(EventBus eventBus, Random random) {
        return new MissionService(eventBus, random, SHARED_HISTORY);
    }

    /** Seeded but memory-less: every construction sees the full pool. */
    public MissionService(EventBus eventBus, Random random) {
        this(eventBus, random, new MissionHistory());
    }

    public MissionService(EventBus eventBus, Random random, MissionHistory history) {
        List<Integer> templateIds = new ArrayList<>();
        for (int i = 0; i < TEMPLATE_COUNT; i++) templateIds.add(i);
        Collections.shuffle(templateIds, random);
        // Stable sort: fresh templates first, then least recently used;
        // the shuffle above breaks ties randomly within each rank.
        templateIds.sort(Comparator.comparingInt(history::recencyRank));

        List<Integer> chosen = List.copyOf(templateIds.subList(0, MISSIONS_PER_RUN));
        List<Mission> picked = new ArrayList<>(MISSIONS_PER_RUN);
        for (int id : chosen) {
            picked.add(create(id, eventBus));
        }
        missions = List.copyOf(picked);
        history.record(chosen);
    }

    private Mission create(int templateId, EventBus bus) {
        switch (templateId) {
            case 0 -> {
                return coinMission(bus, 25, 50);
            }
            case 1 -> {
                return distanceMission(1500, 60);
            }
            case 2 -> {
                return scoreMission(3000, 60);
            }
            case 3 -> {
                Mission m = new Mission("拾取 3 个道具", 3, 40);
                bus.subscribe(MagnetActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(BoostActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(ScoreMultiplierActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(RevivalCollectedEvent.class, e -> m.addProgress(1));
                return m;
            }
            case 4 -> {
                return smashMission(bus, 2, 80);
            }
            case 5 -> {
                return coinMission(bus, 60, 90);
            }
            case 6 -> {
                return distanceMission(3000, 100);
            }
            case 7 -> {
                return scoreMission(6000, 100);
            }
            case 8 -> {
                return nearMissMission(bus, 5, 70);
            }
            case 9 -> {
                return nearMissMission(bus, 12, 120);
            }
            case 10 -> {
                Mission m = new Mission("拾取 2 个磁铁", 2, 60);
                bus.subscribe(MagnetActivatedEvent.class, e -> m.addProgress(1));
                return m;
            }
            case 11 -> {
                Mission m = new Mission("拾取 2 个冲刺饮料", 2, 60);
                bus.subscribe(BoostActivatedEvent.class, e -> m.addProgress(1));
                return m;
            }
            default -> {
                return smashMission(bus, 5, 130);
            }
        }
    }

    private Mission coinMission(EventBus bus, int target, int reward) {
        Mission m = new Mission("收集 " + target + " 枚金币", target, reward);
        bus.subscribe(CoinCollectedEvent.class, e -> m.addProgress(1));
        return m;
    }

    private Mission nearMissMission(EventBus bus, int target, int reward) {
        Mission m = new Mission("擦身避开 " + target + " 个障碍", target, reward);
        bus.subscribe(NearMissEvent.class, e -> m.addProgress(1));
        return m;
    }

    private Mission smashMission(EventBus bus, int target, int reward) {
        Mission m = new Mission("冲刺撞碎 " + target + " 个障碍", target, reward);
        bus.subscribe(ObstacleDestroyedEvent.class, e -> m.addProgress(1));
        return m;
    }

    private Mission distanceMission(int target, int reward) {
        Mission m = new Mission("奔跑 " + target + " 米", target, reward);
        distanceMissions.add(m);
        return m;
    }

    private Mission scoreMission(int target, int reward) {
        Mission m = new Mission("达到 " + target + " 分", target, reward);
        scoreMissions.add(m);
        return m;
    }

    /** Feeds the distance/score goals; called once per physics tick. */
    public void update(double playerZ, int score) {
        for (Mission m : distanceMissions) m.raiseProgressTo((int) playerZ);
        for (Mission m : scoreMissions) m.raiseProgressTo(score);
    }

    /** The three missions of this run, in display order (immutable list). */
    public List<Mission> missions() {
        return missions;
    }

    /** Sum of the rewards of all currently completed missions. */
    public int completedRewardCoins() {
        int total = 0;
        for (Mission m : missions) {
            if (m.isCompleted()) total += m.rewardCoins();
        }
        return total;
    }
}
