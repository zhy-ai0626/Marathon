package com.ycom.settings;

/**
 * Tick-based press buffer: a press stays consumable for {@link #BUFFER_TICKS}
 * physics ticks (8 ticks at 60 Hz ≈ 133 ms, inside the 100–150 ms design
 * window). Lets a jump/slide pressed slightly before landing still register,
 * without any wall-clock dependence so replays stay deterministic.
 */
public final class InputBuffer {

    public static final int BUFFER_TICKS = 8;

    private int remaining;

    /** Advance one physics tick; a new press (re)arms the buffer. */
    public void tick(boolean justPressed) {
        if (justPressed) {
            remaining = BUFFER_TICKS;
        } else if (remaining > 0) {
            remaining--;
        }
    }

    public boolean isBuffered() {
        return remaining > 0;
    }

    /** Returns true once per buffered press, then clears it. */
    public boolean consume() {
        if (remaining > 0) {
            remaining = 0;
            return true;
        }
        return false;
    }

    public void clear() {
        remaining = 0;
    }
}
