package com.ycom.core;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Single-slot handoff of immutable physics snapshots from the physics thread
 * to the JavaFX render thread. Every snapshot is tagged with the run's
 * sessionId, so a quick restart or state switch can never render a stale
 * frame from the previous run: readers ask for "the latest snapshot of MY
 * session" and get {@code null} while the slot still holds an older
 * generation.
 */
public final class SnapshotChannel {

    private record Tagged(long sessionId, PhysicsSnapshot snapshot) {
    }

    private final AtomicReference<Tagged> slot = new AtomicReference<>();

    /** Publishes the newest snapshot for {@code sessionId}; null is ignored. */
    public void publish(long sessionId, PhysicsSnapshot snapshot) {
        if (snapshot != null) {
            slot.set(new Tagged(sessionId, snapshot));
        }
    }

    /**
     * The latest snapshot if it belongs to {@code sessionId}, otherwise
     * {@code null} (nothing published yet, or the slot holds another run).
     */
    public PhysicsSnapshot latest(long sessionId) {
        Tagged tagged = slot.get();
        return tagged != null && tagged.sessionId == sessionId ? tagged.snapshot : null;
    }

    public void clear() {
        slot.set(null);
    }
}
