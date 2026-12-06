package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.DifficultyCurve;
import com.ycom.core.GameMode;
import com.ycom.core.PhysicsSnapshot;
import com.ycom.core.RunRng;
import com.ycom.core.TimeManager;
import com.ycom.entity.EntityUpdateContext;
import com.ycom.event.EventBus;
import com.ycom.event.GameOverEvent;
import com.ycom.world.GameWorld;

import java.util.List;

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
    private final FlowSystem flowSystem;
    private final NearMissDetector nearMissDetector;
    private final GameMode mode;
    private final long seed;
    private final Runnable onPlayerDied;
    private boolean pendingHeadStart;
    private boolean pendingPlayerDeath;
    private String lastCollisionType;
    private boolean reviveUsed;
    private int ticks;

    public GameSession(Config.Difficulty difficulty, int startingCoins, int startingCapsules, boolean headStart, Runnable onPlayerDied) {
        this(difficulty, GameMode.TARGET_RUN, startingCoins, startingCapsules, headStart, onPlayerDied);
    }

    /** Non-daily runs draw a fresh master seed; the run itself is still fully seeded. */
    public GameSession(Config.Difficulty difficulty, GameMode mode, int startingCoins, int startingCapsules, boolean headStart, Runnable onPlayerDied) {
        this(difficulty, mode, new java.util.Random().nextLong(), startingCoins, startingCapsules, headStart, onPlayerDied);
    }

    /**
     * @param seed         master seed for this run — every gameplay random
     *                     stream (spawning, missions, item rolls, particles)
     *                     derives from it, so equal seeds reproduce the run
     * @param headStart    when true the run opens with a speed boost (a
     *                     consumed HEAD START item from the shop)
     * @param onPlayerDied invoked on the physics thread after the fatal tick
     *                     has finished; the caller can then offer a revive or end the run
     */
    public GameSession(Config.Difficulty difficulty, GameMode mode, long seed, int startingCoins, int startingCapsules, boolean headStart, Runnable onPlayerDied) {
        this(difficulty, mode, seed, startingCoins, startingCapsules, headStart, onPlayerDied, false);
    }

    /**
     * @param isolatedMissionHistory when true the session rolls missions from
     *                               a private, memory-less history so offline
     *                               ghost re-simulations never mutate the
     *                               shared anti-repeat history of live runs
     */
    public GameSession(Config.Difficulty difficulty, GameMode mode, long seed, int startingCoins, int startingCapsules, boolean headStart, Runnable onPlayerDied, boolean isolatedMissionHistory) {
        this(difficulty, mode, seed, startingCoins, startingCapsules, headStart, onPlayerDied,
                isolatedMissionHistory, null, true, 0, true);
    }

    /** Live run overload allowing legacy Endless rules when racing an older ghost replay. */
    public GameSession(Config.Difficulty difficulty, GameMode mode, long seed, int startingCoins, int startingCapsules,
                       boolean headStart, Runnable onPlayerDied, boolean isolatedMissionHistory, boolean endlessV2Rules) {
        this(difficulty, mode, seed, startingCoins, startingCapsules, headStart, onPlayerDied,
                isolatedMissionHistory, null, true, 0, endlessV2Rules);
    }

    /** Re-simulates a recorded replay using matching Endless rules (v1 legacy vs. v2). */
    public static GameSession forReplay(Config.Difficulty difficulty, GameMode mode, long seed,
                                        int startingCoins, int startingCapsules, boolean headStart,
                                        boolean endlessV2Rules, Runnable onPlayerDied) {
        return new GameSession(difficulty, mode, seed, startingCoins, startingCapsules, headStart,
                onPlayerDied, true, null, true, 0, endlessV2Rules);
    }

    /** Runs a pre-generated obstacle course listed in ascending Z order. */
    public static GameSession forObstacleCourse(Config.Difficulty difficulty, long seed, List<EntitySpec> obstacles,
                                                boolean renderSnapshots, Runnable onPlayerDied) {
        return forObstacleCourse(difficulty, seed, obstacles, renderSnapshots, onPlayerDied, 0);
    }

    /** Runs a pre-generated course starting at an offset on the normal speed curve. */
    public static GameSession forObstacleCourse(Config.Difficulty difficulty, long seed, List<EntitySpec> obstacles,
                                                boolean renderSnapshots, Runnable onPlayerDied, int startSpeedSeconds) {
        return new GameSession(difficulty, GameMode.ENDLESS, seed, 0, 0, false, onPlayerDied,
                true, List.copyOf(obstacles), renderSnapshots, startSpeedSeconds, false);
    }

    /** Runs a live Endless v2 session for headless AI evaluation or training. */
    public static GameSession forEndlessTraining(Config.Difficulty difficulty, long seed,
                                                 boolean renderSnapshots, Runnable onPlayerDied,
                                                 int startSpeedSeconds) {
        return new GameSession(difficulty, GameMode.ENDLESS, seed, 0, 0, false, onPlayerDied,
                true, null, renderSnapshots, startSpeedSeconds, true);
    }

    private GameSession(Config.Difficulty difficulty, GameMode mode, long seed, int startingCoins, int startingCapsules,
                        boolean headStart, Runnable onPlayerDied, boolean isolatedMissionHistory,
                        List<EntitySpec> fixedObstacles, boolean renderSnapshots, int startSpeedSeconds,
                        boolean endlessV2Rules) {
        this.mode = mode == null ? GameMode.TARGET_RUN : mode;
        this.seed = seed;
        this.onPlayerDied = onPlayerDied;
        boolean endlessScaling = (this.mode == GameMode.ENDLESS && fixedObstacles == null && endlessV2Rules);
        RunRng rng = new RunRng(seed);
        TimeManager.reset(difficulty, endlessScaling, startSpeedSeconds);
        eventBus = new EventBus();
        world = new GameWorld(renderSnapshots);
        world.setRandom(rng.stream("gameplay"));
        spawnSystem = new SpawnSystem(world, difficulty, rng.stream("spawn"), fixedObstacles, endlessScaling);
        scoreSystem = new ScoreSystem(eventBus, world.getPlayer());
        effectSystem = new EffectSystem();
        collisionSystem = new CollisionSystem(world, eventBus);
        particleSystem = new ParticleSystem(rng.stream("particles"));
        reviveService = new ReviveService();
        missionService = isolatedMissionHistory
                ? new com.ycom.system.mission.MissionService(eventBus, rng.stream("missions"))
                : com.ycom.system.mission.MissionService.seededShared(eventBus, rng.stream("missions"));
        flowSystem = new FlowSystem(eventBus);
        nearMissDetector = new NearMissDetector(world, eventBus);
        scoreSystem.setCoins(startingCoins);
        world.getPlayer().setRevivalCount(startingCapsules);
        pendingHeadStart = headStart;
        // Record the first fatal hit in the tick before marking the death callback pending.
        eventBus.subscribe(GameOverEvent.class, event -> {
            if (!pendingPlayerDeath) {
                lastCollisionType = event.reason();
            }
        });
        RunEventHandlers.register(eventBus, world, particleSystem, effectSystem, () -> pendingPlayerDeath = true);
    }

    /** Master seed of this run (shown in debug overlay, recorded in replays). */
    public long seed() {
        return seed;
    }

    /** Number of fixed physics ticks simulated so far (the replay time base). */
    public int ticks() {
        return ticks;
    }

    /** Obstacle avoidance type from the latest fatal collision, if any. */
    public String lastCollisionType() {
        return lastCollisionType;
    }

    /** The live player entity (read-only use, e.g. replay ghost sampling). */
    public com.ycom.entity.Player player() {
        return world.getPlayer();
    }

    /** Read-only view of active world objects (e.g. headless Endless observation). */
    public List<com.ycom.entity.GameObject> worldObjects() {
        return java.util.Collections.unmodifiableList(world.getObjects());
    }

    /** Adds an object directly to the underlying world (testing only). */
    public void addWorldObject(com.ycom.entity.GameObject obj) {
        world.addObject(obj);
    }

    /** Advances the whole simulation by one fixed physics step. */
    /** Applies the active map's obstacle language to newly spawned chunks. */
    public void setObstacleKit(com.ycom.theme.ObstacleKit kit) {
        spawnSystem.setObstacleKit(kit);
    }

    public com.ycom.theme.ObstacleKit obstacleKit() {
        return spawnSystem.obstacleKit();
    }

    public void update(double dt, ActionInput input) {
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
        nearMissDetector.update();
        flowSystem.update(dt);
        scoreSystem.setFlowMultiplier(flowSystem.multiplier());
        scoreSystem.update(worldDt, world.getPlayer().getZ());
        particleSystem.update(worldDt, world.getPlayer().getZ());
        missionService.update(world.getPlayer().getZ(), scoreSystem.getScore());
        ticks++;
        if (pendingPlayerDeath) {
            pendingPlayerDeath = false;
            onPlayerDied.run();
        }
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

    /** Counts of power-ups picked up during this run, keyed by {@code ObjectKind} name. */
    public java.util.Map<String, Integer> pickupCounts() {
        return collisionSystem.pickupCounts();
    }

    /** Remaining active seconds for {@code effectId} ("magnet", "boost", "score_multiplier"), or 0. */
    public double effectRemainingSeconds(String effectId) {
        com.ycom.system.effect.PowerUpEffect effect = effectSystem.getEffect(effectId);
        return effect == null ? 0.0 : Math.max(0.0, effect.duration());
    }

    /** Whole meters travelled this run (the daily-board distance). */
    public int distanceMeters() {
        return (int) world.getPlayer().getZ();
    }

    /** Elapsed simulation seconds in this run. */
    public double elapsedSeconds() {
        return ticks * Config.FIXED_TIMESTEP_SECONDS;
    }

    /** Whole survival seconds in this run. */
    public int survivalSeconds() {
        return (int) Math.floor(elapsedSeconds());
    }

    /** Number of missions completed so far this run. */
    public int missionsCompletedCount() {
        int done = 0;
        for (com.ycom.system.mission.Mission m : missionService.missions()) {
            if (m.isCompleted()) done++;
        }
        return done;
    }

    public boolean isWinReached() {
        return mode.winReached(scoreSystem.getScore());
    }

    public GameMode mode() {
        return mode;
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
        boolean revived = reviveService.useCapsule(world.getPlayer(), world, eventBus, effectSystem);
        reviveUsed |= revived;
        return revived;
    }

    public boolean reviveWithCoins() {
        boolean revived = reviveService.useCoins(world.getPlayer(), scoreSystem, world, eventBus, effectSystem);
        reviveUsed |= revived;
        return revived;
    }

    /** True once any revive (capsule or coins) was accepted this run. */
    public boolean reviveUsed() {
        return reviveUsed;
    }

    /** Immutable snapshot of the simulation for the render thread. */
    public PhysicsSnapshot snapshot(boolean dyingAnimation, boolean awaitingRevival, double deathTimer) {
        return snapshot(dyingAnimation, awaitingRevival, deathTimer, null);
    }

    /** Snapshot including the ghost pose to draw this tick ({@code null} = no ghost). */
    public PhysicsSnapshot snapshot(boolean dyingAnimation, boolean awaitingRevival, double deathTimer,
                                    com.ycom.replay.GhostTrace.Sample ghost) {
        double elapsed = elapsedSeconds();
        int tier = mode == GameMode.ENDLESS ? DifficultyCurve.endlessTier(elapsed) : 0;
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
                missionService.missions(),
                RunDirector.chapterAt(TimeManager.getElapsedTime()).label,
                flowSystem.meter(),
                flowSystem.multiplier(),
                mode.label,
                ghost,
                mode,
                elapsed,
                tier);
    }
}
