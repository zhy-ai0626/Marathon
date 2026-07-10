package com.ycom.replay;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayStoreTest {

    private static Path tempDir() {
        return Paths.get("target", "replay-store-" + System.nanoTime());
    }

    private static Replay replay(String mode, String difficulty, int score) {
        return replay(mode, difficulty, score, null, null);
    }

    private static Replay replay(String mode, String difficulty, int score, String dailyDate, String rulesVersion) {
        ReplayHeader header = new ReplayHeader(
                ReplayCodec.FORMAT_VERSION,
                ReplayCodec.GAME_VERSION,
                1000L + score,
                mode,
                difficulty,
                "CITY",
                "DEFAULT",
                60,
                1783699200000L + score,
                900 + score,
                dailyDate,
                rulesVersion,
                false,
                0,
                0,
                score,
                100 + score);
        return new Replay(header, List.of(
                new Replay.Event(3, Replay.Action.MOVE_RIGHT),
                new Replay.Event(9, Replay.Action.JUMP)));
    }

    @Test
    void saveThenListRoundTripsFromSameDirectory() {
        Path dir = tempDir();
        Replay saved = replay("ENDLESS", "MEDIUM", 5000);

        Path path = new ReplayStore(dir).save(saved);
        List<Replay> replays = new ReplayStore(dir).list();

        assertNotNull(path);
        assertTrue(replays.contains(saved));
    }

    @Test
    void pruningKeepsTenPerModeAndLeavesDailyReplay() throws Exception {
        Path dir = tempDir();
        ReplayStore store = new ReplayStore(dir);
        for (int score = 1; score <= 12; score++) {
            store.save(replay("ENDLESS", "MEDIUM", score));
        }
        Path daily = store.save(replay("DAILY", "MEDIUM", 50, "2026-07-10", "D1"));

        long endlessCount;
        try (var paths = Files.list(dir)) {
            endlessCount = paths
                    .filter(path -> path.getFileName().toString().startsWith("replay-ENDLESS-"))
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .count();
        }

        assertEquals(ReplayStore.KEEP_PER_MODE, endlessCount);
        assertNotNull(daily);
        assertTrue(Files.exists(daily));
    }

    @Test
    void corruptFileIsSkippedWhileGoodReplaysLoad() throws Exception {
        Path dir = tempDir();
        Replay good = replay("ENDLESS", "MEDIUM", 5000);
        new ReplayStore(dir).save(good);
        Files.writeString(dir.resolve("corrupt.json"), "{not json", StandardCharsets.UTF_8);

        List<Replay> replays = new ReplayStore(dir).list();

        assertEquals(1, replays.size());
        assertEquals(good, replays.get(0));
    }

    @Test
    void bestForFiltersByModeAndDifficulty() {
        Path dir = tempDir();
        ReplayStore store = new ReplayStore(dir);
        store.save(replay("ENDLESS", "EASY", 9000));
        Replay expected = replay("ENDLESS", "MEDIUM", 5000);
        store.save(expected);
        store.save(replay("DAILY", "MEDIUM", 8000, "2026-07-10", "D1"));

        assertEquals(expected, new ReplayStore(dir).bestFor("ENDLESS", "MEDIUM"));
    }

    @Test
    void bestDailyMatchesDateRulesVersionAndDifficulty() {
        Path dir = tempDir();
        ReplayStore store = new ReplayStore(dir);
        Replay expected = replay("DAILY", "MEDIUM", 5000, "2026-07-10", "D1");
        store.save(expected);
        store.save(replay("DAILY", "MEDIUM", 9000, "2026-07-11", "D1"));
        store.save(replay("DAILY", "HARD", 8000, "2026-07-10", "D1"));
        store.save(replay("DAILY", "MEDIUM", 7000, "2026-07-10", "D2"));

        ReplayStore reloaded = new ReplayStore(dir);
        assertEquals(expected, reloaded.bestDaily("2026-07-10", "D1", "MEDIUM"));
        assertNull(reloaded.bestDaily("2026-07-09", "D1", "MEDIUM"));
    }
}
