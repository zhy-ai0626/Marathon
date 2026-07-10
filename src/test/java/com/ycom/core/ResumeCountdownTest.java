package com.ycom.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResumeCountdownTest {

    private static void advance(ResumeCountdown c, double seconds) {
        double dt = 1.0 / 60.0;
        int ticks = (int) Math.round(seconds / dt);
        for (int i = 0; i < ticks; i++) {
            c.update(dt);
        }
    }

    @Test
    void startsInactiveWithNoText() {
        ResumeCountdown c = new ResumeCountdown();
        assertFalse(c.isActive());
        assertNull(c.displayText());
    }

    @Test
    void countsThreeTwoOneGoInOrder() {
        ResumeCountdown c = new ResumeCountdown();
        c.start();
        assertTrue(c.isActive());
        assertEquals("3", c.displayText());
        advance(c, ResumeCountdown.STEP_SECONDS + 0.05);
        assertEquals("2", c.displayText());
        advance(c, ResumeCountdown.STEP_SECONDS);
        assertEquals("1", c.displayText());
        advance(c, ResumeCountdown.STEP_SECONDS);
        assertEquals("GO!", c.displayText());
    }

    @Test
    void deactivatesAfterTotalDuration() {
        ResumeCountdown c = new ResumeCountdown();
        c.start();
        advance(c, ResumeCountdown.TOTAL_SECONDS + 0.05);
        assertFalse(c.isActive());
        assertNull(c.displayText());
    }

    @Test
    void cancelStopsImmediately() {
        ResumeCountdown c = new ResumeCountdown();
        c.start();
        c.cancel();
        assertFalse(c.isActive());
        assertNull(c.displayText());
    }

    @Test
    void restartRearmsFullCountdown() {
        ResumeCountdown c = new ResumeCountdown();
        c.start();
        advance(c, 2.0);
        c.start();
        assertEquals("3", c.displayText());
        assertTrue(c.isActive());
    }

    @Test
    void stepProgressStaysWithinUnitRange() {
        ResumeCountdown c = new ResumeCountdown();
        assertEquals(1.0, c.stepProgress());
        c.start();
        double dt = 1.0 / 60.0;
        while (c.isActive()) {
            double p = c.stepProgress();
            assertTrue(p >= 0.0 && p <= 1.0, "stepProgress out of range: " + p);
            c.update(dt);
        }
    }
}
