package com.ycom.state;

import com.ycom.account.Account;
import com.ycom.account.Session;
import com.ycom.core.Config;
import com.ycom.core.DailyChallengeStore;
import com.ycom.core.DailySeed;
import com.ycom.resource.AudioManager;
import com.ycom.system.InputSystem;
import com.ycom.theme.TrackTheme;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;
import javafx.scene.text.Text;

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;

public class MainMenuState implements GameState {
    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;

    private double time = 0.0;
    private com.ycom.core.GameMode selectedMode = com.ycom.core.GameMode.ENDLESS;
    private DailySeed.Challenge displayedChallenge;

    /** Map swatch strip: one square per {@link TrackTheme}, aligned with the theme button. */
    private static final double SWATCH_Y = 300.0;
    private static final double SWATCH_W = 36.0;
    private static final double SWATCH_H = 28.0;
    private static final double SWATCH_GAP = 4.0;
    /** Right margin so the strip never runs off the canvas, however many maps exist. */
    private static final double SWATCH_MARGIN_RIGHT = 40.0;

    public MainMenuState(GameStateManager gsm, Canvas canvas, InputSystem input) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
    }

    @Override
    public void onEnter() {
        AudioManager.stopBGM();
        time = 0.0;
    }

    @Override
    public void onExit() {}

    @Override
    public void update(double dt) {
        time += dt;

        double mx = input.getMouseX();
        double my = input.getMouseY();
        boolean clicked = input.isMouseJustClicked();

        if (clicked) {
            int swatch = selectedMode == com.ycom.core.GameMode.DAILY ? -1 : swatchAt(mx, my);
            if (swatch >= 0) {
                TrackTheme picked = TrackTheme.values()[swatch];
                com.ycom.settings.SettingsService.update(s -> s.withSelectedTheme(picked.name()));
            } else if (btnMode().contains(mx, my)) selectedMode = selectedMode.next();
            else if (selectedMode != com.ycom.core.GameMode.DAILY && btnTheme(null).contains(mx, my)) {
                com.ycom.theme.TrackTheme next = com.ycom.theme.TrackTheme
                        .fromId(com.ycom.settings.SettingsService.get().selectedTheme).next();
                com.ycom.settings.SettingsService.update(s -> s.withSelectedTheme(next.name()));
            }
            else if (btnEasy().contains(mx, my)) startGame(Config.Difficulty.EASY);
            else if (btnMedium().contains(mx, my)) startGame(Config.Difficulty.MEDIUM);
            else if (btnHard().contains(mx, my)) startGame(Config.Difficulty.HARD);
            else if (btnWatchAi().contains(mx, my)) startAiDemo();
            else if (btnRaceAiGhost().contains(mx, my)) startRaceAiGhost();
            else if (Session.isLoggedIn() && btnShop().contains(mx, my)) gsm.setState(StateId.SHOP);
            else if (btnInstruction().contains(mx, my)) gsm.setState(StateId.INSTRUCTION);
            else if (btnLeaderboard().contains(mx, my)) gsm.setState(StateId.LEADERBOARD);
            else if (btnSettings().contains(mx, my)) gsm.setState(StateId.SETTINGS);
            else if (btnIdentity().contains(mx, my)) {
                if (!Session.isGuest()) Session.logout();
                gsm.setState(StateId.LOGIN);
            }
        }
    }

    /** Total width of the swatch strip, derived from the map count. */
    private double swatchStripWidth() {
        int n = TrackTheme.values().length;
        return n * SWATCH_W + Math.max(0, n - 1) * SWATCH_GAP;
    }

    /** Left edge of the strip, right-aligned so it grows leftwards as maps are added. */
    private double swatchX0() {
        return Config.LOGICAL_WIDTH - SWATCH_MARGIN_RIGHT - swatchStripWidth();
    }

    private double swatchX(int index) {
        return swatchX0() + index * (SWATCH_W + SWATCH_GAP);
    }

    /** Index of the map swatch under the pointer, or {@code -1}. */
    private int swatchAt(double mx, double my) {
        if (my < SWATCH_Y || my > SWATCH_Y + SWATCH_H) {
            return -1;
        }
        for (int i = 0; i < TrackTheme.values().length; i++) {
            double x = swatchX(i);
            if (mx >= x && mx <= x + SWATCH_W) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Draws one palette square per map so any map is one click away. In Daily
     * mode the strip is dimmed and locked to the day's map.
     */
    private void drawThemeSwatches(GraphicsContext gc, boolean locked) {
        TrackTheme current = locked
                ? TrackTheme.dailyTheme(displayedChallenge == null ? 0L : displayedChallenge.seed())
                : TrackTheme.fromId(com.ycom.settings.SettingsService.get().selectedTheme);
        double mx = input.getMouseX();
        double my = input.getMouseY();

        gc.setTextAlign(TextAlignment.RIGHT);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 16));
        gc.fillText("地图", swatchX0() - 12.0, SWATCH_Y + SWATCH_H - 8.0);
        gc.setTextAlign(TextAlignment.LEFT);

        TrackTheme[] all = TrackTheme.values();
        for (int i = 0; i < all.length; i++) {
            double x = swatchX(i);
            boolean active = all[i] == current;
            boolean hover = !locked && mx >= x && mx <= x + SWATCH_W
                    && my >= SWATCH_Y && my <= SWATCH_Y + SWATCH_H;
            gc.setGlobalAlpha(locked && !active ? 0.45 : 1.0);
            gc.setFill(all[i].definition().hudAccent());
            gc.fillRect(x, SWATCH_Y, SWATCH_W, SWATCH_H);
            if (hover) {
                gc.setFill(UIUtils.WHITE);
                gc.setGlobalAlpha(0.28);
                gc.fillRect(x, SWATCH_Y, SWATCH_W, SWATCH_H);
                gc.setGlobalAlpha(1.0);
            }
            gc.setStroke(UIUtils.BORDER);
            gc.setLineWidth(active ? 5.0 : 2.5);
            gc.strokeRect(x, SWATCH_Y, SWATCH_W, SWATCH_H);
            if (active) {
                gc.setStroke(UIUtils.WHITE);
                gc.setLineWidth(2.0);
                gc.strokeRect(x + 4.0, SWATCH_Y + 4.0, SWATCH_W - 8.0, SWATCH_H - 8.0);
            }
            gc.setGlobalAlpha(1.0);
        }
    }

    private void startGame(Config.Difficulty diff) {
        GameState state = gsm.getState(StateId.PLAYING);
        if (state instanceof PlayingState playingState) {
            playingState.resetGame(diff, selectedMode);
        }
        gsm.setState(StateId.PLAYING);
    }

    private void startAiDemo() {
        GameState state = gsm.getState(StateId.PLAYING);
        if (state instanceof PlayingState playingState) {
            playingState.startAiDemo(Config.Difficulty.MEDIUM);
        }
        gsm.setState(StateId.PLAYING);
    }

    private void startRaceAiGhost() {
        GameState state = gsm.getState(StateId.PLAYING);
        if (state instanceof PlayingState playingState) {
            playingState.startRaceAiGhost(Config.Difficulty.MEDIUM, selectedMode);
        }
        gsm.setState(StateId.PLAYING);
    }

    @Override
    public void render() {
        GraphicsContext gc = canvas.getGraphicsContext2D();

        UIUtils.drawBackgroundAndTrack(gc, time);
        drawTitle(gc);

        ZonedDateTime dailyNow = selectedMode == com.ycom.core.GameMode.DAILY
                ? ZonedDateTime.now(ZoneOffset.UTC) : null;
        if (dailyNow != null && (displayedChallenge == null || !dailyNow.toLocalDate().equals(displayedChallenge.date()))) {
            displayedChallenge = DailySeed.challengeFor(dailyNow.toLocalDate());
        }

        // 4. Buttons
        UIUtils.drawNeoButton(gc, input, btnMode());
        UIUtils.drawNeoButton(gc, input, btnTheme(dailyNow == null ? null : displayedChallenge));
        drawThemeSwatches(gc, dailyNow != null);
        UIUtils.drawNeoButton(gc, input, btnEasy());
        UIUtils.drawNeoButton(gc, input, btnMedium());
        UIUtils.drawNeoButton(gc, input, btnHard());
        UIUtils.drawNeoButton(gc, input, btnWatchAi());
        UIUtils.drawNeoButton(gc, input, btnRaceAiGhost());
        
        UIUtils.drawNeoButton(gc, input, btnInstruction());
        UIUtils.drawNeoButton(gc, input, btnLeaderboard());
        if (Session.isLoggedIn()) {
            UIUtils.drawNeoButton(gc, input, btnShop());
        }
        UIUtils.drawNeoButton(gc, input, btnIdentity());
        UIUtils.drawNeoButton(gc, input, btnSettings());

        drawUserInfo(gc);
        if (dailyNow != null) {
            drawDailyInfo(gc, dailyNow, displayedChallenge);
        } else if (selectedMode == com.ycom.core.GameMode.ENDLESS) {
            drawEndlessInfo(gc);
        }

        gc.setTextAlign(TextAlignment.LEFT);
    }

    /** Endless mode card: highlights no-finish-line rule and personal endless bests. */
    private void drawEndlessInfo(GraphicsContext gc) {
        double w = 640, h = 210;
        double x = Config.LOGICAL_WIDTH - w - 40;
        double y = 430;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 8, y + 8, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(x, y, w, h);

        double cx = x + w / 2.0;
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 28));
        gc.fillText("无尽模式  ·  不设终点", cx, y + 50);

        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 22));
        gc.fillText("每 800 米切换新地图 · 障碍与速度持续升级", cx, y + 98);

        String bestLine;
        if (Session.isGuest()) {
            bestLine = "登录后可保存无尽纪录并冲击无尽榜";
        } else {
            Account acc = Session.current();
            if (acc.getEndlessHighScore() > 0) {
                int sec = acc.getEndlessBestTimeSeconds();
                bestLine = String.format("最佳：%d 分  |  %d 米  |  %02d:%02d",
                        acc.getEndlessHighScore(), acc.getEndlessBestDistance(), sec / 60, sec % 60);
            } else {
                bestLine = "还没有无尽模式记录，开始你的第一局吧";
            }
        }
        gc.fillText(bestLine, cx, y + 148);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, 18));
        gc.fillText("成绩独立计入无尽榜（可在右上角切换其他模式）", cx, y + 186);
    }

    /** Today's challenge card: UTC date, time until reset, and today's personal best. */
    private void drawDailyInfo(GraphicsContext gc, ZonedDateTime now, DailySeed.Challenge challenge) {
        var today = challenge.date();
        long minutesLeft = Duration.between(now, today.plusDays(1).atStartOfDay(ZoneOffset.UTC)).toMinutes();
        DailyChallengeStore.Entry best = DailyChallengeStore.shared().bestFor(challenge);

        double w = 640, h = 210;
        double x = Config.LOGICAL_WIDTH - w - 40;
        double y = 430;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 8, y + 8, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(x, y, w, h);

        double cx = x + w / 2.0;
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 28));
        gc.fillText("每日挑战  " + today + "  (UTC)", cx, y + 50);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
        gc.fillText(String.format("%02d 小时 %02d 分后重置", minutesLeft / 60, minutesLeft % 60), cx, y + 98);
        String pb = best == null
                ? "今天还没有挑战记录"
                : "今日最佳：" + best.score() + " 分  |  " + best.distance() + " 米";
        gc.fillText(pb, cx, y + 142);
        gc.setFont(Font.font("Arial", FontWeight.BOLD, 18));
        gc.fillText("所有玩家使用同一赛道，不影响普通最高分", cx, y + 184);
    }

    private void drawTitle(GraphicsContext gc) {
        // The title "YOU CAN'T OUTRUN ME!" is now built into the background image,
        // so we just draw the subtitle here on the left, centered above the buttons.
        double cx = 290;
        double cy = 450;

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.strokeText("选择难度", cx, cy);
        gc.setFill(UIUtils.WHITE);
        gc.fillText("选择难度", cx, cy);
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawUserInfo(GraphicsContext gc) {
        if (Session.isGuest()) return;
        Account acc = Session.current();
        
        String info = String.format("%s | 金币：%d | 胶囊：%d", acc.getUsername(), acc.getCoins(), acc.getCapsules());
        Font font = Font.font("Courier New", FontWeight.BOLD, 18);
        
        Text textHelper = new Text(info);
        textHelper.setFont(font);
        double textW = textHelper.getLayoutBounds().getWidth();
        
        double w = textW + 24; // 12px padding on each side
        double h = 48;
        double x = Config.LOGICAL_WIDTH - w - 15;
        double y = 15;

        // Shadow
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 4, y + 4, w, h);

        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(font);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText(info, x + 12, y + 30);
    }

    // Button definitions
    private UIUtils.NeoBtn btnMode() {
        return new UIUtils.NeoBtn(90, 355, 400, 60, UIUtils.PINK, "模式：" + selectedMode.label, 24);
    }
    /** Cycles the selected visual theme; Daily mode shows the fixed theme of the day instead. */
    private UIUtils.NeoBtn btnTheme(DailySeed.Challenge challenge) {
        String text = challenge != null
                ? "今日主题：" + com.ycom.theme.TrackTheme.dailyTheme(challenge.seed()).label()
                : "主题：" + com.ycom.theme.TrackTheme.fromId(
                        com.ycom.settings.SettingsService.get().selectedTheme).label();
        return new UIUtils.NeoBtn(Config.LOGICAL_WIDTH - 440, 355, 400, 60, UIUtils.WHITE, text, 18);
    }
    private UIUtils.NeoBtn btnEasy() { return new UIUtils.NeoBtn(90, 500, 400, 75, UIUtils.CYAN, "简单", 32); }
    private UIUtils.NeoBtn btnMedium() { return new UIUtils.NeoBtn(90, 590, 400, 75, UIUtils.YELLOW, "普通", 32); }
    private UIUtils.NeoBtn btnHard() { return new UIUtils.NeoBtn(90, 680, 400, 75, UIUtils.RED, "困难", 32); }
    
    private UIUtils.NeoBtn btnInstruction() { 
        return new UIUtils.NeoBtn(90, 780, 240, 60, UIUtils.WHITE, "玩法说明", 22);
    }
    
    private UIUtils.NeoBtn btnLeaderboard() {
        return new UIUtils.NeoBtn(90, 855, 400, 60, UIUtils.GREEN, "排行榜", 22);
    }

    private UIUtils.NeoBtn btnShop() {
        return new UIUtils.NeoBtn(350, 780, 140, 60, UIUtils.WHITE, "商店", 22); 
    }
    
    private UIUtils.NeoBtn btnIdentity() {
        String text = Session.isGuest() ? "登录" : "退出";
        return new UIUtils.NeoBtn(15, 0, 144, 48, UIUtils.PINK, text, 18);
    }

    private UIUtils.NeoBtn btnSettings() {
        return new UIUtils.NeoBtn(15, 58, 144, 48, UIUtils.CYAN, "设置", 18);
    }

    private UIUtils.NeoBtn btnWatchAi() {
        return new UIUtils.NeoBtn(Config.LOGICAL_WIDTH - 680, 665, 310, 68, UIUtils.CYAN, "AI 观战", 24);
    }

    private UIUtils.NeoBtn btnRaceAiGhost() {
        return new UIUtils.NeoBtn(Config.LOGICAL_WIDTH - 350, 665, 310, 68, UIUtils.YELLOW, "挑战 AI 影子", 24);
    }
}
