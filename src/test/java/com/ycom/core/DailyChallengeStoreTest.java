package com.ycom.core;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailyChallengeStoreTest {

    private static Path tempDir() {
        return Paths.get("target", "daily-store-" + System.nanoTime());
    }

    private static DailyChallengeStore.Entry entry(String date, long seed, int score) {
        return new DailyChallengeStore.Entry(date, seed, score, 1830, 2, false, "demo");
    }

    @Test
    void keepsOnlyTheBestScorePerDate() {
        DailyChallengeStore store = new DailyChallengeStore(tempDir());
        assertTrue(store.record(entry("2026-07-10", 42L, 3000)));
        assertFalse(store.record(entry("2026-07-10", 42L, 2500)), "worse run must not replace the PB");
        assertTrue(store.record(entry("2026-07-10", 42L, 4200)), "better run is a new PB");
        assertEquals(4200, store.bestFor(LocalDate.of(2026, 7, 10)).score());
    }

    @Test
    void differentDatesAreIndependentAndSortedMostRecentFirst() {
        DailyChallengeStore store = new DailyChallengeStore(tempDir());
        store.record(entry("2026-07-09", 1L, 1000));
        store.record(entry("2026-07-10", 2L, 500));
        assertEquals(1000, store.bestFor(LocalDate.of(2026, 7, 9)).score());
        assertEquals(500, store.bestFor(LocalDate.of(2026, 7, 10)).score());
        assertEquals("2026-07-10", store.entries().get(0).date());
        assertEquals("2026-07-09", store.entries().get(1).date());
    }

    @Test
    void boardSurvivesRestartWithFullPrecisionSeed() {
        Path dir = tempDir();
        long seed = 0xCEE35349ADF26EC1L; // needs all 64 bits — doubles would corrupt it
        new DailyChallengeStore(dir).record(
                new DailyChallengeStore.Entry("2026-07-10", seed, 4200, 1830, 2, true, "demo"));

        DailyChallengeStore reloaded = new DailyChallengeStore(dir);
        DailyChallengeStore.Entry best = reloaded.bestFor(LocalDate.of(2026, 7, 10));
        assertEquals(seed, best.seed());
        assertEquals(4200, best.score());
        assertEquals(1830, best.distance());
        assertEquals(2, best.missionsCompleted());
        assertTrue(best.reviveUsed());
        assertEquals("demo", best.username());
    }

    @Test
    void corruptBoardIsSetAsideAndStartsEmpty() throws Exception {
        Path dir = tempDir();
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("daily_challenge.json"), "{not json", StandardCharsets.UTF_8);

        DailyChallengeStore store = new DailyChallengeStore(dir);
        assertNull(store.bestFor(LocalDate.of(2026, 7, 10)));
        assertTrue(Files.exists(dir.resolve("daily_challenge.json.corrupt")), "corrupt file kept for inspection");
        assertTrue(store.record(entry("2026-07-10", 42L, 100)), "store keeps working after corruption");
    }

    @Test
    void missingBoardMeansNoBest() {
        DailyChallengeStore store = new DailyChallengeStore(tempDir());
        assertNull(store.bestFor(LocalDate.of(2026, 7, 10)));
        assertTrue(store.entries().isEmpty());
    }

    @Test
    void mislabeledLegacyResultCannotBlockTheActualDailyBest() throws Exception {
        Path dir = tempDir();
        var challenge = DailySeed.challengeFor(LocalDate.of(2026, 12, 1));
        long previousSeed = DailySeed.forDate(challenge.date().minusDays(1));
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("daily_challenge.json"), """
                {"schemaVersion":1,"entries":[{"date":"%s","seed":"%d","score":10000}]}
                """.formatted(challenge.date(), previousSeed));

        DailyChallengeStore store = new DailyChallengeStore(dir);
        assertEquals("rules-v2", store.bestFor(challenge.date()).rulesVersion());
        assertNull(store.bestFor(challenge));
        var actual = new DailyChallengeStore.Entry(challenge.date().toString(), challenge.seed(),
                500, 100, 0, false, "demo", challenge.rulesVersion());
        assertTrue(store.record(actual));
        assertEquals(actual, new DailyChallengeStore(dir).bestFor(challenge));
    }
}
