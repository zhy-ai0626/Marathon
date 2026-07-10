package com.ycom.state;

/**
 * Pure geometry and input arbitration for the revive prompt, extracted from
 * {@link PlayingState} so both are testable without JavaFX. The layout is a
 * centered panel with three stacked buttons (capsule revive, coin revive,
 * give up); {@link #decide} reproduces the prompt's input priority: keyboard
 * shortcuts first (Y, then C, then N/ESC), then mouse clicks top-to-bottom.
 */
public final class RevivePanelLayout {

    public static final double PANEL_W = 760.0;
    public static final double PANEL_H = 820.0;
    public static final double BUTTON_W = 660.0;
    public static final double BUTTON_H = 108.0;
    public static final double BUTTON_GAP = 18.0;
    public static final double FIRST_BUTTON_Y_OFFSET = 340.0;

    /** Axis-aligned hit box in logical screen coordinates. */
    public record ButtonRect(double x, double y, double w, double h) {
        public boolean contains(double px, double py) {
            return px >= x && px <= x + w && py >= y && py <= y + h;
        }
    }

    public enum Choice { CAPSULE, COIN, QUIT, NONE }

    private final double screenW;
    private final double screenH;

    public RevivePanelLayout(double screenW, double screenH) {
        this.screenW = screenW;
        this.screenH = screenH;
    }

    public double panelX() {
        return (screenW - PANEL_W) / 2.0;
    }

    public double panelY() {
        return (screenH - PANEL_H) / 2.0;
    }

    public ButtonRect capsuleButton() {
        return buttonRect(0);
    }

    public ButtonRect coinButton() {
        return buttonRect(1);
    }

    public ButtonRect quitButton() {
        return buttonRect(2);
    }

    private ButtonRect buttonRect(int index) {
        double x = (screenW - BUTTON_W) / 2.0;
        double y = panelY() + FIRST_BUTTON_Y_OFFSET + index * (BUTTON_H + BUTTON_GAP);
        return new ButtonRect(x, y, BUTTON_W, BUTTON_H);
    }

    /**
     * Resolves one tick's inputs into a choice. The capsule shortcut only
     * fires when a capsule is actually available; the coin shortcut always
     * fires (an unaffordable attempt fails gracefully in the session, exactly
     * as before the extraction). The {@code over*} flags are expected to
     * already include availability.
     */
    public static Choice decide(boolean capsuleAvailable,
                                boolean capsuleKey, boolean coinKey, boolean quitKey,
                                boolean clicked,
                                boolean overCapsule, boolean overCoin, boolean overQuit) {
        if (capsuleKey && capsuleAvailable) {
            return Choice.CAPSULE;
        }
        if (coinKey) {
            return Choice.COIN;
        }
        if (quitKey) {
            return Choice.QUIT;
        }
        if (clicked) {
            if (overCapsule) {
                return Choice.CAPSULE;
            }
            if (overCoin) {
                return Choice.COIN;
            }
            if (overQuit) {
                return Choice.QUIT;
            }
        }
        return Choice.NONE;
    }
}
