package com.ycom.render;

import com.ycom.core.FrameMetrics;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Developer diagnostics panel drawn in the top-left corner of the window in
 * absolute pixel coordinates (outside the letterboxed logical viewport, so it
 * never collides with game UI or the FPS counter in the top-right). Purely
 * presentational: the game loop assembles an immutable {@link Stats} value on
 * the JavaFX thread and this class only draws it.
 */
public final class DebugOverlay {

    /** One frame's worth of diagnostics, assembled by the game loop. */
    public record Stats(
            String version,
            double fps,
            FrameMetrics.Summary renderFrames,
            FrameMetrics.Summary physicsTicks,
            long backlogTicksSkipped,
            boolean inRun,
            long sessionId,
            long seed,
            int objectCount,
            int particleCount,
            String chapterLabel,
            String modeLabel) {
    }

    private static final Font FONT = Font.font("Monospaced", FontWeight.BOLD, 16);
    private static final double LINE_HEIGHT = 22.0;
    private static final double PADDING = 12.0;
    private static final double PANEL_W = 620.0;

    public void render(GraphicsContext gc, Stats stats) {
        String[] lines = buildLines(stats);
        double height = PADDING * 2.0 + lines.length * LINE_HEIGHT;

        gc.save();
        gc.setTransform(1, 0, 0, 1, 0, 0);
        gc.setFill(Color.rgb(0, 0, 0, 0.70));
        gc.fillRect(8, 8, PANEL_W, height);
        gc.setFill(Color.LIMEGREEN);
        gc.setFont(FONT);
        gc.setTextAlign(TextAlignment.LEFT);
        for (int i = 0; i < lines.length; i++) {
            gc.fillText(lines[i], 8 + PADDING, 8 + PADDING + (i + 1) * LINE_HEIGHT - 6);
        }
        gc.restore();
    }

    private static String[] buildLines(Stats s) {
        FrameMetrics.Summary render = s.renderFrames();
        FrameMetrics.Summary physics = s.physicsTicks();
        String runLine = s.inRun()
                ? String.format("局次 %d   种子 %d", s.sessionId(), s.seed())
                : "局次 -   种子 -";
        String worldLine = s.inRun()
                ? String.format("对象 %d   粒子 %d", s.objectCount(), s.particleCount())
                : "对象 -   粒子 -";
        String chapterLine = s.inRun()
                ? String.format("模式 %s   阶段 %s", dash(s.modeLabel()), dash(s.chapterLabel()))
                : "模式 -   阶段 -";
        return new String[] {
                "YCOM " + s.version() + " 调试面板",
                String.format("帧率 %.1f", s.fps()),
                String.format("渲染耗时毫秒 P50 %.2f  P95 %.2f  P99 %.2f",
                        render.p50Millis(), render.p95Millis(), render.p99Millis()),
                String.format("慢渲染帧 %d", render.overBudgetCount()),
                String.format("物理帧耗时毫秒 P50 %.2f  P95 %.2f  P99 %.2f",
                        physics.p50Millis(), physics.p95Millis(), physics.p99Millis()),
                String.format("物理帧超时 %d   跳过积压帧 %d",
                        physics.overBudgetCount(), s.backlogTicksSkipped()),
                runLine,
                worldLine,
                chapterLine,
        };
    }

    private static String dash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
