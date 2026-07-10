package com.ycom.system;

import com.ycom.settings.GameAction;

/**
 * The minimal input surface the simulation consumes each physics tick.
 *
 * <p>{@link InputSystem} implements it for live keyboard play; replay playback
 * substitutes a scripted implementation so a recorded run can be re-simulated
 * deterministically without a real input device.</p>
 */
public interface ActionInput {

    /** True only on the tick where the action's key went down. */
    boolean isActionJustPressed(GameAction action);

    /** Consumes a pending buffered press (JUMP/SLIDE), returning whether one fired. */
    boolean consumeBufferedAction(GameAction action);

    /** Peeks whether a buffered press is pending without consuming it. */
    boolean hasBufferedAction(GameAction action);
}
