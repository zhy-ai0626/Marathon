package com.ycom.system;

/**
 * Paces a run through named chapters: a one-off WARMUP, then a repeating
 * RHYTHM → PURSUIT → SPRINT cycle. Each chapter scales the danger budget so
 * intensity breathes instead of climbing monotonically. Pure function of
 * elapsed time — deterministic for replays and tests. The HUD shows the
 * current chapter label.
 */
public final class RunDirector {

    public enum Chapter {
        WARMUP("热身", 0.55),
        RHYTHM("节奏", 0.85),
        PURSUIT("追击", 1.00),
        SPRINT("冲刺！", 1.20);

        public final String label;
        public final double dangerMultiplier;

        Chapter(String label, double dangerMultiplier) {
            this.label = label;
            this.dangerMultiplier = dangerMultiplier;
        }
    }

    public static final double WARMUP_SECONDS = 12.0;
    public static final double RHYTHM_SECONDS = 20.0;
    public static final double PURSUIT_SECONDS = 15.0;
    public static final double SPRINT_SECONDS = 8.0;
    public static final double CYCLE_SECONDS =
            RHYTHM_SECONDS + PURSUIT_SECONDS + SPRINT_SECONDS;

    private RunDirector() {
    }

    public static Chapter chapterAt(double elapsedSeconds) {
        if (elapsedSeconds < WARMUP_SECONDS) {
            return Chapter.WARMUP;
        }
        double inCycle = (elapsedSeconds - WARMUP_SECONDS) % CYCLE_SECONDS;
        if (inCycle < RHYTHM_SECONDS) {
            return Chapter.RHYTHM;
        }
        if (inCycle < RHYTHM_SECONDS + PURSUIT_SECONDS) {
            return Chapter.PURSUIT;
        }
        return Chapter.SPRINT;
    }
}
