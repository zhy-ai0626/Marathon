package com.ycom.replay;

import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.entity.Player;
import com.ycom.resource.AudioManager;
import com.ycom.system.GameSession;
import com.ycom.training.TrainingCourse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Re-simulates a recorded replay into a {@link GhostTrace}.
 *
 * <p>Runs a fully isolated, seeded {@link GameSession} to completion before
 * the live run starts (the static TimeManager means two sessions must never
 * tick concurrently). SFX are muted and mission history is isolated so the
 * pre-simulation leaves zero traces on the live game.</p>
 */
public final class ReplayPlayer {

    /** Safety cap: ten minutes of physics at 60 ticks per second. */
    public static final int MAX_SIMULATED_TICKS = Replay.MAX_DURATION_TICKS;

    /** Outcome of a full offline re-simulation. */
    public record Result(GhostTrace trace, int finalScore, int finalDistance, int ticksSimulated) {}

    private Replay cachedReplay;
    private GhostTrace cachedTrace;

    /** Reuses the last simulated trace, including when the replay was reloaded from disk. */
    public GhostTrace traceFor(Replay replay) {
        if (!replay.equals(cachedReplay)) {
            cachedTrace = simulate(replay).trace();
            cachedReplay = replay;
        }
        return cachedTrace;
    }

    public static Result simulate(Replay replay) {
        ReplayHeader h = replay.header();
        Map<Integer, Replay.Action> revives = new HashMap<>();
        for (Replay.Event e : replay.events()) {
            if (e.action() == Replay.Action.REVIVE_CAPSULE || e.action() == Replay.Action.REVIVE_COINS) {
                revives.put(e.tick(), e.action());
            }
        }
        ScriptedInput input = new ScriptedInput(replay.events());
        int limit = Math.min(Math.max(h.durationTicks(), 0), MAX_SIMULATED_TICKS);
        double fixedDt = Config.FIXED_TIMESTEP_SECONDS;
        List<GhostTrace.Sample> samples = new ArrayList<>(limit);

        AtomicBoolean died = new AtomicBoolean(false);
        AudioManager.setSfxMuted(true);
        try {
            TrainingCourse trainingCourse = TrainingCourse.fromReplayMode(h.mode());
            GameSession sim;
            com.ycom.theme.TrackTheme startTheme = com.ycom.theme.TrackTheme.fromId(h.theme());
            GameMode mode = parseMode(h.mode());
            if (trainingCourse == null) {
                boolean endlessV2 = mode == GameMode.ENDLESS && GameMode.usesEndlessV2Rules(h.rulesVersion());
                sim = GameSession.forReplay(parseDifficulty(h.difficulty()), mode, h.seed(),
                        h.startingCoins(), h.startingCapsules(), h.headStart(), endlessV2, () -> died.set(true));
                sim.setObstacleKit(startTheme.definition().obstacleKit());
            } else {
                sim = trainingCourse.newSession(h.seed(), Math.max(trainingCourse.tickLimit(), limit),
                        false, () -> died.set(true));
            }
            int t = 0;
            int zone = 0;
            for (; t < limit; t++) {
                Replay.Action revive = revives.get(t);
                if (revive != null && died.get()) {
                    boolean revived = revive == Replay.Action.REVIVE_CAPSULE
                            ? sim.reviveWithCapsule()
                            : sim.reviveWithCoins();
                    if (revived) {
                        died.set(false);
                    }
                }
                if (died.get()) {
                    break;
                }
                input.tick(t);
                sim.update(fixedDt, input);
                Player p = sim.player();
                if (trainingCourse == null && mode == GameMode.ENDLESS) {
                    int zoneNow = Math.max(0, (int) (p.getZ() / Config.ENDLESS_ZONE_DISTANCE_METERS));
                    if (zoneNow != zone) {
                        zone = zoneNow;
                        sim.setObstacleKit(com.ycom.theme.TrackTheme
                                .endlessZoneTheme(startTheme, h.seed(), zone)
                                .definition().obstacleKit());
                    }
                }
                samples.add(new GhostTrace.Sample(p.getX(), p.getY(), p.getZ(), p.getHeight(),
                        p.state(), (t + 1) * fixedDt));
            }
            return new Result(new GhostTrace(samples), sim.score(), sim.distanceMeters(), t);
        } finally {
            AudioManager.setSfxMuted(false);
        }
    }

    private static Config.Difficulty parseDifficulty(String raw) {
        try {
            return Config.Difficulty.valueOf(raw);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return Config.DEFAULT_DIFFICULTY;
        }
    }

    private static GameMode parseMode(String raw) {
        try {
            return GameMode.valueOf(raw);
        } catch (IllegalArgumentException | NullPointerException ex) {
            return GameMode.TARGET_RUN;
        }
    }

    /**
     * Verifies one or more recorded replay files bit-for-bit against {@link #simulate(Replay)}.
     */
    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("Usage: ReplayPlayer <replay.json>...");
            System.exit(2);
        }
        for (String arg : args) {
            Path path = Path.of(arg);
            Replay replay = ReplayCodec.fromJson(Files.readString(path));
            ReplayHeader header = replay.header();
            Result result = simulate(replay);
            if (result.ticksSimulated() != header.durationTicks()
                    || result.finalScore() != header.finalScore()
                    || result.finalDistance() != header.finalDistance()) {
                System.err.printf(
                        "MISMATCH %s: expected ticks=%d score=%d dist=%d, got ticks=%d score=%d dist=%d%n",
                        path, header.durationTicks(), header.finalScore(), header.finalDistance(),
                        result.ticksSimulated(), result.finalScore(), result.finalDistance());
                System.exit(1);
            }
            System.out.printf("OK %s ticks=%d score=%d dist=%d%n",
                    path.getFileName(), result.ticksSimulated(), result.finalScore(), result.finalDistance());
        }
    }
}
