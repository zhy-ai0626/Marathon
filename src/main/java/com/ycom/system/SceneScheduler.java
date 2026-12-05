package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.DifficultyCurve;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class SceneScheduler {
    private static final List<Chunk> FILLER_POOL = List.of(
            ChunkLibrary.MIXED_SAFE_ROW,
            ChunkLibrary.SINGLE_LANE_COIN_STRING,
            ChunkLibrary.JUMP_COIN_REWARD,
            ChunkLibrary.SLIDE_COIN_REWARD,
            ChunkLibrary.COIN_CURVE,
            ChunkLibrary.CONTAINER_CLIMB,
            ChunkLibrary.TRAIN_CENTER_DOUBLE_JUMP
    );

    private static final List<Chunk> ENDLESS_FILLER_POOL = List.of(
            ChunkLibrary.MIXED_SAFE_ROW,
            ChunkLibrary.SINGLE_LANE_COIN_STRING,
            ChunkLibrary.JUMP_COIN_REWARD,
            ChunkLibrary.SLIDE_COIN_REWARD,
            ChunkLibrary.COIN_CURVE,
            ChunkLibrary.CONTAINER_CLIMB,
            ChunkLibrary.TRAIN_CENTER_DOUBLE_JUMP,
            ChunkLibrary.HURDLE_RHYTHM,
            ChunkLibrary.BRANCH_GATES_TRIPLE,
            ChunkLibrary.RISK_REWARD_GATE,
            ChunkLibrary.TRIPLE_CHOICE_ROW,
            ChunkLibrary.LOW_HIGH_SPRINT,
            ChunkLibrary.SWEEPER_GATE,
            ChunkLibrary.RAMP_RIDGE_RUN
    );

    private static final double ENDLESS_PROCEDURAL_FILLER_CHANCE = 0.45;

    private static final List<Chunk> POWERUP_CHUNKS = List.of(
            ChunkLibrary.ENERGY_DRINK_PICKUP,
            ChunkLibrary.MAGNET_PICKUP,
            ChunkLibrary.TREADMILL_PICKUP,
            ChunkLibrary.REVIVAL_PICKUP,
            ChunkLibrary.RANDOM_BOX_PICKUP
    );

    private final Config.Difficulty difficulty;
    private final ChunkPicker fillerPicker;
    private final ChunkPicker powerupPicker;
    private final Random rand;
    private final boolean endless;
    private final List<Scene> cycleQueue = new ArrayList<>();

    private Scene currentScene = null;
    private List<Chunk> currentSceneChunks = null;
    private int chunkInSceneIdx = 0;
    private int fillerRemaining = 0;
    private boolean tutorialDone = false;
    private double lastPowerupElapsedSeconds = 0.0;

    public SceneScheduler(Config.Difficulty difficulty) {
        this(difficulty, new Random());
    }

    /** Seeded variant: scene order and chunk picks derive from {@code rand}. */
    public SceneScheduler(Config.Difficulty difficulty, Random rand) {
        this(difficulty, rand, false);
    }

    /** Seeded variant with optional endless scene escalation. */
    public SceneScheduler(Config.Difficulty difficulty, Random rand, boolean endless) {
        this.difficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        this.rand = rand;
        this.endless = endless;
        List<Chunk> pool = endless ? ENDLESS_FILLER_POOL : FILLER_POOL;
        this.fillerPicker = new ChunkPicker(this.difficulty, pool, rand, endless);
        this.powerupPicker = new ChunkPicker(this.difficulty, POWERUP_CHUNKS, rand, endless);
    }

    public Chunk next(double elapsedSeconds) {
        if (elapsedSeconds - lastPowerupElapsedSeconds > Config.MAX_POWERUP_GAP_SECONDS) {
            Chunk p = powerupPicker.pick(elapsedSeconds);
            lastPowerupElapsedSeconds = elapsedSeconds;
            return p;
        }
        Chunk c = nextNormal(elapsedSeconds);
        if (c.isPowerup) {
            lastPowerupElapsedSeconds = elapsedSeconds;
        }
        return c;
    }

    private Chunk nextNormal(double elapsedSeconds) {
        if (currentScene != null) {
            Chunk c = currentSceneChunks.get(chunkInSceneIdx);
            chunkInSceneIdx++;
            if (chunkInSceneIdx >= currentSceneChunks.size()) {
                currentScene = null;
                currentSceneChunks = null;
                fillerRemaining = DifficultyCurve.fillerChunksBetweenScenes(endless, elapsedSeconds);
            }
            return c;
        }

        if (fillerRemaining > 0) {
            fillerRemaining--;
            return drawFiller(elapsedSeconds);
        }

        Scene nextScene = pickNextScene(elapsedSeconds);
        if (nextScene == null) {
            return drawFiller(elapsedSeconds);
        }
        currentScene = nextScene;
        if (nextScene == SceneLibrary.TUTORIAL_START) {
            currentSceneChunks = nextScene.chunks;
        } else {
            currentSceneChunks = new ArrayList<>(nextScene.chunks);
            Collections.shuffle(currentSceneChunks, rand);
        }
        chunkInSceneIdx = 0;
        return nextNormal(elapsedSeconds);
    }

    private Chunk drawFiller(double elapsedSeconds) {
        if (endless && tutorialDone && rand.nextDouble() < ENDLESS_PROCEDURAL_FILLER_CHANCE) {
            Config.Difficulty effective = DifficultyCurve.effectiveDifficulty(difficulty, true, elapsedSeconds);
            double budget = DifficultyCurve.dangerBudget(difficulty, true, elapsedSeconds)
                    * RunDirector.chapterAt(elapsedSeconds).dangerMultiplier;
            return EndlessChunkGenerator.generate(effective, budget, elapsedSeconds, rand);
        }
        return fillerPicker.pick(elapsedSeconds);
    }

    private Scene pickNextScene(double elapsedSeconds) {
        if (!tutorialDone) {
            tutorialDone = true;
            return SceneLibrary.TUTORIAL_START;
        }
        if (cycleQueue.isEmpty()) {
            Config.Difficulty effective = DifficultyCurve.effectiveDifficulty(difficulty, endless, elapsedSeconds);
            List<Scene> eligible = new ArrayList<>();
            addEligibleScenes(SceneLibrary.ALL, effective, elapsedSeconds, eligible);
            if (endless) {
                addEligibleScenes(SceneLibrary.ENDLESS_SCENES, effective, elapsedSeconds, eligible);
            }
            if (eligible.isEmpty()) {
                return null;
            }
            Collections.shuffle(eligible, rand);
            cycleQueue.addAll(eligible);
        }
        return cycleQueue.remove(0);
    }

    private static void addEligibleScenes(List<Scene> source, Config.Difficulty effective,
                                          double elapsedSeconds, List<Scene> out) {
        for (Scene s : source) {
            if (s == SceneLibrary.TUTORIAL_START) continue;
            if (!s.allowed.contains(effective)) continue;
            if (elapsedSeconds < s.unlockAfterSeconds) continue;
            out.add(s);
        }
    }
}
