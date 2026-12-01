package com.ycom.training;

import com.ycom.core.Config;
import com.ycom.replay.Replay;
import com.ycom.system.EntitySpec;
import com.ycom.system.EntityType;
import com.ycom.system.GameSession;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/** Versioned courses for the headless tasks and their replays. */
public enum TrainingCourse {
    SINGLE_GATE("AI_SINGLE_GATE_V1", 180),
    LANE_BLOCKS("AI_LANE_BLOCKS_V1", 1_800),
    LANE_WEAVE("AI_LANE_WEAVE_V1", 1_800),
    MIXED_ACTIONS("AI_MIXED_ACTIONS_V1", 1_800);

    static final Config.Difficulty DIFFICULTY = Config.Difficulty.MEDIUM;
    private static final double FIRST_OBSTACLE_Z = 26.0;
    private static final int FIRST_LANE_MASK = 1;
    private static final int ALL_LANES_MASK = 7;

    private final String replayMode;
    private final int tickLimit;

    TrainingCourse(String replayMode, int tickLimit) {
        this.replayMode = replayMode;
        this.tickLimit = tickLimit;
    }

    public String replayMode() {
        return replayMode;
    }

    public int tickLimit() {
        return tickLimit;
    }

    public static TrainingCourse fromReplayMode(String mode) {
        for (TrainingCourse course : values()) {
            if (course.replayMode.equals(mode)) {
                return course;
            }
        }
        return null;
    }

    public List<EntitySpec> obstacles(long seed) {
        return obstacles(seed, tickLimit);
    }

    /** Extends a seeded course without changing its earlier obstacle sequence. */
    public List<EntitySpec> obstacles(long seed, int tickLimit) {
        if (tickLimit <= 0 || tickLimit > Replay.MAX_DURATION_TICKS) {
            throw new IllegalArgumentException("Invalid training episode tick limit: " + tickLimit);
        }
        if (this == SINGLE_GATE) {
            return List.of(new EntitySpec(FIRST_OBSTACLE_Z, 0, EntityType.LANE_BLOCK));
        }

        SplittableRandom random = new SplittableRandom(seed);
        List<EntitySpec> obstacles = new ArrayList<>();
        double farthestPlayerZ = tickLimit * Config.FIXED_TIMESTEP_SECONDS * Config.BASE_SPEED * Config.MAX_TIME_SCALE;
        double endZ = farthestPlayerZ + Config.SPAWN_LOOKAHEAD;
        if (this == LANE_WEAVE) {
            addWeaveGroups(obstacles, random, endZ);
            return List.copyOf(obstacles);
        }
        if (this == MIXED_ACTIONS) {
            addMixedGates(obstacles, random, endZ);
            return List.copyOf(obstacles);
        }

        // Leave at least one lane open. The next row starts far enough away to
        // reach any lane before crossing it with the task's 10 Hz decisions.
        for (double z = FIRST_OBSTACLE_Z; z < endZ; z += random.nextInt(26, 34)) {
            addRow(obstacles, z, random.nextInt(FIRST_LANE_MASK, ALL_LANES_MASK));
        }
        return List.copyOf(obstacles);
    }

    private static void addMixedGates(List<EntitySpec> obstacles, SplittableRandom random, double endZ) {
        EntityType[] gates = {EntityType.LANE_BLOCK, EntityType.JUMP_OBSTACLE, EntityType.SLIDE_OBSTACLE};
        double z = FIRST_OBSTACLE_Z;
        while (z < endZ) {
            for (int remaining = gates.length; remaining > 0 && z < endZ; remaining--) {
                int pick = random.nextInt(remaining);
                EntityType gate = gates[pick];
                gates[pick] = gates[remaining - 1];
                gates[remaining - 1] = gate;
                if (gate == EntityType.LANE_BLOCK) {
                    int openLane = random.nextInt(Config.MIN_LANE, Config.MAX_LANE + 1);
                    addRow(obstacles, z, ALL_LANES_MASK ^ laneBit(openLane));
                } else {
                    addAllLanes(obstacles, z, gate);
                    if (gate == EntityType.SLIDE_OBSTACLE) {
                        // A slide spans both bars; one jump cannot clear both.
                        z += 8.0;
                        addAllLanes(obstacles, z, gate);
                    }
                }
                z += random.nextInt(24, 35);
            }
        }
    }

    private static void addAllLanes(List<EntitySpec> obstacles, double z, EntityType gate) {
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            obstacles.add(new EntitySpec(z, lane, gate));
        }
    }

    private static void addWeaveGroups(List<EntitySpec> obstacles, SplittableRandom random, double endZ) {
        double z = FIRST_OBSTACLE_Z;
        while (z < endZ) {
            int openLane = random.nextInt(Config.MIN_LANE, Config.MAX_LANE + 1);
            int rows = random.nextInt(2, 5);
            for (int row = 0; row < rows && z < endZ; row++) {
                addRow(obstacles, z, ALL_LANES_MASK ^ laneBit(openLane));
                if (row + 1 < rows) {
                    // This gap leaves enough room for one adjacent shift after clearing the preceding gate.
                    z += random.nextInt(13, 18);
                    openLane = openLane == 0 ? (random.nextBoolean() ? Config.MIN_LANE : Config.MAX_LANE) : 0;
                }
            }
            z += random.nextInt(26, 34);
        }
    }

    private static void addRow(List<EntitySpec> obstacles, double z, int blockedLanes) {
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            if ((blockedLanes & laneBit(lane)) != 0) {
                obstacles.add(new EntitySpec(z, lane, EntityType.LANE_BLOCK));
            }
        }
    }

    private static int laneBit(int lane) {
        return 1 << (lane - Config.MIN_LANE);
    }

    public GameSession newSession(long seed, boolean renderSnapshots, Runnable onPlayerDied) {
        return newSession(seed, tickLimit, renderSnapshots, onPlayerDied);
    }

    public GameSession newSession(long seed, int tickLimit, boolean renderSnapshots, Runnable onPlayerDied) {
        return GameSession.forObstacleCourse(DIFFICULTY, seed, obstacles(seed, tickLimit), renderSnapshots, onPlayerDied);
    }
}
