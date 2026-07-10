package com.ycom.core;

/**
 * 3-2-1-GO countdown shown before play resumes (after pause, focus loss or
 * revive), so the player is never dropped straight back into a moving world.
 * Pure dt-driven state, JavaFX-free, so it is unit-testable headlessly.
 */
public final class ResumeCountdown {

    public static final double STEP_SECONDS = 0.8;
    public static final double GO_SECONDS = 0.5;
    public static final double TOTAL_SECONDS = 3.0 * STEP_SECONDS + GO_SECONDS;

    private double remaining;

    public void start() {
        remaining = TOTAL_SECONDS;
    }

    public void cancel() {
        remaining = 0.0;
    }

    public boolean isActive() {
        return remaining > 0.0;
    }

    public void update(double dt) {
        if (remaining > 0.0) {
            remaining = Math.max(0.0, remaining - dt);
        }
    }

    /** "3", "2", "1" or "GO!"; {@code null} when inactive. */
    public String displayText() {
        if (remaining <= 0.0) {
            return null;
        }
        if (remaining > GO_SECONDS + 2.0 * STEP_SECONDS) {
            return "3";
        }
        if (remaining > GO_SECONDS + STEP_SECONDS) {
            return "2";
        }
        if (remaining > GO_SECONDS) {
            return "1";
        }
        return "GO!";
    }

    /** Elapsed fraction (0..1) of the current step, for the pop animation. */
    public double stepProgress() {
        if (remaining <= 0.0) {
            return 1.0;
        }
        if (remaining > GO_SECONDS) {
            double inStep = (remaining - GO_SECONDS) % STEP_SECONDS;
            if (inStep == 0.0) {
                inStep = STEP_SECONDS;
            }
            return 1.0 - inStep / STEP_SECONDS;
        }
        return 1.0 - remaining / GO_SECONDS;
    }
}
