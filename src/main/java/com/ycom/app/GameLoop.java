package com.ycom.app;

import javafx.animation.AnimationTimer;
import javafx.scene.canvas.Canvas;
import javafx.scene.Scene;
import com.ycom.core.Config;
import com.ycom.core.FrameMetrics;
import com.ycom.core.PhysicsSnapshot;
import com.ycom.core.SnapshotChannel;
import com.ycom.core.TimeManager;
import com.ycom.render.DebugOverlay;
import com.ycom.state.GameStateManager;
import com.ycom.system.InputSystem;
import com.ycom.resource.AssetManager;
import com.ycom.resource.AudioManager;
import com.ycom.util.GameLog;
import javafx.scene.canvas.GraphicsContext;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class GameLoop extends AnimationTimer {
    // Under sustained overload scheduleAtFixedRate fires catch-up ticks
    // back-to-back; past this many in a row the backlog is dropped instead of
    // fast-forwarding the world, so the game slows down but stays responsive.
    private static final int MAX_CONSECUTIVE_BACKLOG_TICKS = 3;
    private static final int METRICS_WINDOW = 240;

    private final GameStateManager stateManager;
    private final InputSystem inputSystem;
    private final Canvas canvas;
    private final double fixedDt;
    private final long fixedNanos;

    // FPS counting variables (JavaFX thread only)
    private long lastNanos = 0;
    private long fpsTimer = 0;
    private int frameCount = 0;
    private double currentFps = 0.0;
    private String fpsString = "帧率：0.0";
    private static final javafx.scene.text.Font FPS_FONT = javafx.scene.text.Font.font("Monospaced", javafx.scene.text.FontWeight.BOLD, 20);

    // Snapshot handoff physics -> render; sessionId tagging rejects frames
    // from a previous run after a quick restart or state switch.
    private final SnapshotChannel snapshots = new SnapshotChannel();
    private final ScheduledExecutorService physicsExecutor;

    // Render diagnostics (owned by the JavaFX thread).
    private final FrameMetrics renderFrames;
    private final DebugOverlay debugOverlay = new DebugOverlay();

    // Physics diagnostics (owned by the physics thread except the volatile).
    private final FrameMetrics physicsTicks;
    private long lastTickStartNanos = 0;
    private int consecutiveBacklogTicks = 0;
    private long lastOverrunLogNanos = 0;
    private long lastPhysicsSummaryNanos = 0;
    private volatile long backlogTicksSkipped = 0;

    public GameLoop(Canvas canvas, Scene scene) {
        this.canvas = canvas;
        AssetManager.init();
        AudioManager.init();
        com.ycom.settings.SettingsService.init();
        TimeManager.init();

        inputSystem = new InputSystem(scene);
        stateManager = new GameStateManager(canvas, inputSystem, snapshots);
        fixedDt = TimeManager.getFixedDt();
        fixedNanos = Math.round(fixedDt * 1_000_000_000.0);
        // A render frame is "slow" past two physics periods (below ~30 FPS);
        // a physics tick is over budget past one period.
        renderFrames = new FrameMetrics(METRICS_WINDOW, fixedNanos * 2);
        physicsTicks = new FrameMetrics(METRICS_WINDOW, fixedNanos);
        physicsExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "ycom-physics");
            thread.setDaemon(true);
            return thread;
        });
        physicsExecutor.scheduleAtFixedRate(this::updatePhysics, 0L, fixedNanos, TimeUnit.NANOSECONDS);
    }

    @Override
    public void handle(long now) {
        if (lastNanos == 0) {
            lastNanos = now;
            fpsTimer = now;
            frameCount = 0;
            return;
        }

        long elapsed = now - lastNanos;
        lastNanos = now;

        // Prevent death spiral if game hangs
        if (elapsed > 250_000_000L) {
            elapsed = 250_000_000L;
        }
        // The clamped inter-frame time is the render-frame duration sample
        // behind the debug overlay percentiles.
        renderFrames.record(elapsed);

        frameCount++;
        if (now - fpsTimer >= 1_000_000_000L) {
            currentFps = (double) frameCount * 1_000_000_000L / (now - fpsTimer);
            fpsString = String.format("帧率：%.1f", currentFps);
            frameCount = 0;
            fpsTimer = now;
            renderFrames.summarize();
        }
        GraphicsContext gc = getGraphicsContext();
        stateManager.render();
        gc.restore();

        com.ycom.settings.GameSettings settings = com.ycom.settings.SettingsService.get();
        if (settings.showFps) {
            GraphicsContext rootGc = canvas.getGraphicsContext2D();
            rootGc.save();
            rootGc.setTransform(1, 0, 0, 1, 0, 0); // Reset transform to absolute window coordinates
            rootGc.setFill(javafx.scene.paint.Color.LIMEGREEN);
            rootGc.setFont(FPS_FONT);
            rootGc.fillText(fpsString, canvas.getWidth() - 140, 30);
            rootGc.restore();
        }
        if (settings.debugOverlay) {
            debugOverlay.render(canvas.getGraphicsContext2D(), collectDebugStats());
        }
    }

    private DebugOverlay.Stats collectDebugStats() {
        boolean inRun = false;
        long sessionId = -1L;
        long seed = 0L;
        PhysicsSnapshot snap = null;
        if (stateManager.getState(com.ycom.state.StateId.PLAYING)
                instanceof com.ycom.state.PlayingState playing) {
            sessionId = playing.sessionId();
            seed = playing.currentSeed();
            snap = snapshots.latest(sessionId);
            inRun = snap != null;
        }
        return new DebugOverlay.Stats(
                Config.GAME_VERSION, currentFps,
                renderFrames.published(), physicsTicks.published(),
                backlogTicksSkipped,
                inRun, sessionId, seed,
                snap == null ? 0 : snap.renderFrame().currentObjects().size(),
                snap == null ? 0 : snap.particles().size(),
                snap == null ? null : snap.chapterLabel(),
                snap == null ? null : snap.modeLabel());
    }

    @Override
    public void stop() {
        physicsExecutor.shutdownNow();
        super.stop();
    }

    public GameStateManager getStateManager() {
        return stateManager;
    }

    private void updatePhysics() {
        long start = System.nanoTime();
        // Ticks that begin much sooner than one period after the previous one
        // are the executor catching up after a stall.
        boolean backlogTick = lastTickStartNanos != 0 && start - lastTickStartNanos < fixedNanos / 2;
        lastTickStartNanos = start;
        if (backlogTick) {
            consecutiveBacklogTicks++;
            if (consecutiveBacklogTicks > MAX_CONSECUTIVE_BACKLOG_TICKS) {
                backlogTicksSkipped++;
                return;
            }
        } else {
            consecutiveBacklogTicks = 0;
        }
        try {
            inputSystem.update();
            stateManager.update(fixedDt);
            if (stateManager.getState(com.ycom.state.StateId.PLAYING)
                    instanceof com.ycom.state.PlayingState playing) {
                if (playing.isPhysicsUpdating()) {
                    snapshots.publish(playing.sessionId(), playing.createPhysicsSnapshot());
                }
            }
        } catch (Throwable t) {
            GameLog.error("Physics tick failed", t);
        } finally {
            long duration = System.nanoTime() - start;
            physicsTicks.record(duration);
            if (duration > fixedNanos && start - lastOverrunLogNanos >= 5_000_000_000L) {
                lastOverrunLogNanos = start;
                GameLog.warn("Physics tick overrun: %.2f ms (budget %.2f ms), %d overruns so far",
                        duration / 1_000_000.0, fixedNanos / 1_000_000.0,
                        physicsTicks.overBudgetCount());
            }
            if (start - lastPhysicsSummaryNanos >= 1_000_000_000L) {
                lastPhysicsSummaryNanos = start;
                physicsTicks.summarize();
            }
        }
    }

    private GraphicsContext getGraphicsContext() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        gc.setImageSmoothing(false);

        double scaleX = canvas.getWidth() / Config.LOGICAL_WIDTH;
        double scaleY = canvas.getHeight() / Config.LOGICAL_HEIGHT;
        double renderScale = Math.min(scaleX, scaleY);

        double offsetX = (canvas.getWidth() - Config.LOGICAL_WIDTH * renderScale) / 2.0;
        double offsetY = (canvas.getHeight() - Config.LOGICAL_HEIGHT * renderScale) / 2.0;

        gc.setTransform(1, 0, 0, 1, 0, 0);
        gc.setFill(javafx.scene.paint.Color.BLACK);
        gc.fillRect(0, 0, canvas.getWidth(), canvas.getHeight());

        gc.save();
        gc.translate(offsetX, offsetY);
        gc.scale(renderScale, renderScale);

        gc.beginPath();
        gc.rect(0, 0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        gc.clip();
        return gc;
    }
}
