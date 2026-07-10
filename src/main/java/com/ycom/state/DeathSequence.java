package com.ycom.state;

/**
 * Timing of the death/win "ascension" animation, extracted from
 * {@link PlayingState} so it is testable without JavaFX: a fixed duration, a
 * short grace period before a keypress may skip it (so a late in-run input
 * cannot instantly dismiss the animation), and a 0..1 progress value the
 * renderer maps to position, rotation and alpha.
 */
public final class DeathSequence {

    public static final double DURATION_SECONDS = 3.5;
    public static final double SKIP_DELAY_SECONDS = 0.5;

    private boolean active = false;
    private boolean win = false;
    private double timerSeconds = 0.0;

    public void begin(boolean win) {
        this.active = true;
        this.win = win;
        this.timerSeconds = 0.0;
    }

    public void cancel() {
        active = false;
        timerSeconds = 0.0;
    }

    public void update(double dt) {
        if (active) {
            timerSeconds += dt;
        }
    }

    public boolean isActive() {
        return active;
    }

    public boolean isWin() {
        return win;
    }

    public double timerSeconds() {
        return timerSeconds;
    }

    /** Animation progress clamped to [0, 1]. */
    public double progress() {
        return Math.min(1.0, timerSeconds / DURATION_SECONDS);
    }

    /** True once the grace period elapsed and player input may end it early. */
    public boolean isSkippable() {
        return active && timerSeconds >= SKIP_DELAY_SECONDS;
    }

    /** True once the animation ran its full duration. */
    public boolean isFinished() {
        return active && timerSeconds >= DURATION_SECONDS;
    }
}
