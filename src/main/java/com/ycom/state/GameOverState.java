package com.ycom.state;

import com.ycom.account.PlayerProfile;
import com.ycom.core.Config;
import com.ycom.core.GameMode;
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
    private GameMode mode = GameMode.TARGET_RUN;
    private int distanceMeters = 0;
    private int survivalSeconds = 0;
    private boolean newDistanceRecord = false;
    private boolean newTimeRecord = false;
    private boolean aiDemo = false;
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
            this.mode = result.mode() == null ? GameMode.TARGET_RUN : result.mode();
            this.distanceMeters = result.distanceMeters();
            this.survivalSeconds = result.survivalSeconds();
            this.newDistanceRecord = result.newDistanceRecord();
            this.newTimeRecord = result.newTimeRecord();
            this.aiDemo = result.aiDemo();
            this.missions = result.missions();
            this.missionReward = result.missionReward();
        } else {
            this.newHighScore = false;
            this.mode = GameMode.TARGET_RUN;
            this.distanceMeters = 0;
            this.survivalSeconds = 0;
            this.newDistanceRecord = false;
            this.newTimeRecord = false;
            this.aiDemo = false;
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
        boolean retryKey = input.isKeyJustPressed(KeyCode.R)
                || input.isKeyJustPressed(KeyCode.ENTER);
        boolean retryClick = input.isMouseJustClicked()
                && btnRetry().contains(input.getMouseX(), input.getMouseY());
        if (retryKey || retryClick) {
            restartRun();
            return;
        }
        if (lastReplay() != null) {
            boolean ghostKey = input.isKeyJustPressed(KeyCode.G);
            boolean ghostClick = input.isMouseJustClicked()
                    && btnGhost().contains(input.getMouseX(), input.getMouseY());
            if (ghostKey || ghostClick) {
                raceGhost();
                return;
            }
        }
        boolean keyTrigger = input.isKeyJustPressed(KeyCode.SPACE)
                || input.isKeyJustPressed(KeyCode.Q);
        boolean clickTrigger = input.isMouseJustClicked()
                && btnMenu().contains(input.getMouseX(), input.getMouseY());
        if (keyTrigger || clickTrigger) {
            gsm.setState(StateId.MENU);
        }
    }

    /** The replay of the run just finished, or {@code null} when unavailable. */
    private com.ycom.replay.Replay lastReplay() {
        return gsm.getState(StateId.PLAYING) instanceof PlayingState playing
                ? playing.lastReplay() : null;
    }

    /** Restarts on the same seed racing the just-finished run's ghost. */
    private void raceGhost() {
        com.ycom.replay.Replay replay = lastReplay();
        if (replay != null && gsm.getState(StateId.PLAYING) instanceof PlayingState playing) {
            playing.resetGameAgainstGhost(replay);
            gsm.setState(StateId.PLAYING);
        }
    }

    /** One-click quick restart: same difficulty, straight back into a run. */
    private void restartRun() {
        if (gsm.getState(StateId.PLAYING) instanceof PlayingState playing) {
            playing.resetGame();
            gsm.setState(StateId.PLAYING);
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
        
        UIUtils.drawNeoButton(gc, input, btnRetry());
        if (lastReplay() != null) {
            UIUtils.drawNeoButton(gc, input, btnGhost());
        }
        UIUtils.drawNeoButton(gc, input, btnMenu());

        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawTitle(GraphicsContext gc) {
        String text = aiDemo ? "AI 观战结束" : (isWin ? "胜利！" : "游戏结束");
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 90));
        gc.setTextAlign(TextAlignment.CENTER);
        double cx = Config.LOGICAL_WIDTH * 0.3;
        double cy = 240;
        
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(12.0);
        gc.strokeText(text, cx, cy);
        
        gc.setFill(aiDemo ? UIUtils.CYAN : (isWin ? UIUtils.YELLOW : UIUtils.RED));
        gc.fillText(text, cx, cy);

        if (aiDemo) {
            return;
        }
        if (mode == GameMode.ENDLESS) {
            String banner = newHighScore ? "新的无尽最高分！"
                    : (newDistanceRecord || newTimeRecord ? "刷新无尽纪录！" : null);
            if (banner != null) {
                gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 40));
                gc.setStroke(UIUtils.BORDER);
                gc.setLineWidth(6.0);
                gc.strokeText(banner, cx, cy + 60);
                gc.setFill(UIUtils.YELLOW);
                gc.fillText(banner, cx, cy + 60);
            }
        } else if (newHighScore) {
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 40));
            gc.setStroke(UIUtils.BORDER);
            gc.setLineWidth(6.0);
            gc.strokeText("新的最高分！", cx, cy + 60);
            gc.setFill(UIUtils.YELLOW);
            gc.fillText("新的最高分！", cx, cy + 60);
        }
    }

    private void drawScoreCard(GraphicsContext gc) {
        boolean endless = mode == GameMode.ENDLESS;
        double w = 600, h = endless ? 136 : 120;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = endless ? 342 : 350;

        // Shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, w, h);

        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(UIUtils.BORDER);
        gc.setTextAlign(TextAlignment.CENTER);
        if (endless) {
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 44));
            gc.fillText("得分：" + finalScore, x + w / 2.0, y + 60);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
            gc.fillText(String.format("距离：%d 米   |   存活：%02d:%02d",
                    distanceMeters, survivalSeconds / 60, survivalSeconds % 60),
                    x + w / 2.0, y + 108);
        } else {
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 48));
            gc.fillText("得分：" + finalScore, x + w / 2.0, y + h / 2.0 + 16);
        }
    }

    private void drawStatCards(GraphicsContext gc) {
        boolean guest = !profile.isLoggedIn();
        String coins = guest ? "---" : String.valueOf(profile.coins());
        String caps = guest ? "---" : String.valueOf(profile.capsules());
        boolean endless = mode == GameMode.ENDLESS;
        String best = guest ? "---" : String.valueOf(endless ? profile.endlessHighScore() : profile.highScore());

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
        
        if (aiDemo) {
            gc.fillText("AI 演示局  ·  不计入个人存档与排行榜", x + w / 2.0, y + h / 2.0 + 10);
        } else {
            String bestLabel = endless ? "无尽最佳" : "最高分";
            String stats = String.format("金币：%s   |   胶囊：%s   |   %s：%s", coins, caps, bestLabel, best);
            gc.fillText(stats, x + w / 2.0, y + h / 2.0 + 10);
        }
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
        gc.fillText("本局任务", x + w / 2.0, y + 42);

        for (int i = 0; i < missions.size(); i++) {
            com.ycom.system.mission.Mission m = missions.get(i);
            double rowY = y + headerH + i * rowH;
            boolean done = m.isCompleted();

            gc.setFill(done ? UIUtils.GREEN : UIUtils.BORDER);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
            gc.setTextAlign(TextAlignment.LEFT);
            gc.fillText((done ? "[完成] " : "[    ] ") + m.description(), x + 30, rowY + 34);

            gc.setFont(Font.font("Courier New", FontWeight.BOLD, 22));
            gc.setFill(UIUtils.BORDER);
            gc.fillText("进度：" + m.progressText(), x + 30, rowY + 62);
            gc.setTextAlign(TextAlignment.RIGHT);
            gc.setFill(done ? UIUtils.GREEN : UIUtils.BORDER);
            gc.fillText("奖励：+" + m.rewardCoins() + " 金币", x + w - 30, rowY + 62);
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
        gc.fillText("任务奖励：+" + missionReward + " 金币", x + w / 2.0, footY + 40);
    }

    private UIUtils.NeoBtn btnRetry() {
        double w = 400, h = 80;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 650;
        return new UIUtils.NeoBtn(x, y, w, h, UIUtils.YELLOW, "再跑一次 (R)", 28);
    }

    private UIUtils.NeoBtn btnGhost() {
        double w = 400, h = 80;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 750;
        String label = aiDemo ? "挑战这局 AI 影子 (G)" : "挑战影子 (G)";
        return new UIUtils.NeoBtn(x, y, w, h, UIUtils.CYAN, label, 28);
    }

    private UIUtils.NeoBtn btnMenu() {
        double w = 400, h = 80;
        double x = Config.LOGICAL_WIDTH * 0.3 - w / 2.0;
        double y = 850;
        return new UIUtils.NeoBtn(x, y, w, h, UIUtils.WHITE, "返回菜单", 28);
    }
}
