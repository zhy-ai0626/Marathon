package com.ycom.replay;

import com.ycom.entity.Player;

import java.util.List;

/**
 * Pre-computed per-tick poses of a ghost runner.
 *
 * <p>Produced by {@link ReplayPlayer} before the live run starts; during play
 * it is a pure read-only render overlay indexed by the live tick count — the
 * ghost never enters the world, so it cannot collide, collect, or score.</p>
 */
public final class GhostTrace {

    /** One rendered ghost pose at a given physics tick. */
    public record Sample(double x, double y, double z, double height,
                         Player.PlayerState pose, double animationTime) {}

    private final List<Sample> samples;

    public GhostTrace(List<Sample> samples) {
        this.samples = List.copyOf(samples);
    }

    public int length() {
        return samples.size();
    }

    /** The sample at {@code tick}, or {@code null} once the ghost's run is over. */
    public Sample at(int tick) {
        return tick >= 0 && tick < samples.size() ? samples.get(tick) : null;
    }
}
