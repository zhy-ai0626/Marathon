package com.ycom.core;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DailySeedTest {

    /**
     * Known vector pinning the algorithm across JVMs and restarts:
     * first 8 bytes (big-endian) of SHA-256("YCOM|daily|2026-07-10|rules-v2").
     * If this fails, the daily seed is no longer stable and every player
     * would see a different course — never change without bumping
     * {@link DailySeed#RULES_VERSION} everywhere.
     */
    @Test
    void seedMatchesKnownSha256VectorAcrossRestarts() {
        assertEquals("rules-v2", DailySeed.RULES_VERSION,
                "rules version changed — recompute the known vector below");
        assertEquals(0xCEE35349ADF26EC1L, DailySeed.forDate(LocalDate.of(2026, 7, 10)));
    }

    @Test
    void sameDateAlwaysProducesTheSameSeed() {
        LocalDate date = LocalDate.of(2026, 1, 15);
        assertEquals(DailySeed.forDate(date), DailySeed.forDate(date));
    }

    @Test
    void differentDatesProduceDifferentSeeds() {
        Set<Long> seeds = new HashSet<>();
        LocalDate date = LocalDate.of(2026, 7, 1);
        for (int i = 0; i < 60; i++) {
            seeds.add(DailySeed.forDate(date.plusDays(i)));
        }
        assertEquals(60, seeds.size(), "consecutive days must not collide");
    }

    /** Tolerates a UTC midnight rollover between the two todayUtc() calls. */
    @Test
    void todayIsTheSeedOfTodayUtc() {
        LocalDate before = DailySeed.todayUtc();
        long seed = DailySeed.today();
        LocalDate after = DailySeed.todayUtc();
        assertTrue(seed == DailySeed.forDate(before) || seed == DailySeed.forDate(after));
    }

    @Test
    void recordedChallengeKeepsItsOriginalDateAndRejectsIncompatibleCourses() {
        var original = DailySeed.challengeFor(LocalDate.of(2026, 11, 30));
        var followingDay = DailySeed.challengeFor(original.date().plusDays(1));
        assertEquals(original, DailySeed.recordedChallenge(
                original.date().toString(), original.rulesVersion(), original.seed()));
        assertNull(DailySeed.recordedChallenge(
                followingDay.date().toString(), original.rulesVersion(), original.seed()));
        assertNull(DailySeed.recordedChallenge(original.date().toString(), "old-rules", original.seed()));
        assertNull(DailySeed.recordedChallenge("invalid", original.rulesVersion(), original.seed()));
    }
}
