package com.ycom.render;

import com.ycom.account.Account;
import com.ycom.account.Session;
import com.ycom.core.Config;
import com.ycom.core.GameMode;
import com.ycom.state.UIUtils;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import java.text.DecimalFormat;

public class HudRenderer {
    private static final Font SCORE_FONT = Font.font("Arial Black", FontWeight.BOLD, 30.0);
    private static final Font HUD_FONT = Font.font("Arial Black", FontWeight.BOLD, 22.0);
    private static final Font TIMER_FONT = Font.font("Arial Black", FontWeight.BOLD, 16.0);
    private static final DecimalFormat SPEED_FORMAT = new DecimalFormat("0.00x");
    private static final DecimalFormat TIMER_FORMAT = new DecimalFormat("0.0s");

    private final Color accent;

    public HudRenderer() {
        this(UIUtils.YELLOW);
    }

    public HudRenderer(Color accent) {
        this.accent = accent == null ? UIUtils.YELLOW : accent;
    }

    public void draw(GraphicsContext gc, com.ycom.core.PhysicsSnapshot snap) {
        draw(gc, snap, null);
    }

    public void draw(GraphicsContext gc, com.ycom.core.PhysicsSnapshot snap, String themeLabel) {
        gc.setTextAlign(TextAlignment.LEFT);

        boolean isEndless = snap.mode() == GameMode.ENDLESS;
        int best = 0;
        if (Session.isLoggedIn()) {
            Account acc = Session.current();
            best = isEndless ? acc.getEndlessHighScore() : acc.getHighScore();
        }
        boolean topRunVisible = best > 0;
        int rowCount = 7 + (topRunVisible ? 1 : 0) + (isEndless ? 1 : 0);
        double panelW = isEndless ? 470.0 : 440.0;
        double panelH = 74.0 + (rowCount - 1) * 40.0;
        double startX = 24.0;
        double startY = 24.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(startX + 8, startY + 8, panelW, panelH);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(startX, startY, panelW, panelH);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.strokeRect(startX, startY, panelW, panelH);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(SCORE_FONT);
        double y = startY + 50.0;
        gc.fillText("得分：" + snap.score(), startX + 24.0, y);
        y += 40.0;

        gc.setFont(HUD_FONT);
        if (topRunVisible) {
            int gap = best - snap.score();
            if (gap > 0) {
                gc.setFill(UIUtils.BORDER);
                gc.fillText((isEndless ? "距无尽纪录：" : "距最高分：") + gap, startX + 24.0, y);
            } else {
                gc.setFill(UIUtils.RED);
                gc.fillText((isEndless ? "无尽新纪录！+" : "新纪录！+") + (-gap), startX + 24.0, y);
                gc.setFill(UIUtils.BORDER);
            }
            y += 40.0;
        }

        if (isEndless) {
            int elapsedSec = Math.max(0, (int) Math.floor(snap.elapsedSeconds()));
            gc.fillText(String.format("距离：%d 米   时间：%02d:%02d",
                    (int) snap.playerZ(), elapsedSec / 60, elapsedSec % 60), startX + 24.0, y);
            y += 40.0;
        }

        gc.fillText("金币：" + snap.runCoins() + "（总计：" + snap.coins() + "）", startX + 24.0, y); y += 40.0;
        gc.fillText("速度：" + SPEED_FORMAT.format(snap.worldRate()), startX + 24.0, y); y += 40.0;
        gc.fillText("胶囊：" + snap.revivalCount(), startX + 24.0, y); y += 40.0;
        String stageText = isEndless && snap.endlessTier() > 0
                ? "阶段：" + snap.chapterLabel() + " · 强度 Lv." + snap.endlessTier()
                : "阶段：" + snap.chapterLabel();
        gc.fillText(stageText, startX + 24.0, y); y += 40.0;
        gc.fillText("连贯：" + SPEED_FORMAT.format(snap.flowMultiplier()) + "  " + (int) Math.round(snap.flowMeter() * 100) + "%", startX + 24.0, y); y += 40.0;
        String modeText = isEndless && themeLabel != null && !themeLabel.isBlank()
                ? "模式：" + snap.modeLabel() + " · " + themeLabel
                : "模式：" + snap.modeLabel();
        gc.fillText(modeText, startX + 24.0, y);

        drawMissions(gc, snap.missions());

        double size = 84.0;
        double stride = 104.0;
        double bcx = 32.0;
        double bcy = Config.LOGICAL_HEIGHT - 32.0 - size;

        for (com.ycom.system.effect.PowerUpEffect effect : snap.effects()) {
            String icon = null;
            Color color = UIUtils.WHITE;
            switch(effect.id()) {
                case "magnet": icon = "magnet"; color = UIUtils.PINK; break;
                case "revive": icon = "revival"; color = Color.rgb(255, 200, 50); break;
                case "boost": icon = "sprite"; color = UIUtils.PINK; break;
                case "score_multiplier": icon = "treadmill"; color = accent; break;
            }
            drawBuffTimer(gc, icon, effect.duration(), effect.maxDuration(), color, bcx, bcy, size);
            bcy -= stride;
        }
    }

    private void drawMissions(GraphicsContext gc, java.util.List<com.ycom.system.mission.Mission> missions) {
        if (missions == null || missions.isEmpty()) return;

        double panelW = 560.0;
        double rowH = 34.0;
        double headerH = 44.0;
        double panelH = headerH + missions.size() * rowH + 14.0;
        double x = Config.LOGICAL_WIDTH - panelW - 24.0;
        double y = 24.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, panelW, panelH);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, panelW, panelH);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, panelW, panelH);

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x, y, panelW, headerH);
        gc.setFill(accent);
        gc.setFont(HUD_FONT);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("任务", x + 16.0, y + 30.0);

        Font rowFont = Font.font("Courier New", FontWeight.BOLD, 18.0);
        gc.setFont(rowFont);
        for (int i = 0; i < missions.size(); i++) {
            com.ycom.system.mission.Mission m = missions.get(i);
            double rowY = y + headerH + (i + 1) * rowH - 10.0;
            boolean done = m.isCompleted();
            gc.setFill(done ? UIUtils.GREEN : UIUtils.BORDER);
            gc.setTextAlign(TextAlignment.LEFT);
            gc.fillText((done ? "[完成] " : "[    ] ") + m.description(), x + 16.0, rowY);
            gc.setTextAlign(TextAlignment.RIGHT);
            gc.fillText(m.progressText(), x + panelW - 16.0, rowY);
        }
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawBuffTimer(GraphicsContext gc, String icon, double timer, double max, Color ringColor, double x, double y, double size) {
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, size, size);
        gc.setFill(ringColor);
        gc.fillRect(x, y, size, size);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, size, size);

        if (icon != null) {
            double iconSize = size * 0.66;
            com.ycom.resource.AssetManager.draw(gc, icon, x + (size - iconSize) / 2.0, y + (size - iconSize) / 2.0, iconSize, iconSize);
        }

        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y + size - 14, size, 24);
        gc.strokeRect(x, y + size - 14, size, 24);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(TIMER_FONT);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText(TIMER_FORMAT.format(timer), x + size / 2.0, y + size + 3);
        gc.setTextAlign(TextAlignment.LEFT);
    }
}
