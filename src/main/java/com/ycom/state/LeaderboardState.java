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

    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;

    private double time = 0.0;
    private List<Account> top = List.of();

    public LeaderboardState(GameStateManager gsm, Canvas canvas, InputSystem input) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
    }

    @Override
    public void onEnter() {
        time = 0.0;
        top = AccountStore.topByHighScore(MAX_ROWS);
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
        if (!input.isMouseJustClicked()) return;
        if (btnBack().contains(input.getMouseX(), input.getMouseY())) {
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
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 76.0));
        gc.strokeText("LEADERBOARD", Config.LOGICAL_WIDTH / 2.0, 110.0);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("LEADERBOARD", Config.LOGICAL_WIDTH / 2.0, 110.0);

        drawBoard(gc);

        UIUtils.drawNeoButton(gc, input, btnBack());
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawBoard(GraphicsContext gc) {
        double w = 980.0;
        double x = (Config.LOGICAL_WIDTH - w) / 2.0;
        double y = 170.0;
        double headerH = 66.0;
        double rowH = 60.0;
        double h = headerH + MAX_ROWS * rowH + 20.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 8, y + 8, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(x, y, w, h);

        double rankX = x + 60.0;
        double nameX = x + 180.0;
        double scoreX = x + w - 60.0;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x, y, w, headerH);
        gc.setFill(UIUtils.YELLOW);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 26));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText("RANK", rankX, y + 44);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.fillText("RUNNER", nameX, y + 44);
        gc.setTextAlign(TextAlignment.RIGHT);
        gc.fillText("HIGH SCORE", scoreX, y + 44);

        if (top.isEmpty()) {
            gc.setFill(UIUtils.BORDER);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
            gc.setTextAlign(TextAlignment.CENTER);
            gc.fillText("NO SCORES YET - BE THE FIRST TO RUN!",
                    x + w / 2.0, y + headerH + 120.0);
            return;
        }

        String me = Session.isGuest() ? null : Session.current().getUsername();
        Font rowFont = Font.font("Courier New", FontWeight.BOLD, 26);
        for (int i = 0; i < top.size(); i++) {
            Account acc = top.get(i);
            double rowY = y + headerH + i * rowH;
            boolean isMe = acc.getUsername().equals(me);

            if (isMe) {
                gc.setFill(UIUtils.YELLOW);
                gc.fillRect(x + 5, rowY + 4, w - 10, rowH - 8);
            }

            gc.setFill(UIUtils.BORDER);
            gc.setFont(rowFont);
            gc.setTextAlign(TextAlignment.CENTER);
            gc.fillText(String.valueOf(i + 1), rankX, rowY + 40);
            gc.setTextAlign(TextAlignment.LEFT);
            gc.fillText(acc.getUsername() + (isMe ? "  (YOU)" : ""), nameX, rowY + 40);
            gc.setTextAlign(TextAlignment.RIGHT);
            gc.fillText(String.valueOf(acc.getHighScore()), scoreX, rowY + 40);
        }
    }

    private UIUtils.NeoBtn btnBack() {
        return new UIUtils.NeoBtn(80.0, 880.0, 240.0, 72.0, UIUtils.WHITE, "BACK", 30);
    }
}
