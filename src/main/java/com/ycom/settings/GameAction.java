package com.ycom.settings;

import javafx.scene.input.KeyCode;

/**
 * Rebindable player actions. Each action ships with a primary and a
 * secondary default key matching the pre-V2 hardcoded controls
 * (arrow keys plus WASD, P/ESCAPE for pause).
 */
public enum GameAction {
    MOVE_LEFT("左移", KeyCode.LEFT, KeyCode.A),
    MOVE_RIGHT("右移", KeyCode.RIGHT, KeyCode.D),
    JUMP("跳跃", KeyCode.UP, KeyCode.W),
    SLIDE("滑铲", KeyCode.DOWN, KeyCode.S),
    PAUSE("暂停", KeyCode.P, KeyCode.ESCAPE);

    public final String label;
    public final KeyCode defaultPrimary;
    public final KeyCode defaultSecondary;

    GameAction(String label, KeyCode defaultPrimary, KeyCode defaultSecondary) {
        this.label = label;
        this.defaultPrimary = defaultPrimary;
        this.defaultSecondary = defaultSecondary;
    }
}
