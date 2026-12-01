package com.ycom.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;

/**
 * Stable, versioned seed for the daily challenge.
 *
 * <p>Every player in the world gets the same seed on the same UTC calendar
 * day: the seed is the first 64 bits (big-endian) of the SHA-256 digest of
 * {@code "YCOM|daily|YYYY-MM-DD|" + RULES_VERSION}. Using UTC avoids two
 * time zones playing different layouts at the same moment; hashing a fixed
 * string (never an object hash) keeps the seed identical across JVMs,
 * restarts and game updates. Bump {@link #RULES_VERSION} whenever a balance
 * change would make old daily scores incomparable.
 */
public final class DailySeed {

    /** Part of the hashed material — bump on gameplay-rule changes. */
    public static final String RULES_VERSION = "rules-v2";

    public record Challenge(LocalDate date, long seed, String rulesVersion) {}

    private DailySeed() {}

    public static Challenge challengeFor(LocalDate utcDate) {
        return new Challenge(utcDate, forDate(utcDate), RULES_VERSION);
    }

    /** Resolves a recorded challenge if the current rules can reproduce its course. */
    public static Challenge recordedChallenge(String date, String rulesVersion, long seed) {
        if (date == null || !RULES_VERSION.equals(rulesVersion)) {
            return null;
        }
        try {
            Challenge challenge = challengeFor(LocalDate.parse(date));
            return challenge.seed() == seed ? challenge : null;
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    /** The daily seed for the given UTC calendar date. */
    public static long forDate(LocalDate utcDate) {
        String material = "YCOM|daily|" + utcDate + "|" + RULES_VERSION;
        byte[] digest = sha256(material.getBytes(StandardCharsets.UTF_8));
        long seed = 0L;
        for (int i = 0; i < 8; i++) {
            seed = (seed << 8) | (digest[i] & 0xFF);
        }
        return seed;
    }

    /** Today's date in UTC — the calendar day the challenge is keyed on. */
    public static LocalDate todayUtc() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    /** Today's daily seed (UTC). */
    public static long today() {
        return forDate(todayUtc());
    }

    private static byte[] sha256(byte[] input) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(input);
        } catch (NoSuchAlgorithmException ex) {
            // SHA-256 is mandatory on every Java platform.
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }
}
