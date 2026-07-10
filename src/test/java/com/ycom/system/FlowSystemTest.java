package com.ycom.system;

import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.NearMissEvent;
import com.ycom.event.PlayerHitEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FlowSystemTest {

    private EventBus eventBus;
    private FlowSystem flow;

    @BeforeEach
    void setUp() {
        eventBus = new EventBus();
        flow = new FlowSystem(eventBus);
    }

    @Test
    void startsEmptyWithBaseMultiplier() {
        assertEquals(0.0, flow.meter(), 1e-9);
        assertEquals(0, flow.level());
        assertEquals(1.0, flow.multiplier(), 1e-9);
    }

    @Test
    void singleNearMissReachesTierOne() {
        eventBus.publish(new NearMissEvent(1L, "JUMP"));
        assertEquals(FlowSystem.NEAR_MISS_GAIN, flow.meter(), 1e-9);
        assertEquals(1, flow.level());
        assertEquals(1.25, flow.multiplier(), 1e-9);
    }

    @Test
    void twoNearMissesReachTierTwo() {
        eventBus.publish(new NearMissEvent(1L, "JUMP"));
        eventBus.publish(new NearMissEvent(2L, "SLIDE"));
        assertEquals(2 * FlowSystem.NEAR_MISS_GAIN, flow.meter(), 1e-9);
        assertEquals(2, flow.level());
        assertEquals(1.5, flow.multiplier(), 1e-9);
    }

    @Test
    void threeNearMissesClampAtFullMeterTierThree() {
        eventBus.publish(new NearMissEvent(1L, "JUMP"));
        eventBus.publish(new NearMissEvent(2L, "SLIDE"));
        eventBus.publish(new NearMissEvent(3L, "JUMP"));
        assertEquals(1.0, flow.meter(), 1e-9);
        assertEquals(3, flow.level());
        assertEquals(2.0, flow.multiplier(), 1e-9);
    }

    @Test
    void coinPickupAddsSmallGain() {
        eventBus.publish(new CoinCollectedEvent(10L, 1L, 1));
        assertEquals(FlowSystem.COIN_GAIN, flow.meter(), 1e-9);
        assertEquals(0, flow.level());
    }

    @Test
    void meterDecaysOverTime() {
        eventBus.publish(new NearMissEvent(1L, "JUMP"));
        flow.update(1.0);
        assertEquals(FlowSystem.NEAR_MISS_GAIN - FlowSystem.DECAY_PER_SECOND, flow.meter(), 1e-9);
        flow.update(100.0);
        assertEquals(0.0, flow.meter(), 1e-9);
    }

    @Test
    void playerHitDumpsMeterToZero() {
        eventBus.publish(new NearMissEvent(1L, "JUMP"));
        eventBus.publish(new NearMissEvent(2L, "SLIDE"));
        eventBus.publish(new PlayerHitEvent(1L, 2L, "OBSTACLE"));
        assertEquals(0.0, flow.meter(), 1e-9);
        assertEquals(1.0, flow.multiplier(), 1e-9);
    }
}
