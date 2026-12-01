package com.ycom.core;

import com.ycom.util.Json;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Local daily-challenge leaderboard: one personal-best entry per UTC date.
 *
 * <p>Deliberately independent from the account high score — a daily run never
 * touches {@code accounts.json}. Entries carry everything needed to reason
 * about a run later (seed for replays, distance, missions, whether a revive
 * was used). The seed is serialized as a string because the JSON parser holds
 * numbers as doubles, which would silently corrupt 64-bit seeds.</p>
 */
public final class DailyChallengeStore {

    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "daily_challenge.json";
    private static final String LEGACY_RULES_VERSION = "rules-v2";

    private static DailyChallengeStore shared;

    private final Path file;
    private final Map<String, Entry> bestByDate = new LinkedHashMap<>();
    private boolean loaded;

    /** One finished daily run; the board keeps the best entry per UTC date. */
    public record Entry(String date, long seed, int score, int distance,
                        int missionsCompleted, boolean reviveUsed, String username, String rulesVersion) {
        public Entry(String date, long seed, int score, int distance,
                     int missionsCompleted, boolean reviveUsed, String username) {
            this(date, seed, score, distance, missionsCompleted, reviveUsed, username, DailySeed.RULES_VERSION);
        }

        private boolean matchesCourse(long courseSeed, String courseRules) {
            return seed == courseSeed && java.util.Objects.equals(rulesVersion, courseRules);
        }
    }

    public DailyChallengeStore(Path dir) {
        this.file = dir.resolve(FILE_NAME);
    }

    /** Store in the real data directory (honours {@code -Dycom.data.dir} like the account store). */
    public static synchronized DailyChallengeStore shared() {
        if (shared == null) {
            shared = new DailyChallengeStore(resolveDataDir());
        }
        return shared;
    }

    private static Path resolveDataDir() {
        String override = System.getProperty("ycom.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".marathon_runner");
    }

    /** The date's personal best, or {@code null} when no run was recorded. */
    public synchronized Entry bestFor(LocalDate utcDate) {
        ensureLoaded();
        return bestByDate.get(utcDate.toString());
    }

    public synchronized Entry bestFor(DailySeed.Challenge challenge) {
        Entry entry = bestFor(challenge.date());
        return entry != null && entry.matchesCourse(challenge.seed(), challenge.rulesVersion()) ? entry : null;
    }

    /** All personal bests, most recent date first (immutable snapshot). */
    public synchronized List<Entry> entries() {
        ensureLoaded();
        List<Entry> all = new ArrayList<>(bestByDate.values());
        all.sort(Comparator.comparing(Entry::date).reversed());
        return List.copyOf(all);
    }

    /**
     * Records a finished daily run; only the best score per date survives.
     *
     * @return true when the entry is a new personal best for its date
     */
    public synchronized boolean record(Entry entry) {
        ensureLoaded();
        Entry current = bestByDate.get(entry.date());
        if (current != null && current.matchesCourse(entry.seed(), entry.rulesVersion())
                && current.score() >= entry.score()) {
            return false;
        }
        bestByDate.put(entry.date(), entry);
        save();
        return true;
    }

    private void ensureLoaded() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.exists(file)) {
            return;
        }
        try {
            Map<String, Object> root = Json.parseObject(Files.readString(file, StandardCharsets.UTF_8));
            List<Object> entries = Json.getList(root, "entries");
            if (entries == null) {
                return;
            }
            for (Object o : entries) {
                if (!(o instanceof Map)) {
                    continue;
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) o;
                String date = Json.getString(m, "date", null);
                if (date == null) {
                    continue;
                }
                bestByDate.put(date, new Entry(
                        date,
                        parseSeed(Json.getString(m, "seed", "0")),
                        Json.getInt(m, "score", 0),
                        Json.getInt(m, "distance", 0),
                        Json.getInt(m, "missionsCompleted", 0),
                        Json.getBool(m, "reviveUsed", false),
                        Json.getString(m, "username", ""),
                        Json.getString(m, "rulesVersion", LEGACY_RULES_VERSION)));
            }
        } catch (IOException | IllegalArgumentException ex) {
            // A corrupt board must never block runs: set it aside, restart empty.
            try {
                Files.move(file, file.resolveSibling(FILE_NAME + ".corrupt"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException ignored) {
            }
            bestByDate.clear();
        }
    }

    private static long parseSeed(String raw) {
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private void save() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        List<Object> list = new ArrayList<>();
        for (Entry e : bestByDate.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("date", e.date());
            m.put("seed", Long.toString(e.seed()));
            m.put("score", e.score());
            m.put("distance", e.distance());
            m.put("missionsCompleted", e.missionsCompleted());
            m.put("reviveUsed", e.reviveUsed());
            m.put("username", e.username());
            m.put("rulesVersion", e.rulesVersion());
            list.add(m);
        }
        root.put("entries", list);
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ch.write(StandardCharsets.UTF_8.encode(Json.write(root)));
                ch.force(true);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            System.err.println("[YCOM] Failed to save daily challenge board: " + ex.getMessage());
        }
    }
}
