package com.ycom.system.effect;
import com.ycom.entity.EntityUpdateContext;

/**
 * A timed status effect applied to the running player (boost, magnet,
 * score multiplier, revive invincibility, ...).
 *
 * <p>Lifecycle, driven by {@link com.ycom.system.EffectSystem}:
 * {@code onStart} once when activated, {@code onTick} every frame until
 * {@code isFinished()}, then {@code onEnd} exactly once. {@link #id()}
 * identifies the effect kind — re-collecting a pickup with the same id
 * calls {@link #extendDuration} on the live instance instead of starting
 * a second one. {@code duration()}/{@code maxDuration()} feed the HUD
 * countdown bars.
 */
public interface PowerUpEffect {
    String id();
    double duration();
    double maxDuration();
    void onStart(EntityUpdateContext ctx);
    void onTick(EntityUpdateContext ctx, double dt);
    void onEnd(EntityUpdateContext ctx);
    boolean isFinished();
    void extendDuration(double duration);
}
