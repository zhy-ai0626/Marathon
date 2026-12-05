package com.ycom.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class SnapshotChannelTest {

    private static PhysicsSnapshot snapshot() {
        return new PhysicsSnapshot(null, 0, 0, 0, 0.0, 0, 1.0, false, false, 0.0,
                List.of(), List.of(), List.of(), "", 0.0, 1.0, "", null,
                GameMode.ENDLESS, 0.0, 1);
    }

    @Test
    void latestReturnsSnapshotForMatchingSession() {
        SnapshotChannel channel = new SnapshotChannel();
        PhysicsSnapshot snap = snapshot();
        channel.publish(7L, snap);
        assertSame(snap, channel.latest(7L));
    }

    @Test
    void staleSessionIsRejected() {
        SnapshotChannel channel = new SnapshotChannel();
        channel.publish(7L, snapshot());
        PhysicsSnapshot fresh = snapshot();
        channel.publish(8L, fresh);
        assertNull(channel.latest(7L));
        assertSame(fresh, channel.latest(8L));
    }

    @Test
    void nullSnapshotIsIgnored() {
        SnapshotChannel channel = new SnapshotChannel();
        PhysicsSnapshot snap = snapshot();
        channel.publish(7L, snap);
        channel.publish(7L, null);
        assertSame(snap, channel.latest(7L));
    }

    @Test
    void clearDropsLatestSnapshot() {
        SnapshotChannel channel = new SnapshotChannel();
        channel.publish(7L, snapshot());
        channel.clear();
        assertNull(channel.latest(7L));
    }

    @Test
    void emptyChannelReturnsNull() {
        SnapshotChannel channel = new SnapshotChannel();
        assertNull(channel.latest(1L));
    }
}
