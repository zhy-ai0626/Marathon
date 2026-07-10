package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.core.RunRng;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * D2 guarantee: the same master seed reproduces the same course. The chunk
 * sequence is the backbone of a run (obstacles, coins and power-ups all
 * derive from it), so scheduler-level equality is the core determinism check.
 */
class DeterministicRunTest {

    private static final int DRAWS = 300;

    private static List<Chunk> chunkSequence(long seed) {
        SceneScheduler scheduler = new SceneScheduler(Config.DEFAULT_DIFFICULTY, new Random(seed));
        List<Chunk> sequence = new ArrayList<>(DRAWS);
        for (int i = 0; i < DRAWS; i++) {
            // Advancing elapsed time exercises scene unlocks and the
            // guaranteed-power-up path, not just the opening chunks.
            sequence.add(scheduler.next(i * 1.7));
        }
        return sequence;
    }

    @Test
    void sameSeedProducesIdenticalChunkSequence() {
        List<Chunk> first = chunkSequence(20260710L);
        List<Chunk> second = chunkSequence(20260710L);
        assertEquals(first.size(), second.size());
        for (int i = 0; i < first.size(); i++) {
            assertSame(first.get(i), second.get(i), "sequences diverge at draw " + i);
        }
    }

    @Test
    void differentSeedsProduceDifferentCourses() {
        assertNotEquals(chunkSequence(1L), chunkSequence(2L));
    }

    @Test
    void runRngStreamsAreStableAcrossInstances() {
        Random a = new RunRng(123456789L).stream("spawn");
        Random b = new RunRng(123456789L).stream("spawn");
        for (int i = 0; i < 20; i++) {
            assertEquals(a.nextLong(), b.nextLong(), "stream drifted at draw " + i);
        }
    }

    @Test
    void differentlyNamedStreamsAreIndependent() {
        RunRng rng = new RunRng(123456789L);
        List<Long> spawn = new ArrayList<>();
        List<Long> particles = new ArrayList<>();
        Random spawnStream = rng.stream("spawn");
        Random particleStream = rng.stream("particles");
        for (int i = 0; i < 20; i++) {
            spawn.add(spawnStream.nextLong());
            particles.add(particleStream.nextLong());
        }
        assertNotEquals(spawn, particles, "named streams must not mirror each other");
    }
}
