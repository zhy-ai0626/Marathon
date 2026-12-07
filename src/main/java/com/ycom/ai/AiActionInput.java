package com.ycom.ai;

import com.ycom.settings.GameAction;
import com.ycom.settings.InputBuffer;
import com.ycom.system.ActionInput;
import com.ycom.system.GameSession;
import com.ycom.training.TrainingRun;

/**
 * {@link ActionInput} driven by the pure-Java {@link DuelingQNet} policy at a fixed decision stride.
 *
 * <p>Callers invoke {@link #beforeTick(GameSession)} once prior to {@link GameSession#update(double, ActionInput)}
 * on each fixed physics tick; jump/slide buffering matches {@code TrainingRun} so offline ghost
 * simulations reproduce live AI runs identically.</p>
 */
public final class AiActionInput implements ActionInput {

    private final DuelingQNet net;
    private final int ticksPerAction;
    private final InputBuffer jumpBuffer = new InputBuffer();
    private final InputBuffer slideBuffer = new InputBuffer();

    private int prevAction = 0;
    private int tickCounter = 0;
    private TrainingRun.Action currentAction = TrainingRun.Action.KEEP;

    public AiActionInput() {
        this(DuelingQNet.loadDefault());
    }

    public AiActionInput(DuelingQNet net) {
        this.net = net;
        this.ticksPerAction = net.ticksPerAction();
    }

    /** Clears decision state and input buffers before a fresh run. */
    public void reset() {
        prevAction = 0;
        tickCounter = 0;
        currentAction = TrainingRun.Action.KEEP;
        jumpBuffer.clear();
        slideBuffer.clear();
    }

    /** Samples the live observation on decision ticks and advances buffers for the next physics step. */
    public void beforeTick(GameSession session) {
        if (tickCounter % ticksPerAction == 0) {
            float[] features = EndlessV3Observer.encodeSession(session, prevAction);
            int actionIdx = net.chooseAction(features);
            currentAction = toAction(actionIdx);
            prevAction = actionIdx;
        } else {
            currentAction = TrainingRun.Action.KEEP;
        }
        jumpBuffer.tick(currentAction == TrainingRun.Action.JUMP);
        slideBuffer.tick(currentAction == TrainingRun.Action.SLIDE);
        tickCounter++;
    }

    private static TrainingRun.Action toAction(int actionIdx) {
        return switch (actionIdx) {
            case 0 -> TrainingRun.Action.KEEP;
            case 1 -> TrainingRun.Action.LEFT;
            case 2 -> TrainingRun.Action.RIGHT;
            case 3 -> TrainingRun.Action.JUMP;
            case 4 -> TrainingRun.Action.SLIDE;
            default -> throw new IllegalArgumentException("Invalid AI action index: " + actionIdx);
        };
    }

    @Override
    public boolean isActionJustPressed(GameAction action) {
        return switch (action) {
            case MOVE_LEFT -> currentAction == TrainingRun.Action.LEFT;
            case MOVE_RIGHT -> currentAction == TrainingRun.Action.RIGHT;
            case JUMP -> currentAction == TrainingRun.Action.JUMP;
            case SLIDE -> currentAction == TrainingRun.Action.SLIDE;
            default -> false;
        };
    }

    @Override
    public boolean consumeBufferedAction(GameAction action) {
        return switch (action) {
            case JUMP -> jumpBuffer.consume();
            case SLIDE -> slideBuffer.consume();
            default -> isActionJustPressed(action);
        };
    }

    @Override
    public boolean hasBufferedAction(GameAction action) {
        return switch (action) {
            case JUMP -> jumpBuffer.isBuffered();
            case SLIDE -> slideBuffer.isBuffered();
            default -> false;
        };
    }
}
