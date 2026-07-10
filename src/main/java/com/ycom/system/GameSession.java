package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.PhysicsSnapshot;
import com.ycom.core.TimeManager;
import com.ycom.entity.EntityUpdateContext;
import com.ycom.event.EventBus;
import com.ycom.world.GameWorld;

/**
 * One run of the game: owns the world and every per-run system.
 *
 * <p>A session is created fresh for each run and thrown away afterwards, so
 * no per-run state can leak between runs or between accounts. It is
 * deliberately account-agnostic: starting balances come in through the
 * constructor and final balances leave through {@link #score()},
 * {@link #coins()} and {@link #capsules()} — persistence is the caller's
 * concern.</p>
 */
public class GameSession {

    private final EventBus eventBus;
    private final GameWorld world;
    private final SpawnSystem spawnSystem;
    private final ScoreSystem scoreSystem;
    private final EffectSystem effectSystem;
    private final CollisionSystem collisionSystem;
    private final ParticleSystem particleSystem;
    private final ReviveService reviveService;
    private final com.ycom.system.mission.MissionService missionService;
    private boolean pendingHeadStart;

    /**
     * @param headStart    when true the run opens with a speed boost (a
     *                     consumed HEAD START item from the shop)
     * @param onPlayerDied invoked (on the physics thread) when a fatal hit is
     *                     confirmed; the caller decides between offering a
     *                     revive and ending the run
     */
    public GameSession(Config.Difficulty difficulty, int startingCoins, int startingCapsules, boolean headStart, Runnable onPlayerDied) {
        TimeManager.reset(difficulty);
        eventBus = new EventBus();
        world = new GameWorld();
        spawnSystem = new SpawnSystem(world, difficulty);
        scoreSystem = new ScoreSystem(eventBus, world.getPlayer());
        effectSystem = new EffectSystem();
        collisionSystem = new CollisionSystem(world, eventBus);
        particleSystem = new ParticleSystem();
        reviveService = new ReviveService();
        missionService = new com.ycom.system.mission.MissionService(eventBus);
        scoreSystem.setCoins(startingCoins);
        world.getPlayer().setRevivalCount(startingCapsules);
        pendingHeadStart = headStart;
        RunEventHandlers.register(eventBus, world, particleSystem, effectSystem, onPlayerDied);
    }

    /** Advances the whole simulation by one fixed physics step. */
    public void update(double dt, InputSystem input) {
        if (pendingHeadStart) {
            // Applied on the first tick (not in the constructor) so the
            // effect starts with a fully wired update context.
            pendingHeadStart = false;
            effectSystem.addEffect(
                    new com.ycom.system.effect.BoostEffect(Config.BOOST_DURATION, Config.BOOST_WORLD_RATE, Config.BOOST_BGM_RATE),
                    new EntityUpdateContext(input, eventBus, world.getPlayer(), dt, world));
        }
        TimeManager.update(dt);
        double worldDt = TimeManager.getScaledDeltaTime(dt);
        world.update(worldDt, dt, input, eventBus);
        effectSystem.update(dt, new EntityUpdateContext(input, eventBus, world.getPlayer(), dt, world));
        spawnSystem.update(world.getPlayer().getZ());
        collisionSystem.update();
        scoreSystem.update(worldDt, world.getPlayer().getZ());
        particleSystem.update(worldDt, world.getPlayer().getZ());
        missionService.update(world.getPlayer().getZ(), scoreSystem.getScore());
    }

    /** The three random missions of this run (immutable list). */
    public java.util.List<com.ycom.system.mission.Mission> missions() {
        return missionService.missions();
    }

    /** Coin reward earned from missions completed so far this run. */
    public int missionRewardCoins() {
        return missionService.completedRewardCoins();
    }

    public int score() {
        return scoreSystem.getScore();
    }

    /** Current wallet total (seeded from the account, minus revive spending). */
    public int coins() {
        return scoreSystem.getCoins();
    }

    /** Coins picked up during this run only. */
    public int runCoinsEarned() {
        return scoreSystem.getRunCoinsEarned();
    }

    public int capsules() {
        return world.getPlayer().revivalCount();
    }

    public boolean isWinReached() {
        return scoreSystem.getScore() >= Config.GAME_WIN_SCORE;
    }

    public ParticleSystem particles() {
        return particleSystem;
    }

    // ---------- revive ----------

    public boolean canOfferRevive() {
        return reviveService.canOfferRevive(world.getPlayer(), scoreSystem);
    }

    public boolean canCapsuleRevive() {
        return world.getPlayer().hasRevival();
    }

    /** Cost of the next coin revive, or {@link Integer#MAX_VALUE} when maxed out. */
    public int coinReviveCost() {
        return reviveService.currentCoinReviveCost(world.getPlayer());
    }

    public boolean canCoinRevive() {
        int cost = coinReviveCost();
        return cost != Integer.MAX_VALUE && scoreSystem.getCoins() >= cost;
    }

    public boolean reviveWithCapsule() {
        return reviveService.useCapsule(world.getPlayer(), world, eventBus, effectSystem);
    }

    public boolean reviveWithCoins() {
        return reviveService.useCoins(world.getPlayer(), scoreSystem, world, eventBus, effectSystem);
    }

    /** Immutable snapshot of the simulation for the render thread. */
    public PhysicsSnapshot snapshot(boolean dyingAnimation, boolean awaitingRevival, double deathTimer) {
        return new PhysicsSnapshot(
                world.renderFrame(),
                scoreSystem.getScore(),
                scoreSystem.getCoins(),
                scoreSystem.getRunCoinsEarned(),
                world.getPlayer().getZ(),
                world.getPlayer().revivalCount(),
                TimeManager.getWorldRate(),
                dyingAnimation,
                awaitingRevival,
                deathTimer,
                particleSystem.getSnapshot(),
                effectSystem.getSnapshot(),
                missionService.missions());
    }
}
