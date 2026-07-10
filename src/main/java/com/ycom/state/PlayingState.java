package com.ycom.state;

import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import com.ycom.account.PlayerProfile;
import com.ycom.core.Config;
import com.ycom.core.TimeManager;
import com.ycom.system.GameSession;
import com.ycom.system.InputSystem;
import com.ycom.system.RenderSystem;
import com.ycom.resource.AudioManager;

/**
 * The in-run state. Simulation logic lives in {@link GameSession}; this class
 * keeps only presentation concerns: rendering, the death animation, the
 * revival prompt UI, and handing the finished run to {@link PlayerProfile}.
 */
public class PlayingState implements GameState {
    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;
    private final PlayerProfile profile;

    private volatile javafx.scene.Cursor currentCursor = javafx.scene.Cursor.DEFAULT;

    private GameSession session;
    private RenderSystem renderSystem;
    private Config.Difficulty currentDifficulty = Config.DEFAULT_DIFFICULTY;
    private boolean awaitingRevival = false;
    private boolean settled = false;
    private GameResult pendingResult = null;

    // 死亡升天动画
    private static final double DEATH_DURATION = 3.5;
    private boolean dyingAnimation = false;
    private double deathTimer = 0.0;
    private boolean isWin = false;

    public PlayingState(GameStateManager gsm, Canvas canvas, InputSystem input, PlayerProfile profile) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
        this.profile = profile;
    }

    public void resetGame() {
        resetGame(currentDifficulty);
    }

    public void resetGame(Config.Difficulty difficulty) {
        currentDifficulty = difficulty == null ? Config.DEFAULT_DIFFICULTY : difficulty;
        renderSystem = new RenderSystem(canvas, profile.selectedSkin());
        boolean headStart = profile.tryConsumeHeadStart();
        session = new GameSession(currentDifficulty, profile.coins(), profile.capsules(), headStart, this::onPlayerDied);
        awaitingRevival = false;
        settled = false;
        pendingResult = null;
        dyingAnimation = false;
        deathTimer = 0.0;
    }

    @Override
    public void onEnter() {
        if (session == null) {
            resetGame();
        }
        AudioManager.setBgmRate(TimeManager.getAudioRate());
        AudioManager.playBGM();
    }

    @Override
    public void onExit() {
    }

    @Override
    public void update(double dt) {
        if (dyingAnimation) {
            deathTimer += dt;
            if (deathTimer >= DEATH_DURATION) {
                dyingAnimation = false;
                gsm.setState(StateId.GAMEOVER, pendingResult);
            }
            return;
        }
        if (awaitingRevival) {
            handleRevivalPrompt();
            return;
        }
        if (input.isKeyJustPressed(KeyCode.P) || input.isKeyJustPressed(KeyCode.ESCAPE)) {
            AudioManager.pauseBGM();
            gsm.setState(StateId.PAUSED);
            return;
        }

        session.update(dt, input);
        AudioManager.setBgmRate(TimeManager.getAudioRate());

        if (session.isWinReached() && !dyingAnimation && !awaitingRevival) {
            finishRun(true);
        }
    }

    private void onPlayerDied() {
        if (session.canOfferRevive()) {
            awaitingRevival = true;
            AudioManager.pauseBGM();
            return;
        }
        finishRun(false);
    }

    private void finishRun(boolean win) {
        PlayerProfile.RunSettlement settlement = settleOnce();
        pendingResult = new GameResult(session.score(), win, settlement.newHighScore(),
                session.missions(), session.missionRewardCoins());
        isWin = win;
        AudioManager.stopBGM();
        AudioManager.playSfx(win ? "win" : "ascension");
        dyingAnimation = true;
        deathTimer = 0.0;
    }

    /**
     * Commits the current run's balances and score to the account exactly
     * once. Called on pause-quit and application shutdown so a run abandoned
     * mid-way still keeps its coins.
     */
    public void abandonRun() {
        if (session == null || settled) {
            return;
        }
        settleOnce();
    }

    private PlayerProfile.RunSettlement settleOnce() {
        if (settled) {
            return new PlayerProfile.RunSettlement(false);
        }
        settled = true;
        // Mission rewards are paid on top of the wallet at settlement time.
        return profile.settleRun(session.score(),
                session.coins() + session.missionRewardCoins(),
                session.capsules());
    }

    @Override
    public void render() {
        com.ycom.core.PhysicsSnapshot snap = com.ycom.app.GameLoop.snapshotRef.get();
        if (snap == null) return;
        if (renderSystem != null && session != null) {
            renderSystem.render(snap, session.particles());
        }

        Scene scene = canvas.getScene();
        if (scene != null && scene.getCursor() != currentCursor) {
            scene.setCursor(currentCursor);
        }

        if (dyingAnimation) {
            drawDeathAnimation();
        }
        if (awaitingRevival) {
            drawRevivalPrompt();
        }
    }

    private void drawDeathAnimation() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        double t = Math.min(1.0, deathTimer / DEATH_DURATION);
        double W = Config.LOGICAL_WIDTH;
        double H = Config.LOGICAL_HEIGHT;

        // 渐暗的红黑背景
        gc.setGlobalAlpha(Math.min(0.82, t * 1.6));
        gc.setFill(Color.rgb(20, 0, 6));
        gc.fillRect(0, 0, W, H);
        gc.setGlobalAlpha(1.0);

        // 升天的张雪峰老师：从下往上飘 + 旋转 + 后段淡出
        String img = "ascension";
        if (img != null) {
            double ease = 1.0 - Math.pow(1.0 - t, 2.0);
            double cx = W / 2.0;
            double cy = (0.72 - 0.52 * ease) * H;
            double imgScale = 1.0 - 0.25 * t;
            double drawH = H * 0.55 * imgScale;
            com.ycom.resource.TextureRegion reg = com.ycom.resource.AssetManager.getRegion(img);
            double drawW = drawH * (reg != null ? reg.sw() / reg.sh() : 1.0);
            double angle = t * 150.0;
            double alpha = t < 0.65 ? 1.0 : Math.max(0.0, 1.0 - (t - 0.65) / 0.35);

            // 升天光晕
            gc.setGlobalAlpha(alpha * 0.45);
            gc.setFill(Color.rgb(255, 244, 200));
            double halo = drawH * (0.62 + 0.12 * Math.sin(t * Math.PI * 4.0));
            gc.fillOval(cx - halo, cy - halo, halo * 2.0, halo * 2.0);

            // 旋转绘制角色
            gc.setGlobalAlpha(alpha);
            gc.save();
            gc.translate(cx, cy);
            gc.rotate(angle);
            com.ycom.resource.AssetManager.draw(gc, img, -drawW / 2.0, -drawH / 2.0, drawW, drawH);
            gc.restore();
            gc.setGlobalAlpha(1.0);
        }

        // 大字标语（横屏一行）
        double textAlpha = Math.max(0.0, Math.min(1.0, (t - 0.3) / 0.4));
        gc.setGlobalAlpha(textAlpha);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, 120));
        gc.setLineWidth(8.0);
        gc.setStroke(Color.rgb(110, 0, 0));
        gc.setFill(Color.rgb(255, 215, 0));
        String text = isWin ? "YOU WIN!" : "YOU CAN'T OUTRUN ME!";
        gc.strokeText(text, W / 2.0, H * 0.22);
        gc.fillText(text, W / 2.0, H * 0.22);
        gc.setGlobalAlpha(1.0);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void handleRevivalPrompt() {
        boolean capsuleAvail = session.canCapsuleRevive();
        boolean coinAvail = session.canCoinRevive();

        double mx = input.getMouseX();
        double my = input.getMouseY();
        boolean overCapsule = capsuleAvail && capsuleButton().contains(mx, my);
        boolean overCoin = coinAvail && coinButton().contains(mx, my);
        boolean overQuit = quitButton().contains(mx, my);
        currentCursor = (overCapsule || overCoin || overQuit) ? javafx.scene.Cursor.HAND : javafx.scene.Cursor.DEFAULT;

        if (input.isKeyJustPressed(KeyCode.Y) && capsuleAvail) {
            handleUseCapsuleRevive();
            return;
        }
        if (input.isKeyJustPressed(KeyCode.C)) {
            handleCoinRevive();
            return;
        }
        if (input.isKeyJustPressed(KeyCode.N) || input.isKeyJustPressed(KeyCode.ESCAPE)) {
            handleQuitToMenu();
            return;
        }
        if (input.isMouseJustClicked()) {
            if (overCapsule) { handleUseCapsuleRevive(); return; }
            if (overCoin) { handleCoinRevive(); return; }
            if (overQuit) { handleQuitToMenu(); }
        }
    }

    private void handleUseCapsuleRevive() {
        if (session.reviveWithCapsule()) {
            resetReviveCursor();
            awaitingRevival = false;
        }
    }

    private void handleCoinRevive() {
        if (session.reviveWithCoins()) {
            resetReviveCursor();
            awaitingRevival = false;
        }
    }

    private void handleQuitToMenu() {
        resetReviveCursor();
        awaitingRevival = false;
        finishRun(false);
    }

    private void resetReviveCursor() {
        currentCursor = javafx.scene.Cursor.DEFAULT;
    }

    private static final double REVIVE_PANEL_W = 760.0;
    private static final double REVIVE_PANEL_H = 820.0;
    private static final double REVIVE_BTN_W = 660.0;
    private static final double REVIVE_BTN_H = 108.0;
    private static final double REVIVE_BTN_GAP = 18.0;
    private static final double REVIVE_BTN_FIRST_Y_OFFSET = 340.0;

    private double revivePanelX() { return (Config.LOGICAL_WIDTH - REVIVE_PANEL_W) / 2.0; }
    private double revivePanelY() { return (Config.LOGICAL_HEIGHT - REVIVE_PANEL_H) / 2.0; }

    private ButtonRect capsuleButton() { return reviveButtonRect(0); }
    private ButtonRect coinButton() { return reviveButtonRect(1); }
    private ButtonRect quitButton() { return reviveButtonRect(2); }

    private ButtonRect reviveButtonRect(int idx) {
        double x = (Config.LOGICAL_WIDTH - REVIVE_BTN_W) / 2.0;
        double y = revivePanelY() + REVIVE_BTN_FIRST_Y_OFFSET + idx * (REVIVE_BTN_H + REVIVE_BTN_GAP);
        return new ButtonRect(x, y, REVIVE_BTN_W, REVIVE_BTN_H);
    }

    private void drawRevivalPrompt() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        // solid overlay pattern instead of blurry shadow? Let's use a flat slightly transparent color,
        // but no gradients.
        gc.setFill(Color.rgb(0, 0, 0, 0.75));
        gc.fillRect(0, 0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);

        drawRevivePanel(gc);
        drawReviveTitle(gc);
        drawHudCards(gc);

        boolean capsuleAvail = session.canCapsuleRevive();
        int cost = session.coinReviveCost();
        boolean coinAvail = session.canCoinRevive();
        int capsuleCount = session.capsules();

        drawCapsuleButton(gc, capsuleAvail, capsuleCount);
        drawCoinButton(gc, coinAvail, cost);
        drawQuitButton(gc);

        drawReviveFooter(gc);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    // ---------- panel ----------
    private void drawRevivePanel(GraphicsContext gc) {
        double x = revivePanelX();
        double y = revivePanelY();

        // Solid black shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 10, y + 10, REVIVE_PANEL_W, REVIVE_PANEL_H);

        // Solid panel fill
        gc.setFill(UIUtils.CYAN);
        gc.fillRect(x, y, REVIVE_PANEL_W, REVIVE_PANEL_H);

        // Thick black border
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.strokeRect(x, y, REVIVE_PANEL_W, REVIVE_PANEL_H);
    }

    // ---------- title ----------
    private void drawReviveTitle(GraphicsContext gc) {
        double cx = Config.LOGICAL_WIDTH / 2.0;
        double y = revivePanelY() + 80.0;

        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 48));
        gc.setTextAlign(TextAlignment.CENTER);

        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(8.0);
        gc.strokeText("CONTINUE?", cx, y);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("CONTINUE?", cx, y);
    }

    // ---------- HUD cards ----------
    private void drawHudCards(GraphicsContext gc) {
        double y = revivePanelY() + 220;
        double cardW = 320, cardH = 90, gap = 24;
        double totalW = cardW * 2 + gap;
        double startX = (Config.LOGICAL_WIDTH - totalW) / 2.0;

        drawHudCard(gc, startX, y, cardW, cardH, "Score",
                String.valueOf(session.score()), Color.web("#5DB4FF"), null, true);
        drawHudCard(gc, startX + cardW + gap, y, cardW, cardH, "Coins",
                String.valueOf(session.coins()), Color.web("#FFC73B"),
                "coin", false);
    }

    private void drawHudCard(GraphicsContext gc, double x, double y, double w, double h,
                             String label, String value, Color valueColor,
                             String icon, boolean trophyFallback) {
        gc.setFill(Color.rgb(20, 32, 60, 0.65));
        gc.fillRoundRect(x, y, w, h, 16, 16);
        gc.setStroke(Color.rgb(160, 200, 255, 0.45));
        gc.setLineWidth(1.6);
        gc.strokeRoundRect(x, y, w, h, 16, 16);

        double iconSize = 56;
        double iconX = x + 16;
        double iconY = y + (h - iconSize) / 2.0;
        if (icon != null) {
            com.ycom.resource.AssetManager.draw(gc, icon, iconX, iconY, iconSize, iconSize);
        } else if (trophyFallback) {
            drawTrophyIcon(gc, iconX, iconY, iconSize, valueColor);
        }

        gc.setFill(Color.rgb(210, 222, 245, 0.88));
        gc.setFont(Font.font("Arial", FontWeight.NORMAL, 20));
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText(label, x + 88, y + 36);

        gc.setFill(valueColor);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 36));
        gc.fillText(value, x + 88, y + 76);
    }

    private void drawTrophyIcon(GraphicsContext gc, double x, double y, double size, Color tint) {
        gc.setFill(tint);
        gc.fillRoundRect(x + size * 0.25, y + size * 0.10, size * 0.50, size * 0.45, 8, 8);
        gc.setStroke(tint);
        gc.setLineWidth(3.0);
        gc.strokeArc(x + size * 0.05, y + size * 0.18, size * 0.30, size * 0.30,
                60, 180, javafx.scene.shape.ArcType.OPEN);
        gc.strokeArc(x + size * 0.65, y + size * 0.18, size * 0.30, size * 0.30,
                -60, -180, javafx.scene.shape.ArcType.OPEN);
        gc.fillRect(x + size * 0.42, y + size * 0.55, size * 0.16, size * 0.20);
        gc.fillRoundRect(x + size * 0.20, y + size * 0.75, size * 0.60, size * 0.15, 4, 4);
        gc.setFill(Color.WHITE);
        gc.fillOval(x + size * 0.42, y + size * 0.22, size * 0.16, size * 0.16);
    }

    // ---------- buttons ----------
    private void drawCapsuleButton(GraphicsContext gc, boolean avail, int count) {
        ButtonRect r = capsuleButton();
        String text = avail ? "USE CAPSULE (" + count + ")" : "NO CAPSULES";
        Color bg = avail ? UIUtils.PINK : Color.GRAY;
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x, r.y, r.w, r.h, bg, text, 28));
    }

    private void drawCoinButton(GraphicsContext gc, boolean avail, int cost) {
        ButtonRect r = coinButton();
        String text = "USE COINS";
        if (cost != Integer.MAX_VALUE) {
            text += " (" + cost + ")";
            if (!avail) text += " - NEED MORE";
        } else {
            text = "COIN REVIVE MAXED";
        }
        Color bg = avail ? UIUtils.YELLOW : Color.GRAY;
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x, r.y, r.w, r.h, bg, text, 28));
    }

    private void drawQuitButton(GraphicsContext gc) {
        ButtonRect r = quitButton();
        UIUtils.drawNeoButton(gc, input, new UIUtils.NeoBtn(r.x, r.y, r.w, r.h, UIUtils.WHITE, "GIVE UP", 28));
    }

    // ---------- footer ----------
    private void drawReviveFooter(GraphicsContext gc) {
        double y = revivePanelY() + REVIVE_PANEL_H - 32;
        double cx = Config.LOGICAL_WIDTH / 2.0;
        String text = "TIP: COLLECT COINS TO RUN FURTHER!";
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 20));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeText(text, cx, y);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText(text, cx, y);
    }

    private record ButtonRect(double x, double y, double w, double h) {
        boolean contains(double px, double py) {
            return px >= x && px <= x + w && py >= y && py <= y + h;
        }
    }

    public boolean isPhysicsUpdating() {
        return !dyingAnimation && !awaitingRevival;
    }

    public com.ycom.core.PhysicsSnapshot createPhysicsSnapshot() {
        if (session == null) return null;
        return session.snapshot(dyingAnimation, awaitingRevival, deathTimer);
    }
}
