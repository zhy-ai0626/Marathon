package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.entity.Coin;
import com.ycom.entity.EnergyDrink;
import com.ycom.entity.Magnet;
import com.ycom.entity.Obstacle;
import com.ycom.entity.RandomItem;
import com.ycom.entity.RevivalCapsule;
import com.ycom.entity.Treadmill;
import com.ycom.world.GameWorld;
import javafx.scene.paint.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public class SpawnSystem {
    private final GameWorld world;
    private final SceneScheduler scheduler;
    private final Random rand;
    private final List<EntitySpec> fixedObstacles;
    private int nextObstacle;
    private double nextSpawnZ = Config.INITIAL_SPAWN_Z;

    public SpawnSystem(GameWorld world, Config.Difficulty difficulty) {
        this(world, difficulty, new Random());
    }

    /**
     * Seeded variant: all spawn randomness (scene order, chunk picks and lane
     * transforms) derives from {@code rand}, so equal seeds reproduce the
     * exact same course.
     */
    public SpawnSystem(GameWorld world, Config.Difficulty difficulty, Random rand) {
        this(world, difficulty, rand, null);
    }

    SpawnSystem(GameWorld world, Config.Difficulty difficulty, Random rand, List<EntitySpec> fixedObstacles) {
        this(world, difficulty, rand, fixedObstacles, false);
    }

    SpawnSystem(GameWorld world, Config.Difficulty difficulty, Random rand,
                List<EntitySpec> fixedObstacles, boolean endless) {
        this.world = world;
        this.rand = rand;
        this.fixedObstacles = fixedObstacles == null ? null : List.copyOf(fixedObstacles);
        Config.Difficulty diff = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        this.scheduler = fixedObstacles == null ? new SceneScheduler(diff, rand, endless) : null;
    }

    public void update(double playerZ) {
        if (fixedObstacles != null) {
            spawnFixedObstacles(playerZ + Config.SPAWN_LOOKAHEAD);
            return;
        }
        while (playerZ + Config.SPAWN_LOOKAHEAD > nextSpawnZ) {
            Chunk c = scheduler.next(TimeManager.getElapsedTime());
            spawnChunk(c, nextSpawnZ);
            nextSpawnZ += c.length + Config.CHUNK_BUFFER_GAP;
        }
    }

    private final EntityFactory entityFactory = new EntityFactory();

    /** Switches the obstacle language for chunks spawned from now on. */
    public void setObstacleKit(com.ycom.theme.ObstacleKit kit) {
        entityFactory.setKit(kit);
    }

    public com.ycom.theme.ObstacleKit obstacleKit() {
        return entityFactory.kit();
    }

    private void spawnFixedObstacles(double limitZ) {
        while (nextObstacle < fixedObstacles.size() && fixedObstacles.get(nextObstacle).relZ < limitZ) {
            entityFactory.createAndAddToWorld(fixedObstacles.get(nextObstacle++), 0.0, 0, false, world);
        }
    }

    private void spawnChunk(Chunk c, double baseZ) {
        int[] resolved = resolveLaneTransform(c);
        int shift = resolved[0];
        boolean mirror = resolved[1] == 1;

        for (EntitySpec spec : c.entities) {
            entityFactory.createAndAddToWorld(spec, baseZ, shift, mirror, world);
        }
    }

    private int[] resolveLaneTransform(Chunk c) {
        if (!c.laneShiftable && !c.mirrorable) {
            return new int[]{0, 0};
        }
        List<int[]> candidates = new ArrayList<>();
        if (c.laneShiftable && c.mirrorable) {
            for (int s = Config.MIN_LANE; s <= Config.MAX_LANE; s++) {
                candidates.add(new int[]{s, 0});
                candidates.add(new int[]{s, 1});
            }
        } else if (c.laneShiftable) {
            for (int s = Config.MIN_LANE; s <= Config.MAX_LANE; s++) candidates.add(new int[]{s, 0});
        } else {
            candidates.add(new int[]{0, 0});
            candidates.add(new int[]{0, 1});
        }
        Collections.shuffle(candidates, rand);
        for (int[] cand : candidates) {
            if (isValidTransform(c, cand[0], cand[1] == 1)) {
                return cand;
            }
        }
        return new int[]{0, 0};
    }

    private boolean isValidTransform(Chunk c, int shift, boolean mirror) {
        for (EntitySpec spec : c.entities) {
            int lane = spec.lane;
            if (mirror) lane = -lane;
            lane += shift;
            if (lane < Config.MIN_LANE || lane > Config.MAX_LANE) return false;
        }
        return true;
    }
}
