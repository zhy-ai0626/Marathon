package com.ycom.system;

import com.ycom.event.CoinCollectedEvent;
import com.ycom.event.EventBus;
import com.ycom.event.NearMissEvent;
import com.ycom.event.PlayerHitEvent;

/**
 * Style/combo meter rewarding risky play. Near-misses and coin pickups fill
 * the meter, time drains it, any hit dumps it to zero. The meter maps to a
 * tiered score multiplier that ScoreSystem applies to distance score, so
 * flowing play out-scores cautious play at identical distance. Deterministic:
 * driven only by dt and published events.
 */
public class FlowSystem {

    public static final double NEAR_MISS_GAIN = 0.34;
    public static final double COIN_GAIN = 0.04;
    public static final double DECAY_PER_SECOND = 0.06;

    public static final double TIER1_METER = 0.25;
    public static final double TIER2_METER = 0.60;
    public static final double TIER3_METER = 0.95;

    private volatile double meter = 0.0;

    public FlowSystem(EventBus eventBus) {
        eventBus.subscribe(NearMissEvent.class, event -> gain(NEAR_MISS_GAIN));
        eventBus.subscribe(CoinCollectedEvent.class, event -> gain(COIN_GAIN));
        eventBus.subscribe(PlayerHitEvent.class, event -> meter = 0.0);
    }

    private void gain(double amount) {
        meter = Math.min(1.0, meter + amount);
    }

    public void update(double dt) {
        meter = Math.max(0.0, meter - dt * DECAY_PER_SECOND);
    }

    /** Current meter fill, 0..1. */
    public double meter() {
        return meter;
    }

    /** Flow tier 0..3. */
    public int level() {
        double m = meter;
        if (m >= TIER3_METER) return 3;
        if (m >= TIER2_METER) return 2;
        if (m >= TIER1_METER) return 1;
        return 0;
    }

    /** Distance-score multiplier for the current tier. */
    public double multiplier() {
        return switch (level()) {
            case 3 -> 2.0;
            case 2 -> 1.5;
            case 1 -> 1.25;
            default -> 1.0;
        };
    }
}
