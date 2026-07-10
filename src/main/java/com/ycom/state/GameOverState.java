package com.ycom.state;

import com.ycom.account.PlayerProfile;
import com.ycom.core.Config;
import com.ycom.system.InputSystem;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

public class GameOverState implements GameState {
    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;
    private final PlayerProfile profile;
    private int finalScore = 0;
    private boolean isWin = false;
    private boolean newHighScore = false;
    private java.util.List<com.ycom.system.mission.Mission> missions = java.util.List.of();
    private int missionReward = 0;
    private double time = 0.0;

    public GameOverState(GameStateManager gsm, Canvas canvas, InputSystem input, PlayerProfile profile) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
        this.profile = profile;
    }

    @Override
    public void onEnter(Object payload) {
        time = 0.0;
        if (payload instanceof GameResult result) {
            this.finalScore = result.finalScore();
            this.isWin = result.isWin();
            this.newHighScore = result.newHighScore();
            this.missions = result.missions();
            this.missionReward = result.missionReward();
        } else {
            this.newHighScore = false;
            this.missions = java.util.List.of();
            this.missionReward = 0;
        }
    }

    @Override
    public void onEnter() {
        onEnter(null);
    }

    @Override
    public void onExit() {}

    @Override
    public void update(double dt) {
        time += dt;
        boolean keyTrigger = input.isKeyJustPressed(KeyCode.SPACE)
                || input.isKeyJustPressed(KeyCode.ENTER)
                || input.isKeyJustPressed(KeyCode.Q);
        boolean clickTrigger = input.isMouseJustClicked()
                && btnMenu().contains(input.getMouseX(), input.getMouseY());
        if (keyTrigger || clickTrigger) {
            gsm.setState(StateId.MENU);
        }
    }

    @Override
    public void render() {
        GraphicsContext gc = canvas.getGraphicsContext2D();

        String bg = com.ycom.resource.AssetManager.gameOverBg();
        if (com.ycom.resource.AssetManager.exists(bg)) {
            com.ycom.resource.AssetManager.draw(gc, bg, 0, 0, Config.LOGICAL_WIDTH, Config.LOGICAL_HEIGHT);
        } else {
            UIUtils.drawBackgroundAndTrack(gc, time);
        }
        
        drawTitle(gc);
        drawScoreCard(gc);
        drawStatCards(gc);
        drawMissionCard(gc);
        
        UIUtils.drawNeoButton(gc, input, btnMenu());
        
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawTitle(GraphicsContext gc) {
        String text = isWin ? "YOU WIN!" : "GAME OVER";
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 90));
        gc.setTextAlign(TextAlignment.CENTER);
        double cx = Config.LOGICAL_WIDTH * 0.3;
        double cy = 240;
        
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(12.0);
        gc.strokeText(text, cx, cy);
        
        gc.setFill(isWin ? UIUtils.YELLOW : UIUtils.RED);
        gc.fillText(text, cx, cy);

        if (newHighScore) {
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 40));
            gc.setStroke(UIUtils.BORDER);
            gc.setLineWidth(6.0);
            gc.strokeText("NEW HIGH SCORE!", cx, cy + 60);
            gc.setFill(UIUtils.YELLOW);
            gc.fillText("NEW HIGH SCORE!", cx, cy + 60);
        }
    }

    private void drawScoreCard(GraphicsContext gc) {
        double w = 600, h = 120;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 350;

        // Shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, w, h);

        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 48));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText("SCORE: " + finalScore, x + w / 2.0, y + h / 2.0 + 16);
    }

    private void drawStatCards(GraphicsContext gc) {
        boolean guest = !profile.isLoggedIn();
        String coins = guest ? "---" : String.valueOf(profile.coins());
        String caps = guest ? "---" : String.valueOf(profile.capsules());
        String best = guest ? "---" : String.valueOf(profile.highScore());

        double w = 860, h = 80;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 510;

        // Shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 4, y + 4, w, h);

        gc.setFill(UIUtils.CYAN);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 30));
        gc.setTextAlign(TextAlignment.CENTER);
        
        String stats = String.format("COINS: %s   |   CAPSULES: %s   |   BEST: %s", coins, caps, best);
        gc.fillText(stats, x + w / 2.0, y + h / 2.0 + 10);
    }

    private void drawMissionCard(GraphicsContext gc) {
        if (missions.isEmpty()) return;

        double w = 620;
        double headerH = 64, rowH = 78, footerH = 60;
        double h = headerH + missions.size() * rowH + footerH;
        double x = Config.LOGICAL_WIDTH * 0.75 - w / 2.0;
        double y = 300;

        // Shadow + panel
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        // Header
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x, y, w, headerH);
        gc.setFill(UIUtils.YELLOW);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText("RUN MISSIONS", x + w / 2.0, y + 42);

        for (int i = 0; i < missions.size(); i++) {
            com.ycom.system.mission.Mission m = missions.get(i);
            double rowY = y + headerH + i * rowH;
            boolean done = m.isCompleted();

            gc.setFill(done ? UIUtils.GREEN : UIUtils.BORDER);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
            gc.setTextAlign(TextAlignment.LEFT);
            gc.fillText((done ? "[DONE] " : "[    ] ") + m.description(), x + 30, rowY + 34);

            gc.setFont(Font.font("Courier New", FontWeight.BOLD, 22));
            gc.setFill(UIUtils.BORDER);
            gc.fillText("PROGRESS: " + m.progressText(), x + 30, rowY + 62);
            gc.setTextAlign(TextAlignment.RIGHT);
            gc.setFill(done ? UIUtils.GREEN : UIUtils.BORDER);
            gc.fillText("REWARD: +" + m.rewardCoins() + " COINS", x + w - 30, rowY + 62);
        }

        // Footer: total reward
        double footY = y + headerH + missions.size() * rowH;
        gc.setFill(UIUtils.YELLOW);
        gc.fillRect(x, footY, w, footerH);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(3.0);
        gc.strokeRect(x, footY, w, footerH);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 26));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText("MISSION REWARD EARNED: +" + missionReward + " COINS", x + w / 2.0, footY + 40);
    }

    private UIUtils.NeoBtn btnMenu() {
        double w = 400, h = 80;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 650;
        return new UIUtils.NeoBtn(x, y, w, h, UIUtils.YELLOW, "BACK TO MENU", 28);
    }
}
