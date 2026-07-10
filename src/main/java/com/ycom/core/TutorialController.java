package com.ycom.core;

import com.ycom.settings.GameAction;

/**
 * Action-gated first-run tutorial: each step waits until the player actually
 * performs the bound action, shows a short acknowledgement, then advances.
 * The world stays frozen while it runs. Pure state, JavaFX-free, so it is
 * unit-testable headlessly; persistence of completion lives in GameSettings.
 */
public final class TutorialController {

    public static final double ACK_SECONDS = 0.6;

    public enum Step {
        MOVE_LEFT(GameAction.MOVE_LEFT, "向左移动"),
        MOVE_RIGHT(GameAction.MOVE_RIGHT, "向右移动"),
        JUMP(GameAction.JUMP, "跳过低障碍"),
        SLIDE(GameAction.SLIDE, "滑过高障碍");

        public final GameAction action;
        public final String label;

        Step(GameAction action, String label) {
            this.action = action;
            this.label = label;
        }
    }

    private int index = -1;
    private double ackTimer;

    public void start() {
        index = 0;
        ackTimer = 0.0;
    }

    public boolean isActive() {
        return index >= 0 && !isFinished();
    }

    public boolean isFinished() {
        return index >= Step.values().length;
    }

    /** The step being taught, or {@code null} when inactive/finished. */
    public Step currentStep() {
        return isActive() ? Step.values()[index] : null;
    }

    /** True while the "GREAT!" acknowledgement of a completed step shows. */
    public boolean showingAck() {
        return isActive() && ackTimer > 0.0;
    }

    public boolean isAwaitingAction() {
        return isActive() && ackTimer <= 0.0;
    }

    public int stepNumber() {
        return Math.min(index + 1, Step.values().length);
    }

    public int stepCount() {
        return Step.values().length;
    }

    /** Feeds a performed action; returns true if it completed the current step. */
    public boolean onAction(GameAction action) {
        if (!isAwaitingAction() || action != Step.values()[index].action) {
            return false;
        }
        ackTimer = ACK_SECONDS;
        return true;
    }

    public void update(double dt) {
        if (isActive() && ackTimer > 0.0) {
            ackTimer -= dt;
            if (ackTimer <= 0.0) {
                ackTimer = 0.0;
                index++;
            }
        }
    }
}
