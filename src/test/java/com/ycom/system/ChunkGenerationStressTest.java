package com.ycom.system;

import com.ycom.core.Config;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Seed sweep over chunk generation. Excluded from the default build; run it
 * with {@code ./mvnw test -Pstress} which raises the sweep to 100k seeds via
 * the {@code ycom.stress.seeds} system property.
 */
@Tag("stress")
class ChunkGenerationStressTest {

    private static final double[] SAMPLE_TIMES = {0.0, 10.0, 25.0, 40.0, 80.0, 150.0};

    @Test
    void everySeedProducesValidPicksAtAllDifficulties() {
        int seeds = Integer.getInteger("ycom.stress.seeds", 2000);
        Config.Difficulty[] difficulties = Config.Difficulty.values();
        for (int seed = 0; seed < seeds; seed++) {
            Config.Difficulty d = difficulties[seed % difficulties.length];
            ChunkPicker picker = new ChunkPicker(d, ChunkLibrary.ALL, new Random(seed));
            for (double t : SAMPLE_TIMES) {
                Chunk c = picker.pick(t);
                assertNotNull(c, "pick returned null at seed=" + seed + " t=" + t);
                List<String> issues = ChunkValidator.validate(c);
                assertTrue(issues.isEmpty(),
                        "invalid chunk " + c.name + " at seed=" + seed + " t=" + t
                                + ": " + issues);
            }
        }
    }

    @Test
    void seededPickerIsDeterministic() {
        for (int seed = 0; seed < 100; seed++) {
            ChunkPicker a = new ChunkPicker(Config.Difficulty.MEDIUM, ChunkLibrary.ALL, new Random(seed));
            ChunkPicker b = new ChunkPicker(Config.Difficulty.MEDIUM, ChunkLibrary.ALL, new Random(seed));
            for (double t : SAMPLE_TIMES) {
                assertTrue(a.pick(t) == b.pick(t),
                        "same seed must give same pick sequence, seed=" + seed);
            }
        }
    }

    @Test
    void schedulerStreamsValidChunksForALongRun() {
        for (Config.Difficulty d : Config.Difficulty.values()) {
            SceneScheduler scheduler = new SceneScheduler(d);
            double elapsed = 0.0;
            for (int i = 0; i < 500; i++) {
                Chunk c = scheduler.next(elapsed);
                assertNotNull(c, "scheduler returned null at i=" + i + " d=" + d);
                List<String> issues = ChunkValidator.validate(c);
                assertTrue(issues.isEmpty(),
                        "scheduler produced invalid chunk " + c.name + ": " + issues);
                elapsed += c.length / 10.0;
            }
        }
    }

    @Test
    void endlessProceduralChunksPassReachabilityAndNetClearanceAcrossSeeds() {
        int seeds = Integer.getInteger("ycom.stress.seeds", 2000);
        Config.Difficulty[] difficulties = Config.Difficulty.values();
        double[] budgets = {0.35, 0.75, 1.0, 1.4, 1.8};
        for (int seed = 0; seed < seeds; seed++) {
            Config.Difficulty d = difficulties[seed % difficulties.length];
            double budget = budgets[seed % budgets.length];
            Chunk c = EndlessChunkGenerator.generate(d, budget, 60.0, new Random(seed));
            List<String> issues = ChunkValidator.validate(c);
            assertTrue(issues.isEmpty(), "invalid endless chunk " + c.name + ": " + issues);
            List<String> netIssues = ChunkValidator.validateEndlessNetClearance(c);
            assertTrue(netIssues.isEmpty(), "tight net clearance in " + c.name + ": " + netIssues);
        }
    }
}
