package com.ycom.replay;

import com.ycom.settings.GameAction;
import com.ycom.system.ActionInput;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayRecorderTest {

    private static final class FakeInput implements ActionInput {
        final Set<GameAction> pressed = EnumSet.noneOf(GameAction.class);
        final Set<GameAction> buffered = EnumSet.noneOf(GameAction.class);

        @Override
        public boolean isActionJustPressed(GameAction action) {
            return pressed.contains(action);
        }

        @Override
        public boolean consumeBufferedAction(GameAction action) {
            return buffered.remove(action);
        }

        @Override
        public boolean hasBufferedAction(GameAction action) {
            return buffered.contains(action);
        }
    }

    private static ReplayRecorder recorder() {
        return new ReplayRecorder(42L, "ENDLESS", "MEDIUM", "CLASSIC_UKIYO_E", "DEFAULT",
                null, null, false, 10, 2);
    }

    @Test
    void movePressesAreRecordedAtTheSampledTick() {
        ReplayRecorder recorder = recorder();
        FakeInput input = new FakeInput();

        recorder.sample(input, 0);
        input.pressed.add(GameAction.MOVE_LEFT);
        recorder.sample(input, 3);
        input.pressed.clear();
        input.pressed.add(GameAction.MOVE_RIGHT);
        recorder.sample(input, 5);
        input.pressed.clear();
        recorder.sample(input, 6);

        Replay replay = recorder.finish(10, 0, 0);
        assertEquals(List.of(
                new Replay.Event(3, Replay.Action.MOVE_LEFT),
                new Replay.Event(5, Replay.Action.MOVE_RIGHT)), replay.events());
    }

    @Test
    void bufferedJumpIsRecordedOnceOnBufferEntry() {
        ReplayRecorder recorder = recorder();
        FakeInput input = new FakeInput();

        recorder.sample(input, 0);
        input.buffered.add(GameAction.JUMP);
        recorder.sample(input, 1);
        recorder.sample(input, 2);
        input.buffered.clear();
        recorder.sample(input, 3);
        input.buffered.add(GameAction.JUMP);
        recorder.sample(input, 4);

        Replay replay = recorder.finish(10, 0, 0);
        assertEquals(List.of(
                new Replay.Event(1, Replay.Action.JUMP),
                new Replay.Event(4, Replay.Action.JUMP)), replay.events());
    }

    @Test
    void justPressedSlideIsRecordedWithoutBuffering() {
        ReplayRecorder recorder = recorder();
        FakeInput input = new FakeInput();

        input.pressed.add(GameAction.SLIDE);
        recorder.sample(input, 7);

        Replay replay = recorder.finish(10, 0, 0);
        assertEquals(List.of(new Replay.Event(7, Replay.Action.SLIDE)), replay.events());
    }

    @Test
    void reviveMarksAreRecorded() {
        ReplayRecorder recorder = recorder();

        recorder.markRevive(true, 100);
        recorder.markRevive(false, 200);

        assertEquals(2, recorder.eventCount());
        Replay replay = recorder.finish(300, 0, 0);
        assertEquals(List.of(
                new Replay.Event(100, Replay.Action.REVIVE_CAPSULE),
                new Replay.Event(200, Replay.Action.REVIVE_COINS)), replay.events());
    }

    @Test
    void finishBuildsCompleteHeader() {
        ReplayRecorder recorder = new ReplayRecorder(-7L, "DAILY", "HARD", "NEON", "RUNNER",
                "2026-07-10", "rules-v2", true, 25, 3);

        ReplayHeader h = recorder.finish(1800, 4200, 1500).header();

        assertEquals(ReplayCodec.FORMAT_VERSION, h.formatVersion());
        assertEquals(ReplayCodec.GAME_VERSION, h.gameVersion());
        assertEquals(-7L, h.seed());
        assertEquals("DAILY", h.mode());
        assertEquals("HARD", h.difficulty());
        assertEquals("NEON", h.theme());
        assertEquals("RUNNER", h.skin());
        assertEquals(60, h.tickRate());
        assertTrue(h.startedAtEpochMs() > 0);
        assertEquals(1800, h.durationTicks());
        assertEquals("2026-07-10", h.dailyDate());
        assertEquals("rules-v2", h.rulesVersion());
        assertTrue(h.headStart());
        assertEquals(25, h.startingCoins());
        assertEquals(3, h.startingCapsules());
        assertEquals(4200, h.finalScore());
        assertEquals(1500, h.finalDistance());
    }
}
