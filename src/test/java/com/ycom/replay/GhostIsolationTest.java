package com.ycom.replay;

import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.settings.GameAction;
import com.ycom.system.ActionInput;
import com.ycom.system.GameSession;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class GhostIsolationTest {

    private static final class NoInput implements ActionInput {
        @Override
        public boolean isActionJustPressed(GameAction action) {
            return false;
        }

        @Override
        public boolean consumeBufferedAction(GameAction action) {
            return false;
        }

        @Override
        public boolean hasBufferedAction(GameAction action) {
            return false;
        }
    }

    private record LiveOutcome(int score, int distance, int ticks) {}

    private static LiveOutcome runLive(long seed, int maxTicks) {
        AtomicBoolean died = new AtomicBoolean(false);
        GameSession session = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, seed,
                0, 0, false, () -> died.set(true));
        NoInput input = new NoInput();
        int t = 0;
        for (; t < maxTicks && !died.get(); t++) {
            session.update(Config.FIXED_TIMESTEP_SECONDS, input);
        }
        return new LiveOutcome(session.score(), session.distanceMeters(), t);
    }

    private static List<String> missionDescriptions(GameSession session) {
        List<String> descriptions = new ArrayList<>();
        for (com.ycom.system.mission.Mission m : session.missions()) {
            descriptions.add(m.description());
        }
        return descriptions;
    }

    @Test
    void ghostSimulationLeavesLiveRunsUnchanged() {
        long seed = 987654321L;
        LiveOutcome before = runLive(seed, 480);

        ReplayHeader header = new ReplayHeader(
                ReplayCodec.FORMAT_VERSION, ReplayCodec.GAME_VERSION, 123L, "ENDLESS", "MEDIUM",
                "CLASSIC_UKIYO_E", "DEFAULT", 60, 1783699200000L, 480,
                null, null, false, 0, 0, 0, 0);
        ReplayPlayer.simulate(new Replay(header, List.of(new Replay.Event(30, Replay.Action.JUMP))));

        LiveOutcome after = runLive(seed, 480);
        assertEquals(before, after);
    }

    @Test
    void isolatedGhostSessionsRerollIdenticalMissionsForSameSeed() {
        GameSession a = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, 5L,
                0, 0, false, () -> {}, true);
        GameSession b = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, 5L,
                0, 0, false, () -> {}, true);

        assertEquals(missionDescriptions(a), missionDescriptions(b));
    }

    @Test
    void sharedSessionsRememberMissionHistoryAcrossRuns() {
        GameSession first = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, 5L,
                0, 0, false, () -> {});
        GameSession second = new GameSession(Config.Difficulty.MEDIUM, GameMode.ENDLESS, 5L,
                0, 0, false, () -> {});

        assertNotEquals(missionDescriptions(first), missionDescriptions(second));
    }
}
