package com.ycom.core;

import com.ycom.render.RenderFrame;
import java.util.List;
import com.ycom.system.ParticleSystem;
import com.ycom.system.effect.PowerUpEffect;

public record PhysicsSnapshot(
    RenderFrame renderFrame,
    int score,
    int coins,
    int runCoins,
    double playerZ,
    int revivalCount,
    double worldRate,
    boolean dyingAnimation,
    boolean awaitingRevival,
    double deathTimer,
    List<ParticleSystem.Shard> particles,
    List<PowerUpEffect> effects,
    List<com.ycom.system.mission.Mission> missions,
    String chapterLabel,
    double flowMeter,
    double flowMultiplier,
    String modeLabel,
    com.ycom.replay.GhostTrace.Sample ghost,
    GameMode mode,
    double elapsedSeconds,
    int endlessTier
) {}
