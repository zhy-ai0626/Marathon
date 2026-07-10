package com.ycom.replay;

import com.ycom.core.Config;
import com.ycom.settings.GameAction;
import com.ycom.system.ActionInput;

import java.util.ArrayList;
import java.util.List;

/**
 * Records the player's input events at fixed physics ticks (never positions).
 *
 * <p>Jump/slide presses are also captured when they enter the input buffer
 * while the recorder was not seeing a rising edge — presses buffered across
 * countdown or pause boundaries would otherwise be lost from the replay.</p>
 */
public final class ReplayRecorder {

    private final long seed;
    private final String mode;
    private final String difficulty;
    private final String theme;
    private final String skin;
    private final String dailyDate;
    private final String rulesVersion;
    private final boolean headStart;
    private final int startingCoins;
    private final int startingCapsules;
    private final long startedAtEpochMs = System.currentTimeMillis();
    private final List<Replay.Event> events = new ArrayList<>();
    private boolean jumpWasBuffered;
    private boolean slideWasBuffered;

    public ReplayRecorder(long seed, String mode, String difficulty, String theme, String skin,
                          String dailyDate, String rulesVersion, boolean headStart,
                          int startingCoins, int startingCapsules) {
        this.seed = seed;
        this.mode = mode;
        this.difficulty = difficulty;
        this.theme = theme;
        this.skin = skin;
        this.dailyDate = dailyDate;
        this.rulesVersion = rulesVersion;
        this.headStart = headStart;
        this.startingCoins = startingCoins;
        this.startingCapsules = startingCapsules;
    }

    /** Samples live input for one tick; call immediately before the session update. */
    public void sample(ActionInput input, int tick) {
        if (input.isActionJustPressed(GameAction.MOVE_LEFT)) {
            events.add(new Replay.Event(tick, Replay.Action.MOVE_LEFT));
        }
        if (input.isActionJustPressed(GameAction.MOVE_RIGHT)) {
            events.add(new Replay.Event(tick, Replay.Action.MOVE_RIGHT));
        }
        jumpWasBuffered = sampleBuffered(input, GameAction.JUMP, Replay.Action.JUMP, tick, jumpWasBuffered);
        slideWasBuffered = sampleBuffered(input, GameAction.SLIDE, Replay.Action.SLIDE, tick, slideWasBuffered);
    }

    private boolean sampleBuffered(ActionInput input, GameAction action, Replay.Action recorded,
                                   int tick, boolean wasBuffered) {
        boolean buffered = input.hasBufferedAction(action);
        if (input.isActionJustPressed(action) || (buffered && !wasBuffered)) {
            events.add(new Replay.Event(tick, recorded));
        }
        return buffered;
    }

    /** Marks a revive so playback can revive the ghost at the same tick. */
    public void markRevive(boolean capsule, int tick) {
        events.add(new Replay.Event(tick, capsule ? Replay.Action.REVIVE_CAPSULE : Replay.Action.REVIVE_COINS));
    }

    public int eventCount() {
        return events.size();
    }

    public Replay finish(int durationTicks, int finalScore, int finalDistance) {
        ReplayHeader header = new ReplayHeader(
                ReplayCodec.FORMAT_VERSION, ReplayCodec.GAME_VERSION, seed, mode, difficulty,
                theme, skin, (int) Math.round(1.0 / Config.FIXED_TIMESTEP_SECONDS),
                startedAtEpochMs, durationTicks, dailyDate, rulesVersion, headStart,
                startingCoins, startingCapsules, finalScore, finalDistance);
        return new Replay(header, List.copyOf(events));
    }
}
