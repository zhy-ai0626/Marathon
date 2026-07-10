package com.ycom.core;

import com.ycom.settings.GameAction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TutorialControllerTest {

    private static void completeStep(TutorialController t, GameAction action) {
        assertTrue(t.onAction(action), "step should accept " + action);
        double dt = 1.0 / 60.0;
        int ticks = (int) Math.ceil(TutorialController.ACK_SECONDS / dt) + 1;
        for (int i = 0; i < ticks; i++) {
            t.update(dt);
        }
    }

    @Test
    void startsInactive() {
        TutorialController t = new TutorialController();
        assertFalse(t.isActive());
        assertFalse(t.isFinished());
        assertNull(t.currentStep());
    }

    @Test
    void startActivatesFirstStep() {
        TutorialController t = new TutorialController();
        t.start();
        assertTrue(t.isActive());
        assertTrue(t.isAwaitingAction());
        assertEquals(TutorialController.Step.MOVE_LEFT, t.currentStep());
        assertEquals(1, t.stepNumber());
    }

    @Test
    void wrongActionDoesNotAdvance() {
        TutorialController t = new TutorialController();
        t.start();
        assertFalse(t.onAction(GameAction.JUMP));
        assertFalse(t.onAction(GameAction.PAUSE));
        assertEquals(TutorialController.Step.MOVE_LEFT, t.currentStep());
        assertTrue(t.isAwaitingAction());
    }

    @Test
    void correctActionShowsAckThenAdvances() {
        TutorialController t = new TutorialController();
        t.start();
        assertTrue(t.onAction(GameAction.MOVE_LEFT));
        assertTrue(t.showingAck());
        assertFalse(t.isAwaitingAction());
        // A second press during the ack must not double-advance.
        assertFalse(t.onAction(GameAction.MOVE_LEFT));
        double dt = 1.0 / 60.0;
        int ticks = (int) Math.ceil(TutorialController.ACK_SECONDS / dt) + 1;
        for (int i = 0; i < ticks; i++) {
            t.update(dt);
        }
        assertEquals(TutorialController.Step.MOVE_RIGHT, t.currentStep());
        assertEquals(2, t.stepNumber());
    }

    @Test
    void fullSequenceFinishesTutorial() {
        TutorialController t = new TutorialController();
        t.start();
        completeStep(t, GameAction.MOVE_LEFT);
        completeStep(t, GameAction.MOVE_RIGHT);
        completeStep(t, GameAction.JUMP);
        completeStep(t, GameAction.SLIDE);
        assertTrue(t.isFinished());
        assertFalse(t.isActive());
        assertNull(t.currentStep());
    }

    @Test
    void restartRearmsFromFirstStep() {
        TutorialController t = new TutorialController();
        t.start();
        completeStep(t, GameAction.MOVE_LEFT);
        completeStep(t, GameAction.MOVE_RIGHT);
        t.start();
        assertEquals(TutorialController.Step.MOVE_LEFT, t.currentStep());
        assertEquals(1, t.stepNumber());
        assertFalse(t.isFinished());
    }
}
