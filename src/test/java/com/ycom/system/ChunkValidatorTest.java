package com.ycom.system;

import com.ycom.core.Config;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChunkValidatorTest {

    private static Chunk chunk(double length, List<EntitySpec> entities) {
        return new Chunk("TEST_CHUNK", EnumSet.allOf(Config.Difficulty.class),
                length, 10, 0.0, entities, false, false, false);
    }

    @Test
    void everyLibraryChunkIsValid() {
        var bad = ChunkValidator.validateAll();
        assertTrue(bad.isEmpty(), "library chunks must validate cleanly, offenders: " + bad);
    }

    @Test
    void detectsFullLaneBlockWall() {
        Chunk c = chunk(10.0, List.of(
                new EntitySpec(4.0, -1, EntityType.LANE_BLOCK),
                new EntitySpec(4.0, 0, EntityType.LANE_BLOCK),
                new EntitySpec(4.0, 1, EntityType.LANE_BLOCK)));
        List<String> issues = ChunkValidator.validate(c);
        assertFalse(issues.isEmpty(), "an all-lane wall must be rejected");
    }

    @Test
    void detectsLaneChangeWithoutRunningRoom() {
        // Blocks lanes -1 and 0 almost immediately: a player entering in lane
        // -1 has less than MIN_Z_PER_LANE_STEP to reach lane 1 — unreachable.
        Chunk c = chunk(10.0, List.of(
                new EntitySpec(1.0, -1, EntityType.LANE_BLOCK),
                new EntitySpec(1.0, 0, EntityType.LANE_BLOCK)));
        List<String> issues = ChunkValidator.validate(c);
        assertFalse(issues.isEmpty(), "insufficient running room must be rejected");
    }

    @Test
    void acceptsLaneChangeWithEnoughRunningRoom() {
        Chunk c = chunk(12.0, List.of(
                new EntitySpec(6.0, -1, EntityType.LANE_BLOCK),
                new EntitySpec(6.0, 0, EntityType.LANE_BLOCK)));
        assertTrue(ChunkValidator.validate(c).isEmpty(),
                "6 z-units allow two lane changes from any entry lane");
    }

    @Test
    void actionObstaclesAreSurvivableInLane() {
        Chunk c = chunk(10.0, List.of(
                new EntitySpec(1.0, -1, EntityType.JUMP_OBSTACLE),
                new EntitySpec(1.0, 0, EntityType.SLIDE_OBSTACLE),
                new EntitySpec(1.0, 1, EntityType.JUMP_OBSTACLE)));
        assertTrue(ChunkValidator.validate(c).isEmpty(),
                "jump/slide walls are passable by action, not lane change");
    }

    @Test
    void detectsHazardOutsideChunkBounds() {
        Chunk c = chunk(10.0, List.of(
                new EntitySpec(12.0, 0, EntityType.JUMP_OBSTACLE)));
        assertFalse(ChunkValidator.validate(c).isEmpty());
    }

    @Test
    void detectsLaneOutOfRange() {
        Chunk c = chunk(10.0, List.of(
                new EntitySpec(4.0, 2, EntityType.COIN)));
        assertFalse(ChunkValidator.validate(c).isEmpty());
    }

    @Test
    void allowsCoinArcOverhangButNotFarOutliers() {
        Chunk overhang = chunk(10.0, List.of(
                new EntitySpec(-2.0, 0, 3.0, EntityType.COIN)));
        assertTrue(ChunkValidator.validate(overhang).isEmpty(),
                "coin arcs may overhang by up to " + ChunkValidator.COLLECTIBLE_OVERHANG);
        Chunk outlier = chunk(10.0, List.of(
                new EntitySpec(-5.0, 0, EntityType.COIN)));
        assertFalse(ChunkValidator.validate(outlier).isEmpty());
    }
}
