package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.DifficultyCurve;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Random;

public class ChunkPicker {
    private final Config.Difficulty difficulty;
    private final List<Chunk> pool;
    private final Random rand;
    private final boolean endless;
    private final Deque<Chunk> recent = new ArrayDeque<>();

    public ChunkPicker(Config.Difficulty difficulty, List<Chunk> pool) {
        this(difficulty, pool, new Random());
    }

    /** Seeded variant for deterministic tests and the stress profile. */
    public ChunkPicker(Config.Difficulty difficulty, List<Chunk> pool, Random rand) {
        this(difficulty, pool, rand, false);
    }

    /** Seeded variant with optional endless difficulty and budget escalation. */
    public ChunkPicker(Config.Difficulty difficulty, List<Chunk> pool, Random rand, boolean endless) {
        this.difficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        this.pool = pool;
        this.rand = rand;
        this.endless = endless;
    }

    public Chunk pick(double elapsedSeconds) {
        double budget = DifficultyCurve.dangerBudget(difficulty, endless, elapsedSeconds)
                * RunDirector.chapterAt(elapsedSeconds).dangerMultiplier;
        Config.Difficulty effective = DifficultyCurve.effectiveDifficulty(difficulty, endless, elapsedSeconds);
        List<Chunk> avail = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        int totalWeight = 0;
        for (Chunk c : pool) {
            if (!c.allowed.contains(effective)) continue;
            if (elapsedSeconds < c.unlockAfterSeconds) continue;
            if (recent.contains(c)) continue;
            if (danger(c) > budget) continue;
            int w = effectiveWeight(c, elapsedSeconds);
            if (w <= 0) continue;
            avail.add(c);
            weights.add(w);
            totalWeight += w;
        }

        if (avail.isEmpty()) {
            Chunk fallback = pool.get(0);
            remember(fallback);
            return fallback;
        }

        int r = rand.nextInt(totalWeight);
        for (int i = 0; i < avail.size(); i++) {
            r -= weights.get(i);
            if (r < 0) {
                Chunk picked = avail.get(i);
                remember(picked);
                return picked;
            }
        }
        Chunk fallback = avail.get(avail.size() - 1);
        remember(fallback);
        return fallback;
    }

    private int effectiveWeight(Chunk c, double elapsedSeconds) {
        if (c == ChunkLibrary.MIXED_SAFE_ROW && elapsedSeconds > Config.LATE_GAME_THRESHOLD_SECONDS) {
            return Config.MIXED_SAFE_ROW_LATE_WEIGHT;
        }
        return c.weight;
    }

    /**
     * Danger heuristic: each hazard entity costs 0.18 budget, capped at 1.0.
     * Chunks carry no explicit danger metadata, so this keeps dense layouts
     * out of early/low-intensity moments without touching Chunk itself.
     */
    static double danger(Chunk c) {
        int hazards = 0;
        for (EntitySpec spec : c.entities) {
            switch (spec.type) {
                case JUMP_OBSTACLE, SLIDE_OBSTACLE, LANE_BLOCK,
                     MOVING_OBSTACLE, CONTAINER_WITH_RAMP -> hazards++;
                default -> {
                }
            }
        }
        return Math.min(1.0, hazards * 0.18);
    }

    private void remember(Chunk c) {
        recent.addLast(c);
        while (recent.size() > Config.CHUNK_PICKER_COOLDOWN_WINDOW) {
            recent.removeFirst();
        }
    }
}
