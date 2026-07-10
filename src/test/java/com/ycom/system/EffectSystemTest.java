package com.ycom.system;

import com.ycom.entity.EntityUpdateContext;
import com.ycom.entity.Player;
import com.ycom.event.EventBus;
import com.ycom.system.effect.PowerUpEffect;
import com.ycom.world.GameWorld;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EffectSystemTest {

    /** Minimal countdown effect that records its lifecycle calls. */
    private static final class FakeEffect implements PowerUpEffect {
        private final String id;
        private double timer;
        private double max;
        int startCalls = 0;
        int endCalls = 0;

        FakeEffect(String id, double duration) {
            this.id = id;
            this.timer = duration;
            this.max = duration;
        }

        @Override public String id() { return id; }
        @Override public double duration() { return timer; }
        @Override public double maxDuration() { return max; }
        @Override public void onStart(EntityUpdateContext ctx) { startCalls++; }
        @Override public void onTick(EntityUpdateContext ctx, double dt) { timer -= dt; }
        @Override public void onEnd(EntityUpdateContext ctx) { endCalls++; }
        @Override public boolean isFinished() { return timer <= 0; }
        @Override public void extendDuration(double duration) {
            timer = Math.max(timer, duration);
            max = Math.max(max, duration);
        }
    }

    private EffectSystem effects;
    private EntityUpdateContext ctx;

    @BeforeEach
    void setUp() {
        effects = new EffectSystem();
        GameWorld world = new GameWorld();
        ctx = new EntityUpdateContext(null, new EventBus(), new Player(), 0.016, world);
    }

    @Test
    void addEffectStartsItExactlyOnce() {
        FakeEffect boost = new FakeEffect("boost", 3.0);
        effects.addEffect(boost, ctx);
        assertEquals(1, boost.startCalls);
        assertTrue(effects.hasEffect("boost"));
    }

    @Test
    void addingSameIdExtendsInsteadOfStacking() {
        FakeEffect first = new FakeEffect("magnet", 1.0);
        FakeEffect second = new FakeEffect("magnet", 5.0);
        effects.addEffect(first, ctx);
        effects.addEffect(second, ctx);

        assertEquals(0, second.startCalls, "duplicate must not start");
        assertSame(first, effects.getEffect("magnet"));
        assertEquals(5.0, first.duration(), 1e-9, "duration must be extended");
        assertEquals(1, effects.getSnapshot().size());
    }

    @Test
    void updateRemovesFinishedEffectsAndCallsOnEnd() {
        FakeEffect shortLived = new FakeEffect("boost", 0.1);
        FakeEffect longLived = new FakeEffect("magnet", 10.0);
        effects.addEffect(shortLived, ctx);
        effects.addEffect(longLived, ctx);

        effects.update(0.2, ctx);

        assertEquals(1, shortLived.endCalls);
        assertFalse(effects.hasEffect("boost"));
        assertTrue(effects.hasEffect("magnet"));
        assertEquals(0, longLived.endCalls);
    }

    @Test
    void clearEndsEverythingImmediately() {
        FakeEffect a = new FakeEffect("boost", 3.0);
        FakeEffect b = new FakeEffect("magnet", 3.0);
        effects.addEffect(a, ctx);
        effects.addEffect(b, ctx);

        effects.clear(ctx);

        assertEquals(1, a.endCalls);
        assertEquals(1, b.endCalls);
        assertTrue(effects.getSnapshot().isEmpty());
    }

    @Test
    void getEffectReturnsNullForUnknownId() {
        assertNull(effects.getEffect("nope"));
        assertFalse(effects.hasEffect("nope"));
    }
}
