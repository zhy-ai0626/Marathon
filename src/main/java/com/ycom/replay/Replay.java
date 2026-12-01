package com.ycom.replay;

import java.util.List;

/**
 * Immutable replay: header metadata + ordered input events.
 */
public record Replay(ReplayHeader header, List<Event> events) {
    /** Maximum replay duration: ten minutes of physics at 60 ticks per second. */
    public static final int MAX_DURATION_TICKS = 36_000;

    public enum Action { MOVE_LEFT, MOVE_RIGHT, JUMP, SLIDE, REVIVE_CAPSULE, REVIVE_COINS }
    public record Event(int tick, Action action) {}

    // Compact constructor: defensive copy
    public Replay {
        events = List.copyOf(events);
    }
}
