package com.ycom.system;

import com.ycom.entity.Player;
import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.ScoreAddEvent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScoreSystemTest {

    private EventBus eventBus;
    private Player player;
    private ScoreSystem score;

    @BeforeEach
    void setUp() {
        eventBus = new EventBus();
        player = new Player();
        score = new ScoreSystem(eventBus, player);
    }

    @Test
    void distanceAccumulatesFromForwardMovement() {
        score.update(0.016, 10.0);
        score.update(0.016, 25.0);
        assertEquals(25, score.getScore());
    }

    @Test
    void movingBackwardsNeverReducesScore() {
        score.update(0.016, 30.0);
        score.update(0.016, 20.0);
        assertEquals(30, score.getScore());
    }

    @Test
    void scoreMultiplierScalesDistanceGain() {
        score.update(0.016, 10.0);
        player.setScoreMultiplier(2.0);
        score.update(0.016, 20.0);
        assertEquals(10 + 20, score.getScore());
    }

    @Test
    void coinEventsIncreaseWalletRunCountAndBonusScore() {
        eventBus.publish(new CoinCollectedEvent(1L, 1L, 10));
        eventBus.publish(new CoinCollectedEvent(2L, 1L, 10));
        assertEquals(2, score.getCoins());
        assertEquals(2, score.getRunCoinsEarned());
        assertEquals(20, score.getScore());
    }

    @Test
    void scoreAddEventRaisesBonusOnly() {
        eventBus.publish(new ScoreAddEvent(25, "obstacle break"));
        assertEquals(25, score.getScore());
        assertEquals(0, score.getCoins());
    }

    @Test
    void trySpendCoinsRespectsBalance() {
        score.setCoins(100);
        assertTrue(score.trySpendCoins(60));
        assertEquals(40, score.getCoins());
        assertFalse(score.trySpendCoins(41));
        assertEquals(40, score.getCoins());
    }

    @Test
    void spendingCoinsDoesNotTouchRunEarnings() {
        eventBus.publish(new CoinCollectedEvent(1L, 1L, 10));
        score.setCoins(500);
        score.trySpendCoins(300);
        assertEquals(1, score.getRunCoinsEarned());
    }

    @Test
    void setCoinsClampsNegativeToZero() {
        score.setCoins(-5);
        assertEquals(0, score.getCoins());
    }
}
