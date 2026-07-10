package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.entity.Obstacle;
import com.ycom.entity.Player;
import com.ycom.event.EventBus;
import com.ycom.world.GameWorld;

import javafx.scene.paint.Color;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviveServiceTest {

    private ReviveService revive;
    private GameWorld world;
    private Player player;
    private EventBus eventBus;
    private ScoreSystem score;
    private EffectSystem effects;

    @BeforeEach
    void setUp() {
        revive = new ReviveService();
        world = new GameWorld();
        player = world.getPlayer();
        eventBus = new EventBus();
        score = new ScoreSystem(eventBus, player);
        effects = new EffectSystem();
    }

    @Test
    void coinReviveCostFollowsTheConfiguredLadder() {
        assertEquals(Config.COIN_REVIVE_COSTS[0], revive.currentCoinReviveCost(player));
        player.onCoinRevive();
        assertEquals(Config.COIN_REVIVE_COSTS[1], revive.currentCoinReviveCost(player));
        player.onCoinRevive();
        assertEquals(Config.COIN_REVIVE_COSTS[2], revive.currentCoinReviveCost(player));
        player.onCoinRevive();
        assertEquals(Integer.MAX_VALUE, revive.currentCoinReviveCost(player), "ladder exhausted");
    }

    @Test
    void reviveIsOfferedWithCapsuleOrEnoughCoins() {
        assertFalse(revive.canOfferRevive(player, score), "broke and capsule-less");

        score.setCoins(Config.COIN_REVIVE_COSTS[0]);
        assertTrue(revive.canOfferRevive(player, score), "enough coins");

        score.setCoins(0);
        player.setRevivalCount(1);
        assertTrue(revive.canOfferRevive(player, score), "capsule available");
    }

    @Test
    void useCapsuleConsumesExactlyOneAndGrantsInvincibility() {
        player.setRevivalCount(2);
        assertTrue(revive.useCapsule(player, world, eventBus, effects));
        assertEquals(1, player.revivalCount());
        assertTrue(effects.hasEffect("revive"), "revive invincibility must be active");

        player.setRevivalCount(0);
        assertFalse(revive.useCapsule(player, world, eventBus, effects));
    }

    @Test
    void useCoinsSpendsWalletAndClimbsTheLadder() {
        score.setCoins(Config.COIN_REVIVE_COSTS[0] + 50);
        assertTrue(revive.useCoins(player, score, world, eventBus, effects));
        assertEquals(50, score.getCoins());
        assertEquals(1, player.coinRevivesUsed());

        assertFalse(revive.useCoins(player, score, world, eventBus, effects),
                "second revive costs more than remaining balance");
        assertEquals(50, score.getCoins());
    }

    @Test
    void clearNearbyObstaclesOnlyRemovesObstaclesInsideTheWindow() {
        double z = 100.0;
        Obstacle justAhead = obstacleAt(z + Config.REVIVE_CLEAR_RADIUS - 1.0);
        Obstacle farAhead = obstacleAt(z + Config.REVIVE_CLEAR_RADIUS + 5.0);
        Obstacle justBehind = obstacleAt(z - Config.REVIVE_CLEAR_BEHIND_DISTANCE + 0.5);
        Obstacle farBehind = obstacleAt(z - Config.REVIVE_CLEAR_BEHIND_DISTANCE - 5.0);

        revive.clearNearbyObstacles(world, z);

        assertFalse(justAhead.isActive());
        assertTrue(farAhead.isActive());
        assertFalse(justBehind.isActive());
        assertTrue(farBehind.isActive());
    }

    private Obstacle obstacleAt(double z) {
        Obstacle obstacle = new Obstacle(0, 0, z, 2, 2, 2, Color.RED, Obstacle.AvoidMethod.JUMP);
        // Bypass addObject(): pending objects only merge during world.update(),
        // which needs a live InputSystem this headless test does not have.
        world.getObjects().add(obstacle);
        return obstacle;
    }
}
