package com.ycom.system.mission;

import com.ycom.event.BoostActivatedEvent;
import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.MagnetActivatedEvent;
import com.ycom.event.ObstacleDestroyedEvent;
import com.ycom.event.RevivalCollectedEvent;
import com.ycom.event.ScoreMultiplierActivatedEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Picks three random missions for one run and tracks their progress.
 *
 * <p>Event-driven goals (coins, power-ups, smashed obstacles) advance via
 * {@link EventBus} subscriptions registered at construction; distance and
 * score goals advance through {@link #update}. The completed missions'
 * coin rewards are added to the wallet at run settlement via
 * {@link #completedRewardCoins()}.
 */
public final class MissionService {

    public static final int MISSIONS_PER_RUN = 3;
    private static final int TEMPLATE_COUNT = 5;

    private final List<Mission> missions;
    private Mission distanceMission;
    private Mission scoreMission;

    public MissionService(EventBus eventBus) {
        this(eventBus, new Random());
    }

    public MissionService(EventBus eventBus, Random random) {
        List<Integer> templateIds = new ArrayList<>();
        for (int i = 0; i < TEMPLATE_COUNT; i++) templateIds.add(i);
        Collections.shuffle(templateIds, random);

        List<Mission> picked = new ArrayList<>(MISSIONS_PER_RUN);
        for (int i = 0; i < MISSIONS_PER_RUN; i++) {
            picked.add(create(templateIds.get(i), eventBus));
        }
        missions = List.copyOf(picked);
    }

    private Mission create(int templateId, EventBus bus) {
        switch (templateId) {
            case 0 -> {
                Mission m = new Mission("COLLECT 25 COINS", 25, 50);
                bus.subscribe(CoinCollectedEvent.class, e -> m.addProgress(1));
                return m;
            }
            case 1 -> {
                distanceMission = new Mission("RUN 1500 METERS", 1500, 60);
                return distanceMission;
            }
            case 2 -> {
                scoreMission = new Mission("REACH 3000 SCORE", 3000, 60);
                return scoreMission;
            }
            case 3 -> {
                Mission m = new Mission("GRAB 3 POWER-UPS", 3, 40);
                bus.subscribe(MagnetActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(BoostActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(ScoreMultiplierActivatedEvent.class, e -> m.addProgress(1));
                bus.subscribe(RevivalCollectedEvent.class, e -> m.addProgress(1));
                return m;
            }
            default -> {
                Mission m = new Mission("SMASH 2 OBSTACLES WHILE BOOSTED", 2, 80);
                bus.subscribe(ObstacleDestroyedEvent.class, e -> m.addProgress(1));
                return m;
            }
        }
    }

    /** Feeds the distance/score goals; called once per physics tick. */
    public void update(double playerZ, int score) {
        if (distanceMission != null) distanceMission.raiseProgressTo((int) playerZ);
        if (scoreMission != null) scoreMission.raiseProgressTo(score);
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
