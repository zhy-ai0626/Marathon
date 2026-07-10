package com.ycom.system;

import com.ycom.entity.Player;
import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.ScoreAddEvent;

/**
 * Tracks score and coin economy for a single run.
 *
 * <p>Score = forward distance (scaled by the player's current score
 * multiplier; backwards movement never subtracts) + bonus points from
 * {@code CoinCollectedEvent} / {@code ScoreAddEvent} subscriptions.
 * The coin wallet is seeded from the account at run start and can be
 * spent mid-run (e.g. coin revives); {@code runCoinsEarned} separately
 * counts coins collected this run so settlement credits the account
 * correctly even after spending.
 */
public class ScoreSystem {
    private final Player player;
    private volatile double distance = 0.0;
    private double lastPlayerZ = 0.0;
    private volatile int coinCount = 0;
    private volatile int runCoinsEarned = 0;
    private volatile int bonusScore = 0;
    private volatile double flowMultiplier = 1.0;

    public ScoreSystem(EventBus eventBus, Player player) {
        this.player = player;
        eventBus.subscribe(CoinCollectedEvent.class, event -> {
            coinCount++;
            runCoinsEarned++;
            bonusScore += event.value();
        });
        eventBus.subscribe(ScoreAddEvent.class, event -> bonusScore += event.points());
    }

    public void update(double dt, double playerZ) {
        double delta = Math.max(0.0, playerZ - lastPlayerZ);
        distance += delta * player.currentScoreMultiplier() * flowMultiplier;
        lastPlayerZ = playerZ;
    }

    /** Applied by the flow/combo system; 1.0 when not flowing. */
    public void setFlowMultiplier(double multiplier) {
        flowMultiplier = Math.max(1.0, multiplier);
    }

    public boolean trySpendCoins(int amount) {
        if (coinCount < amount) {
            return false;
        }
        coinCount -= amount;
        return true;
    }

    public int getCoins() {
        return coinCount;
    }

    public int getRunCoinsEarned() {
        return runCoinsEarned;
    }

    public void setCoins(int n) {
        coinCount = Math.max(0, n);
    }

    public int getScore() {
        return (int) distance + bonusScore;
    }
}
