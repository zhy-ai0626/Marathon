package com.ycom.replay;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Local replay persistence and per-mode pruning.
 */
public final class ReplayStore {

    public static final int KEEP_PER_MODE = 10;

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

    public synchronized Path save(Replay r) {
        String fileName = "replay-" + r.header().mode() + "-"
                + r.header().startedAtEpochMs() + "-" + r.header().finalScore() + ".json";
        Path file = dir.resolve(fileName);
        try {
            Files.createDirectories(dir);
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                ch.write(StandardCharsets.UTF_8.encode(ReplayCodec.toJson(r)));
                ch.force(true);
            }
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            prune(r.header().mode());
            return file;
        } catch (IOException ex) {
            System.err.println("[YCOM] Failed to save replay: " + ex.getMessage());
            return null;
        }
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

    public synchronized Replay bestDaily(String dailyDate, String rulesVersion, String difficulty) {
        return list().stream()
                .filter(r -> "DAILY".equals(r.header().mode()))
                .filter(r -> equalsValue(r.header().dailyDate(), dailyDate))
                .filter(r -> equalsValue(r.header().rulesVersion(), rulesVersion))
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
        for (int i = KEEP_PER_MODE; i < matching.size(); i++) {
            Files.deleteIfExists(matching.get(i).path());
        }
    }

    private static Path resolveDataDir() {
        String override = System.getProperty("ycom.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".marathon_runner");
    }

    private static boolean equalsValue(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    private static final Comparator<Replay> BEST_FIRST = Comparator
            .comparingInt((Replay r) -> r.header().finalScore()).reversed()
            .thenComparing(Comparator.comparingLong((Replay r) -> r.header().startedAtEpochMs()).reversed());

    private record StoredReplay(Path path, Replay replay) {}
}
