package com.ycom.replay;

import com.ycom.core.DailySeed;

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
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Local replay persistence and per-mode pruning.
 */
public final class ReplayStore {

    public static final int KEEP_PER_MODE = 10;
    static final int KEEP_DAILY_DATES = 30;
    private static final String DAILY_MODE = "DAILY";

    private static ReplayStore shared;

    private final Path dir;

    public ReplayStore(Path dir) {
        this.dir = dir;
    }

    public static synchronized ReplayStore shared() {
        if (shared == null) {
            shared = new ReplayStore(resolveDataDir().resolve("replays"));
        }
        return shared;
    }

    /** Returns the saved path if the replay was retained. */
    public synchronized Path save(Replay r) {
        String fileName = "replay-" + r.header().mode() + "-"
                + r.header().startedAtEpochMs() + "-" + r.header().finalScore() + "-"
                + UUID.randomUUID() + ".json";
        Path file = dir.resolve(fileName);
        try {
            Files.createDirectories(dir);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                var content = StandardCharsets.UTF_8.encode(ReplayCodec.toJson(r));
                while (content.hasRemaining()) {
                    ch.write(content);
                }
                ch.force(true);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            System.err.println("[YCOM] Failed to save replay: " + ex.getMessage());
            return null;
        }
        try {
            prune(r.header().mode());
        } catch (IOException ex) {
            System.err.println("[YCOM] Failed to prune replays: " + ex.getMessage());
        }
        return Files.exists(file) ? file : null;
    }

    public synchronized List<Replay> list() {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Replay> replays = new ArrayList<>();
        try (Stream<Path> paths = Files.list(dir)) {
            paths.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .forEach(path -> {
                        try {
                            Replay replay = ReplayCodec.fromJson(Files.readString(path, StandardCharsets.UTF_8));
                            if (replay != null) {
                                replays.add(replay);
                            }
                        } catch (IOException ex) {
                            System.err.println("[YCOM] Ignoring replay: " + ex.getMessage());
                        }
                    });
        } catch (IOException ex) {
            System.err.println("[YCOM] Failed to list replays: " + ex.getMessage());
            return List.of();
        }
        replays.sort(BEST_FIRST);
        return List.copyOf(replays);
    }

    public synchronized Replay bestFor(String mode, String difficulty) {
        return list().stream()
                .filter(r -> r.header().mode().equals(mode))
                .filter(r -> r.header().difficulty().equals(difficulty))
                .findFirst()
                .orElse(null);
    }

    public synchronized Replay bestDaily(DailySeed.Challenge challenge, String difficulty) {
        String date = challenge.date().toString();
        return list().stream()
                .filter(r -> DAILY_MODE.equals(r.header().mode()))
                .filter(r -> date.equals(r.header().dailyDate()))
                .filter(r -> challenge.rulesVersion().equals(r.header().rulesVersion()))
                .filter(r -> challenge.seed() == r.header().seed())
                .filter(r -> r.header().difficulty().equals(difficulty))
                .findFirst()
                .orElse(null);
    }

    private void prune(String mode) throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        String prefix = "replay-" + mode + "-";
        List<StoredReplay> matching = new ArrayList<>();
        try (Stream<Path> paths = Files.list(dir)) {
            paths.filter(path -> path.getFileName().toString().startsWith(prefix))
                    .filter(path -> path.getFileName().toString().endsWith(".json"))
                    .forEach(path -> {
                        try {
                            Replay replay = ReplayCodec.fromJson(Files.readString(path, StandardCharsets.UTF_8));
                            if (replay != null && replay.header().mode().equals(mode)) {
                                matching.add(new StoredReplay(path, replay));
                            }
                        } catch (IOException ex) {
                            System.err.println("[YCOM] Ignoring replay: " + ex.getMessage());
                        }
                    });
        }
        matching.sort((a, b) -> BEST_FIRST.compare(a.replay(), b.replay()));
        if (DAILY_MODE.equals(mode)) {
            pruneDaily(matching);
            return;
        }
        for (int i = KEEP_PER_MODE; i < matching.size(); i++) {
            Files.deleteIfExists(matching.get(i).path());
        }
    }

    private void pruneDaily(List<StoredReplay> bestFirst) throws IOException {
        Map<DailyReplayGroup, Path> bestPerGroup = new LinkedHashMap<>();
        for (StoredReplay stored : bestFirst) {
            DailyReplayGroup group = dailyGroup(stored.replay().header());
            if (group != null && bestPerGroup.putIfAbsent(group, stored.path()) != null) {
                Files.deleteIfExists(stored.path());
            }
        }
        Set<LocalDate> retainedDates = bestPerGroup.keySet().stream()
                .map(DailyReplayGroup::date)
                .distinct()
                .sorted(Comparator.reverseOrder())
                .limit(KEEP_DAILY_DATES)
                .collect(Collectors.toSet());
        for (var entry : bestPerGroup.entrySet()) {
            if (!retainedDates.contains(entry.getKey().date())) {
                Files.deleteIfExists(entry.getValue());
            }
        }
    }

    private static DailyReplayGroup dailyGroup(ReplayHeader header) {
        if (header.dailyDate() == null || header.rulesVersion() == null) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(header.dailyDate());
            // Keep older mislabeled files apart from valid contenders for this course.
            if (DailySeed.RULES_VERSION.equals(header.rulesVersion()) && DailySeed.forDate(date) != header.seed()) {
                return null;
            }
            return new DailyReplayGroup(date, header.rulesVersion(), header.difficulty());
        } catch (DateTimeParseException ex) {
            return null;
        }
    }

    private static Path resolveDataDir() {
        String override = System.getProperty("ycom.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".marathon_runner");
    }

    private static final Comparator<Replay> BEST_FIRST = Comparator
            .comparingInt((Replay r) -> r.header().finalScore()).reversed()
            .thenComparing(Comparator.comparingLong((Replay r) -> r.header().startedAtEpochMs()).reversed());

    private record StoredReplay(Path path, Replay replay) {}

    private record DailyReplayGroup(LocalDate date, String rulesVersion, String difficulty) {}
}
