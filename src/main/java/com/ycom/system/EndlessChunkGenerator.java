package com.ycom.system;

import com.ycom.core.Config;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;

/**
 * Deterministic procedural obstacle-pattern generator for Endless Mode.
 * Produces varied, guaranteed-solvable {@link Chunk} layouts from six
 * distinct archetypes so long runs never feel repetitive.
 */
public final class EndlessChunkGenerator {

    private static final EnumSet<Config.Difficulty> ALL_DIFF = EnumSet.allOf(Config.Difficulty.class);
    private static final double[] ARC_DZ = {-2.25, -1.5, -0.75, 0.0, 0.75, 1.5, 2.25};
    private static final double[] ARC_Y = {2.86, 3.12, 3.27, 3.33, 3.27, 3.12, 2.86};

    private EndlessChunkGenerator() {
    }

    public enum Archetype {
        CORRIDOR_WEAVE,
        MIXED_ACTION_WALL,
        ROOF_AND_GROUND,
        SWEEPER_COMBO,
        RISK_REWARD_FORK,
        STAGGERED_CASCADE
    }

    /**
     * Generates one deterministic procedural chunk tailored to the current
     * effective difficulty, danger budget, and elapsed survival time.
     */
    public static Chunk generate(Config.Difficulty effectiveDifficulty,
                                 double dangerBudget,
                                 double elapsedSeconds,
                                 Random rand) {
        Config.Difficulty diff = effectiveDifficulty == null ? Config.DEFAULT_DIFFICULTY : effectiveDifficulty;
        Random rng = rand == null ? new Random() : rand;
        boolean allowSweeper = diff != Config.Difficulty.EASY || elapsedSeconds >= 25.0;

        List<Archetype> pool = new ArrayList<>();
        pool.add(Archetype.CORRIDOR_WEAVE);
        pool.add(Archetype.MIXED_ACTION_WALL);
        pool.add(Archetype.ROOF_AND_GROUND);
        if (allowSweeper) {
            pool.add(Archetype.SWEEPER_COMBO);
        }
        pool.add(Archetype.RISK_REWARD_FORK);
        pool.add(Archetype.STAGGERED_CASCADE);

        Archetype chosen = pool.get(rng.nextInt(pool.size()));
        return generateArchetype(chosen, diff, dangerBudget, rng);
    }

    static Chunk generateArchetype(Archetype archetype,
                                   Config.Difficulty diff,
                                   double dangerBudget,
                                   Random rng) {
        return switch (archetype) {
            case CORRIDOR_WEAVE -> buildCorridorWeave(diff, dangerBudget, rng);
            case MIXED_ACTION_WALL -> buildMixedActionWall(diff, dangerBudget, rng);
            case ROOF_AND_GROUND -> buildRoofAndGround(diff, dangerBudget, rng);
            case SWEEPER_COMBO -> buildSweeperCombo(diff, dangerBudget, rng);
            case RISK_REWARD_FORK -> buildRiskRewardFork(diff, dangerBudget, rng);
            case STAGGERED_CASCADE -> buildStaggeredCascade(diff, dangerBudget, rng);
        };
    }

