package com.ycom.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TimeManagerEndlessTest {

    @AfterEach
    void tearDown() {
        TimeManager.reset();
    }

    @Test
    void standardModeCapsAtMaxTimeScaleAndExactBoostRate() {
        TimeManager.reset(Config.Difficulty.MEDIUM, false, 0);
        for (int i = 0; i < 60 * 180; i++) {
            TimeManager.update(Config.FIXED_TIMESTEP_SECONDS);
        }
        assertEquals(Config.MAX_TIME_SCALE, TimeManager.getDifficultyTimeScale(), 1e-9);

        TimeManager.activateBoost(Config.BOOST_DURATION, Config.BOOST_WORLD_RATE, Config.BOOST_BGM_RATE);
        assertEquals(Config.BOOST_WORLD_RATE, TimeManager.getWorldRate(), 1e-9);
        assertEquals(Config.BOOST_BGM_RATE, TimeManager.getAudioRate(), 1e-9);
    }

    @Test
    void endlessModeBreaksStandardSpeedCapAndBoostNeverSlowsDown() {
        TimeManager.reset(Config.Difficulty.MEDIUM, true, 0);
        for (int i = 0; i < 60 * 240; i++) {
            TimeManager.update(Config.FIXED_TIMESTEP_SECONDS);
        }
        double speed = TimeManager.getDifficultyTimeScale();
        assertTrue(speed > Config.BOOST_WORLD_RATE,
                "endless speed after 240s should exceed standard boost rate, was " + speed);
        assertTrue(TimeManager.getAudioRate() <= Config.MAX_BGM_RATE + 1e-9);

        TimeManager.activateBoost(Config.BOOST_DURATION, Config.BOOST_WORLD_RATE, Config.BOOST_BGM_RATE);
        assertTrue(TimeManager.getWorldRate() > speed,
                "boost must accelerate rather than slow down high-speed endless runs");
        assertTrue(TimeManager.getWorldRate() <= Config.ENDLESS_MAX_BOOST_WORLD_RATE + 1e-9);
        assertTrue(TimeManager.getAudioRate() <= Config.MAX_BGM_RATE + 1e-9);
    }
}
