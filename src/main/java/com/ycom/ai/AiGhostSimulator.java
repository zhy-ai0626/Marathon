package com.ycom.ai;

import com.ycom.account.PlayerSkin;
import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.entity.Player;
import com.ycom.replay.GhostTrace;
import com.ycom.replay.Replay;
import com.ycom.replay.ReplayRecorder;
import com.ycom.resource.AudioManager;
import com.ycom.system.GameSession;
import com.ycom.theme.TrackTheme;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Headless single-run simulator that generates a deterministic AI {@link GhostTrace}
 * and {@link Replay} for a chosen seed, difficulty, and mode.
 *
 * <p>Because {@link com.ycom.core.TimeManager} is static, pre-simulation must finish
 * completely before starting the live human {@link GameSession}.</p>
 */
public final class AiGhostSimulator {

    /** Four minutes of 60 Hz physics ticks as an upper bound for ghost pre-simulation. */
    public static final int DEFAULT_MAX_TICKS = 14_400;

    public record Result(GhostTrace trace, Replay replay, int finalScore, int finalDistance, int ticksSimulated) {}

    private AiGhostSimulator() {}

    public static Result simulate(Config.Difficulty difficulty, GameMode mode, long seed,
                                  TrackTheme initialTheme, int maxTicks) {
        return simulate(DuelingQNet.loadDefault(), difficulty, mode, seed, initialTheme, maxTicks);
    }

    public static Result simulate(DuelingQNet net, Config.Difficulty difficulty, GameMode mode, long seed,
                                  TrackTheme initialTheme, int maxTicks) {
        Config.Difficulty diff = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        GameMode resolvedMode = mode == null ? GameMode.ENDLESS : mode;
        TrackTheme resolvedTheme = initialTheme == null ? TrackTheme.CLASSIC_UKIYO_E : initialTheme;
        int limit = Math.min(Math.max(maxTicks, 1), Replay.MAX_DURATION_TICKS);

        double fixedDt = Config.FIXED_TIMESTEP_SECONDS;
        List<GhostTrace.Sample> samples = new ArrayList<>(Math.min(limit, 4_096));
        AiActionInput aiInput = new AiActionInput(net);
        AtomicBoolean died = new AtomicBoolean(false);
        String rulesVersion = resolvedMode == GameMode.ENDLESS ? GameMode.ENDLESS_RULES_VERSION : null;

        AudioManager.setSfxMuted(true);
        try {
            GameSession sim = GameSession.forReplay(
                    diff, resolvedMode, seed, 0, 0, false, true, () -> died.set(true));
            sim.setObstacleKit(resolvedTheme.definition().obstacleKit());
            ReplayRecorder recorder = new ReplayRecorder(
                    seed, resolvedMode.name(), diff.name(), resolvedTheme.name(),
                    PlayerSkin.CLASSIC.id(), null, rulesVersion, false, 0, 0);

            int zone = 0;
            boolean revivedOnce = false;
            int t = 0;
            for (; t < limit; t++) {
                aiInput.beforeTick(sim);
                recorder.sample(aiInput, sim.ticks());
                sim.update(fixedDt, aiInput);
                if (died.get()) {
                    if (!revivedOnce && sim.canCapsuleRevive() && sim.reviveWithCapsule()) {
                        revivedOnce = true;
                        died.set(false);
                        recorder.markRevive(true, sim.ticks());
                    } else {
                        t++;
                        Player deadPlayer = sim.player();
                        samples.add(new GhostTrace.Sample(deadPlayer.getX(), deadPlayer.getY(), deadPlayer.getZ(),
                                deadPlayer.getHeight(), deadPlayer.state(), t * fixedDt));
                        break;
                    }
                }
                Player p = sim.player();
                if (resolvedMode == GameMode.ENDLESS) {
                    int zoneNow = Math.max(0, (int) (p.getZ() / Config.ENDLESS_ZONE_DISTANCE_METERS));
                    if (zoneNow != zone) {
                        zone = zoneNow;
                        sim.setObstacleKit(TrackTheme.endlessZoneTheme(resolvedTheme, seed, zone)
                                .definition().obstacleKit());
                    }
                }
                samples.add(new GhostTrace.Sample(p.getX(), p.getY(), p.getZ(), p.getHeight(),
                        p.state(), (t + 1) * fixedDt));
                if (sim.isWinReached()) {
                    t++;
                    break;
                }
            }
            Replay replay = recorder.finish(sim.ticks(), sim.score(), sim.distanceMeters());
            return new Result(new GhostTrace(samples), replay, sim.score(), sim.distanceMeters(), sim.ticks());
        } finally {
            AudioManager.setSfxMuted(false);
        }
    }
}
