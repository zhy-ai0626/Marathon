package com.ycom.replay;

import com.ycom.settings.GameAction;
import com.ycom.settings.InputBuffer;
import com.ycom.system.ActionInput;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Feeds recorded replay events back into the simulation tick by tick.
 *
 * <p>Jump and slide presses go through the same {@link InputBuffer} the live
 * {@code InputSystem} uses, so buffered-press timing during playback matches
 * the original run exactly.</p>
 */
public final class ScriptedInput implements ActionInput {

    private final Map<Integer, Set<Replay.Action>> pressesByTick = new HashMap<>();
    private final InputBuffer jumpBuffer = new InputBuffer();
    private final InputBuffer slideBuffer = new InputBuffer();
    private Set<Replay.Action> current = Set.of();

    public ScriptedInput(Iterable<Replay.Event> events) {
        for (Replay.Event e : events) {
            Replay.Action a = e.action();
            if (a == Replay.Action.MOVE_LEFT || a == Replay.Action.MOVE_RIGHT
                    || a == Replay.Action.JUMP || a == Replay.Action.SLIDE) {
                pressesByTick.computeIfAbsent(e.tick(), t -> EnumSet.noneOf(Replay.Action.class)).add(a);
            }
        }
    }

    /** Advances to tick {@code t}; must be called once before each session update. */
    public void tick(int t) {
        current = pressesByTick.getOrDefault(t, Set.of());
        jumpBuffer.tick(current.contains(Replay.Action.JUMP));
        slideBuffer.tick(current.contains(Replay.Action.SLIDE));
    }

    @Override
    public boolean isActionJustPressed(GameAction action) {
        Replay.Action mapped = map(action);
        return mapped != null && current.contains(mapped);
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

    private static Replay.Action map(GameAction action) {
        return switch (action) {
            case MOVE_LEFT -> Replay.Action.MOVE_LEFT;
            case MOVE_RIGHT -> Replay.Action.MOVE_RIGHT;
            case JUMP -> Replay.Action.JUMP;
            case SLIDE -> Replay.Action.SLIDE;
            default -> null;
        };
    }
}
