package com.ycom.state;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeathSequenceTest {

    @Test
    void inactiveByDefault() {
        DeathSequence seq = new DeathSequence();
        assertFalse(seq.isActive());
        assertFalse(seq.isSkippable());
        assertFalse(seq.isFinished());
        assertEquals(0.0, seq.timerSeconds(), 1e-9);
    }

    @Test
    void beginActivatesAndTracksWinFlag() {
        DeathSequence seq = new DeathSequence();
        seq.begin(true);
        assertTrue(seq.isActive());
        assertTrue(seq.isWin());
        seq.begin(false);
        assertFalse(seq.isWin());
    }

    @Test
    void notSkippableDuringGracePeriod() {
        DeathSequence seq = new DeathSequence();
        seq.begin(false);
        seq.update(0.4);
        assertFalse(seq.isSkippable());
        seq.update(0.2);
        assertTrue(seq.isSkippable());
    }

    @Test
    void finishedOnlyAfterFullDuration() {
        DeathSequence seq = new DeathSequence();
        seq.begin(false);
        seq.update(3.4);
        assertFalse(seq.isFinished());
        seq.update(0.2);
        assertTrue(seq.isFinished());
    }

    @Test
    void progressIsClampedToOne() {
        DeathSequence seq = new DeathSequence();
        seq.begin(false);
        seq.update(1.75);
        assertEquals(0.5, seq.progress(), 1e-9);
        seq.update(10.0);
        assertEquals(1.0, seq.progress(), 1e-9);
    }

    @Test
    void cancelResetsState() {
        DeathSequence seq = new DeathSequence();
        seq.begin(false);
        seq.update(2.0);
        seq.cancel();
        assertFalse(seq.isActive());
        assertEquals(0.0, seq.timerSeconds(), 1e-9);
        seq.update(1.0);
        assertEquals(0.0, seq.timerSeconds(), 1e-9);
    }
}