    private static Chunk buildCorridorWeave(Config.Difficulty diff, double dangerBudget, Random rng) {
        int rows = diff == Config.Difficulty.HARD && dangerBudget >= 1.0 ? 4 : 3;
        List<EntitySpec> entities = new ArrayList<>();
        int openLane = randomLane(rng);
        double z = 6.0;
        for (int r = 0; r < rows; r++) {
            int secondOpen = (diff == Config.Difficulty.EASY || rng.nextDouble() < 0.35)
                    ? pickOtherLane(openLane, rng) : openLane;
            for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
                if (lane != openLane && lane != secondOpen) {
                    entities.add(new EntitySpec(z, lane, EntityType.LANE_BLOCK));
                }
            }
            if (dangerBudget >= 0.85 && rng.nextDouble() < 0.45) {
                EntityType action = rng.nextBoolean() ? EntityType.JUMP_OBSTACLE : EntityType.SLIDE_OBSTACLE;
                entities.add(new EntitySpec(z, openLane, action));
                addActionCoins(entities, z, openLane, action);
            } else {
                entities.add(new EntitySpec(z - 1.5, openLane, EntityType.COIN));
                entities.add(new EntitySpec(z + 0.5, openLane, EntityType.COIN));
                entities.add(new EntitySpec(z + 2.5, openLane, EntityType.COIN));
            }
            if (r + 1 < rows) {
                int step = rng.nextBoolean() ? 1 : -1;
                int nextOpen = openLane + step;
                if (nextOpen < Config.MIN_LANE || nextOpen > Config.MAX_LANE) {
                    nextOpen = openLane - step;
                }
                openLane = nextOpen;
                z += 10.0;
            }
        }
        return chunk("ENDLESS_PROC_CORRIDOR_WEAVE", z + 6.0, entities);
    }

    private static Chunk buildMixedActionWall(Config.Difficulty diff, double dangerBudget, Random rng) {
        int rows = 3;
        List<EntitySpec> entities = new ArrayList<>();
        double z = 4.0;
        for (int r = 0; r < rows; r++) {
            int safeCoinLane = randomLane(rng);
            boolean fillAllLanes = diff != Config.Difficulty.EASY && dangerBudget >= 0.80 && rng.nextDouble() < 0.55;
            for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
                if (!fillAllLanes && lane == safeCoinLane) {
                    entities.add(new EntitySpec(z - 1.0, lane, EntityType.COIN));
                    entities.add(new EntitySpec(z + 1.0, lane, EntityType.COIN));
                } else {
                    EntityType action = rng.nextBoolean() ? EntityType.JUMP_OBSTACLE : EntityType.SLIDE_OBSTACLE;
                    entities.add(new EntitySpec(z, lane, action));
                    if (lane == safeCoinLane || rng.nextDouble() < 0.4) {
                        addActionCoins(entities, z, lane, action);
                    }
                }
            }
            z += 9.0;
        }
        return chunk("ENDLESS_PROC_MIXED_ACTION_WALL", z - 3.0, entities);
    }

    private static Chunk buildRoofAndGround(Config.Difficulty diff, double dangerBudget, Random rng) {
        int rows = diff == Config.Difficulty.HARD && dangerBudget >= 1.0 ? 3 : 2;
        List<EntitySpec> entities = new ArrayList<>();
        double z = 8.0;
        for (int r = 0; r < rows; r++) {
            int rampLane = randomLane(rng);
            boolean twinRamps = rng.nextDouble() < 0.45;
            int secondRamp = twinRamps ? pickOtherLane(rampLane, rng) : rampLane;
            addRampWithRoofCoins(entities, z, rampLane);
            if (secondRamp != rampLane) {
                addRampWithRoofCoins(entities, z, secondRamp);
            }
            for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
                if (lane == rampLane || lane == secondRamp) {
                    continue;
                }
                double roll = rng.nextDouble();
                if (roll < 0.35 && diff != Config.Difficulty.EASY) {
                    entities.add(new EntitySpec(z, lane, EntityType.LANE_BLOCK));
                } else if (roll < 0.70) {
                    entities.add(new EntitySpec(z + 1.0, lane, EntityType.SLIDE_OBSTACLE));
                    addActionCoins(entities, z + 1.0, lane, EntityType.SLIDE_OBSTACLE);
                } else {
                    entities.add(new EntitySpec(z + 1.0, lane, EntityType.COIN));
                    entities.add(new EntitySpec(z + 3.0, lane, EntityType.COIN));
                }
            }
            z += 14.0;
        }
        return chunk("ENDLESS_PROC_ROOF_AND_GROUND", z - 8.0, entities);
    }

    private static Chunk buildSweeperCombo(Config.Difficulty diff, double dangerBudget, Random rng) {
        List<EntitySpec> entities = new ArrayList<>();
        entities.add(new EntitySpec(6.0, 0, EntityType.MOVING_OBSTACLE));
        int coinLane = randomLane(rng);
        entities.add(new EntitySpec(10.0, coinLane, EntityType.COIN));
        entities.add(new EntitySpec(12.0, coinLane, EntityType.COIN));

        int blockLane = randomLane(rng);
        entities.add(new EntitySpec(17.0, blockLane, EntityType.LANE_BLOCK));
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            if (lane == blockLane) continue;
            EntityType action = rng.nextBoolean() ? EntityType.JUMP_OBSTACLE : EntityType.SLIDE_OBSTACLE;
            entities.add(new EntitySpec(17.0, lane, action));
            addActionCoins(entities, 17.0, lane, action);
        }

        double length = 23.0;
        if (diff == Config.Difficulty.HARD && dangerBudget >= 1.1) {
            entities.add(new EntitySpec(26.0, 0, EntityType.MOVING_OBSTACLE));
            entities.add(new EntitySpec(29.0, randomLane(rng), EntityType.COIN));
            length = 32.0;
        }
        return chunk("ENDLESS_PROC_SWEEPER_COMBO", length, entities);
    }

    private static Chunk buildRiskRewardFork(Config.Difficulty diff, double dangerBudget, Random rng) {
        List<EntitySpec> entities = new ArrayList<>();
        int rows = diff != Config.Difficulty.EASY && dangerBudget >= 0.90 ? 3 : 2;
        double z = 8.0;
        for (int r = 0; r < rows; r++) {
            int divider = 0;
            if (rng.nextDouble() < 0.75) {
                entities.add(new EntitySpec(z, divider, EntityType.LANE_BLOCK));
            } else {
                entities.add(new EntitySpec(z, divider, EntityType.JUMP_OBSTACLE));
            }
            int rewardSide = rng.nextBoolean() ? -1 : 1;
            int safeSide = -rewardSide;

            entities.add(new EntitySpec(z + 2.0, safeSide, EntityType.COIN));
            double rewardPick = rng.nextDouble();
            if (rewardPick < 0.35) {
                addRampWithRoofCoins(entities, z, rewardSide);
            } else {
                EntityType action = rewardPick < 0.68 ? EntityType.JUMP_OBSTACLE : EntityType.SLIDE_OBSTACLE;
                entities.add(new EntitySpec(z, rewardSide, action));
                addActionCoins(entities, z, rewardSide, action);
                entities.add(new EntitySpec(z + 4.0, rewardSide, EntityType.COIN));
            }
            z += 12.0;
        }
        return chunk("ENDLESS_PROC_RISK_REWARD_FORK", z - 6.0, entities);
    }

    private static Chunk buildStaggeredCascade(Config.Difficulty diff, double dangerBudget, Random rng) {
        List<EntitySpec> entities = new ArrayList<>();
        int dir = rng.nextBoolean() ? 1 : -1;
        int lane = dir > 0 ? -1 : 1;
        double z = 4.0;
        boolean startJump = rng.nextBoolean();
        for (int i = 0; i < 4; i++) {
            EntityType action = ((i % 2 == 0) == startJump) ? EntityType.JUMP_OBSTACLE : EntityType.SLIDE_OBSTACLE;
            entities.add(new EntitySpec(z, lane, action));
            addActionCoins(entities, z, lane, action);
            if (diff != Config.Difficulty.EASY && (i == 1 || i == 3) && dangerBudget >= 0.75) {
                int flank = pickOtherLane(lane, rng);
                entities.add(new EntitySpec(z + 2.0, flank, EntityType.LANE_BLOCK));
            }
            lane += dir;
            if (lane > Config.MAX_LANE) {
                lane = Config.MAX_LANE - 1;
                dir = -1;
            } else if (lane < Config.MIN_LANE) {
                lane = Config.MIN_LANE + 1;
                dir = 1;
            }
            z += 7.5;
        }
        return chunk("ENDLESS_PROC_STAGGERED_CASCADE", z, entities);
    }

    private static void addRampWithRoofCoins(List<EntitySpec> entities, double z, int lane) {
        entities.add(new EntitySpec(z, lane, EntityType.CONTAINER_WITH_RAMP));
        entities.add(new EntitySpec(z - 1.5, lane, 3.3, EntityType.COIN));
        entities.add(new EntitySpec(z + 0.5, lane, 3.3, EntityType.COIN));
        entities.add(new EntitySpec(z + 2.5, lane, 3.3, EntityType.COIN));
    }

    private static void addActionCoins(List<EntitySpec> entities, double z, int lane, EntityType action) {
        if (action == EntityType.JUMP_OBSTACLE) {
            for (int i = 0; i < ARC_DZ.length; i++) {
                entities.add(new EntitySpec(z + ARC_DZ[i], lane, ARC_Y[i], EntityType.COIN));
            }
        } else if (action == EntityType.SLIDE_OBSTACLE) {
            for (double dz = -2.0; dz <= 2.0; dz += 1.0) {
                entities.add(new EntitySpec(z + dz, lane, 0.4, EntityType.COIN));
            }
        }
    }

    private static int randomLane(Random rng) {
        return Config.MIN_LANE + rng.nextInt(3);
    }

    private static int pickOtherLane(int excludedLane, Random rng) {
        int[] candidates = new int[2];
        int idx = 0;
        for (int lane = Config.MIN_LANE; lane <= Config.MAX_LANE; lane++) {
            if (lane != excludedLane) {
                candidates[idx++] = lane;
            }
        }
        return candidates[rng.nextInt(2)];
    }

    private static Chunk chunk(String name, double length, List<EntitySpec> entities) {
        return new Chunk(name, ALL_DIFF, length, 10, 0.0, List.copyOf(entities), false, false, false);
    }
}
