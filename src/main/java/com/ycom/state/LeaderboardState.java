package com.ycom.state;

import com.ycom.account.Account;
import com.ycom.account.AccountStore;
import com.ycom.account.Session;
import com.ycom.core.Config;
import com.ycom.system.InputSystem;

import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

import java.util.List;

/**
 * Leaderboard screen: the ten best high scores across all registered
 * accounts, refreshed every time the screen is entered. The logged-in
 * player's own row is highlighted. Guests can view the board too.
 */
public class LeaderboardState implements GameState {

    private static final int MAX_ROWS = 10;

    private enum BoardTab {
        ENDLESS,
        TARGET_RUN
    }

    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;

    private double time = 0.0;
    private BoardTab activeTab = BoardTab.ENDLESS;
    private List<Account> topEndless = List.of();
    private List<Account> topTarget = List.of();

    public LeaderboardState(GameStateManager gsm, Canvas canvas, InputSystem input) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
    }

    @Override
    public void onEnter() {
        time = 0.0;
        topEndless = AccountStore.topByEndlessHighScore(MAX_ROWS);
        topTarget = AccountStore.topByHighScore(MAX_ROWS);
    }

    @Override
    public void onExit() {}

    @Override
    public void update(double dt) {
        time += dt;
        if (input.isKeyJustPressed(KeyCode.ESCAPE) || input.isKeyJustPressed(KeyCode.Q)) {
            gsm.setState(StateId.MENU);
            return;
        }
        if (input.isKeyJustPressed(KeyCode.LEFT) || input.isKeyJustPressed(KeyCode.A)) {
            activeTab = BoardTab.ENDLESS;
            return;
        }
        if (input.isKeyJustPressed(KeyCode.RIGHT) || input.isKeyJustPressed(KeyCode.D)) {
            activeTab = BoardTab.TARGET_RUN;
            return;
        }
        if (input.isKeyJustPressed(KeyCode.TAB)) {
            activeTab = activeTab == BoardTab.ENDLESS ? BoardTab.TARGET_RUN : BoardTab.ENDLESS;
            return;
        }
        if (!input.isMouseJustClicked()) return;
        double mx = input.getMouseX();
        double my = input.getMouseY();
        if (btnEndlessTab().contains(mx, my)) {
            activeTab = BoardTab.ENDLESS;
        } else if (btnTargetTab().contains(mx, my)) {
            activeTab = BoardTab.TARGET_RUN;
        } else if (btnBack().contains(mx, my)) {
            gsm.setState(StateId.MENU);
        }
    }

    @Override
    public void render() {
        GraphicsContext gc = canvas.getGraphicsContext2D();

        UIUtils.drawBackgroundAndTrack(gc, time);

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(10.0);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 70.0));
        gc.strokeText("排行榜", Config.LOGICAL_WIDTH / 2.0, 96.0);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("排行榜", Config.LOGICAL_WIDTH / 2.0, 96.0);

        UIUtils.drawNeoButton(gc, input, btnEndlessTab());
        UIUtils.drawNeoButton(gc, input, btnTargetTab());

        drawBoard(gc);

        UIUtils.drawNeoButton(gc, input, btnBack());
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawBoard(GraphicsContext gc) {
        double w = 1160.0;
        double x = (Config.LOGICAL_WIDTH - w) / 2.0;
        double y = 200.0;
        double headerH = 62.0;
        double rowH = 56.0;
        double h = headerH + MAX_ROWS * rowH + 18.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 8, y + 8, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(x, y, w, h);

        boolean endless = activeTab == BoardTab.ENDLESS;
        List<Account> rows = endless ? topEndless : topTarget;

        double rankX = x + 65.0;
        double nameX = x + 165.0;
        double scoreX = endless ? x + w - 410.0 : x + w - 60.0;
        double distX = x + w - 230.0;
        double timeX = x + w - 55.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x, y, w, headerH);
        gc.setFill(UIUtils.YELLOW);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 25));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText("排名", rankX, y + 42);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("玩家", nameX, y + 42);
        gc.setTextAlign(TextAlignment.RIGHT);
        gc.fillText("最高分", scoreX, y + 42);
        if (endless) {
            gc.fillText("最远距离", distX, y + 42);
            gc.fillText("最长存活", timeX, y + 42);
        }

        if (rows.isEmpty()) {
            gc.setFill(UIUtils.BORDER);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
            gc.setTextAlign(TextAlignment.CENTER);
            String emptyMsg = endless
                    ? "暂无无尽成绩，快来挑战极限吧！"
                    : "暂无成绩，快来创造第一条记录！";
            gc.fillText(emptyMsg, x + w / 2.0, y + headerH + 120.0);
            return;
        }

        String me = Session.isGuest() ? null : Session.current().getUsername();
        Font rowFont = Font.font("Courier New", FontWeight.BOLD, 24);
        for (int i = 0; i < rows.size(); i++) {
            Account acc = rows.get(i);
            double rowY = y + headerH + i * rowH;
            boolean isMe = acc.getUsername().equals(me);

            if (isMe) {
                gc.setFill(UIUtils.YELLOW);
                gc.fillRect(x + 5, rowY + 4, w - 10, rowH - 8);
            }

            gc.setFill(UIUtils.BORDER);
            gc.setFont(rowFont);
            gc.setTextAlign(TextAlignment.CENTER);
            gc.fillText(String.valueOf(i + 1), rankX, rowY + 38);
            gc.setTextAlign(TextAlignment.LEFT);
            gc.fillText(acc.getUsername() + (isMe ? "  （你）" : ""), nameX, rowY + 38);
            gc.setTextAlign(TextAlignment.RIGHT);
            if (endless) {
                gc.fillText(String.valueOf(acc.getEndlessHighScore()), scoreX, rowY + 38);
                gc.fillText(acc.getEndlessBestDistance() + " 米", distX, rowY + 38);
                int sec = acc.getEndlessBestTimeSeconds();
                gc.fillText(String.format("%02d:%02d", sec / 60, sec % 60), timeX, rowY + 38);
            } else {
                gc.fillText(String.valueOf(acc.getHighScore()), scoreX, rowY + 38);
            }
        }
    }

    private UIUtils.NeoBtn btnEndlessTab() {
        double w = 260.0, gap = 24.0;
        double x = (Config.LOGICAL_WIDTH - (w * 2 + gap)) / 2.0;
        return new UIUtils.NeoBtn(x, 132.0, w, 52.0,
                activeTab == BoardTab.ENDLESS ? UIUtils.YELLOW : UIUtils.WHITE, "无尽榜", 24);
    }

    private UIUtils.NeoBtn btnTargetTab() {
        double w = 260.0, gap = 24.0;
        double x = (Config.LOGICAL_WIDTH - (w * 2 + gap)) / 2.0 + w + gap;
        return new UIUtils.NeoBtn(x, 132.0, w, 52.0,
                activeTab == BoardTab.TARGET_RUN ? UIUtils.YELLOW : UIUtils.WHITE, "目标赛榜", 24);
    }

    private UIUtils.NeoBtn btnBack() {
        return new UIUtils.NeoBtn(80.0, 880.0, 240.0, 72.0, UIUtils.WHITE, "返回", 30);
    }
}
