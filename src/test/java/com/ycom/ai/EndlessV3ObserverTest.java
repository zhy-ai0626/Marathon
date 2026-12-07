package com.ycom.ai;

import com.ycom.core.Config;
import com.ycom.system.ActionInput;
import com.ycom.system.GameSession;
import com.ycom.theme.TrackTheme;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EndlessV3ObserverTest {

    @Test
    void encodesFinite122DimVectorFromLiveSession() {
        GameSession session = GameSession.forEndlessTraining(
                Config.Difficulty.MEDIUM, 92_000L, false, () -> {}, 0);
        session.setObstacleKit(TrackTheme.CLASSIC_UKIYO_E.definition().obstacleKit());
        ActionInput noop = new AiActionInput();
        session.update(Config.FIXED_TIMESTEP_SECONDS, noop);

        float[] features = EndlessV3Observer.encodeSession(session, 2);
        assertEquals(EndlessV3Observer.INPUT_SIZE, features.length);
        for (float v : features) {
            assertTrue(Float.isFinite(v), "Non-finite feature value: " + v);
        }
        // Center lane one-hot index 2 == 1.0, grounded index 9 == 1.0, prevAction=2 -> index 15 == 1.0
        assertEquals(1.0f, features[2], 1e-6f);
        assertEquals(1.0f, features[9], 1e-6f);
        assertEquals(1.0f, features[15], 1e-6f);
    }
}
