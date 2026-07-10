package com.ycom.state;

import com.ycom.settings.GameAction;
import com.ycom.settings.GameSettings;
import com.ycom.settings.KeyBindings;
import com.ycom.settings.SettingsService;
import com.ycom.system.InputSystem;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * Canvas-drawn settings screen. Left column: volume/scale steppers and
 * feature toggles. Right column: key bindings with press-to-rebind capture
 * and duplicate detection. Every change goes through
 * {@link SettingsService#update} so it is applied and persisted immediately.
 */
public class SettingsState implements GameState {

    private static final double PANEL_X = 100, PANEL_Y = 60, PANEL_W = 1720, PANEL_H = 780;
    private static final double LABEL_X = 150;
    private static final double MINUS_X = 620, PLUS_X = 810, VALUE_CX = 745;
    private static final double TOGGLE_X = 620;
    private static final double ACTION_LABEL_X = 1050;
    private static final double PRIMARY_X = 1330, SECONDARY_X = 1560, KEY_BTN_W = 210;
    private static final double BTN_H = 48;

    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;

    private double time = 0.0;
    private GameAction captureAction;
    private int captureSlot;
    private String message = "";
    private double messageTimer = 0.0;

    public SettingsState(GameStateManager gsm, Canvas canvas, InputSystem input) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
    }

    @Override
    public void onEnter() {
        captureAction = null;
        message = "";
        messageTimer = 0.0;
    }

    @Override
    public void onExit() {
        captureAction = null;
    }

    @Override
    public void update(double dt) {
        time += dt;
        if (messageTimer > 0) {
            messageTimer -= dt;
        }

        if (captureAction != null) {
            handleCapture();
            return;
        }

        if (!input.isMouseJustClicked()) {
            return;
        }
        double mx = input.getMouseX();
        double my = input.getMouseY();
        GameSettings s = SettingsService.get();

        if (minusBtn(rowY(0)).contains(mx, my)) {
            SettingsService.update(x -> x.withMasterVolume(round1(x.masterVolume - 0.1)));
        } else if (plusBtn(rowY(0)).contains(mx, my)) {
            SettingsService.update(x -> x.withMasterVolume(round1(x.masterVolume + 0.1)));
        } else if (minusBtn(rowY(1)).contains(mx, my)) {
            SettingsService.update(x -> x.withBgmVolume(round1(x.bgmVolume - 0.1)));
        } else if (plusBtn(rowY(1)).contains(mx, my)) {
            SettingsService.update(x -> x.withBgmVolume(round1(x.bgmVolume + 0.1)));
        } else if (minusBtn(rowY(2)).contains(mx, my)) {
            SettingsService.update(x -> x.withSfxVolume(round1(x.sfxVolume - 0.1)));
        } else if (plusBtn(rowY(2)).contains(mx, my)) {
            SettingsService.update(x -> x.withSfxVolume(round1(x.sfxVolume + 0.1)));
        } else if (minusBtn(rowY(3)).contains(mx, my)) {
            SettingsService.update(x -> x.withUiScale(round1(x.uiScale - 0.1)));
        } else if (plusBtn(rowY(3)).contains(mx, my)) {
            SettingsService.update(x -> x.withUiScale(round1(x.uiScale + 0.1)));
        } else if (toggleBtn(rowY(4), s.showFps).contains(mx, my)) {
            SettingsService.update(x -> x.withShowFps(!x.showFps));
        } else if (toggleBtn(rowY(5), s.fullscreen).contains(mx, my)) {
            SettingsService.update(x -> x.withFullscreen(!x.fullscreen));
        } else if (toggleBtn(rowY(6), s.screenShake).contains(mx, my)) {
            SettingsService.update(x -> x.withScreenShake(!x.screenShake));
        } else if (toggleBtn(rowY(7), s.colorBlindAssist).contains(mx, my)) {
            SettingsService.update(x -> x.withColorBlindAssist(!x.colorBlindAssist));
        } else if (toggleBtn(rowY(8), s.debugOverlay).contains(mx, my)) {
            SettingsService.update(x -> x.withDebugOverlay(!x.debugOverlay));
        } else if (restartTutorialBtn().contains(mx, my)) {
            SettingsService.update(x -> x.withTutorialCompleted(false));
            showMessage("教程会在下一局开始时播放");
        } else if (backBtn().contains(mx, my)) {
            gsm.setState(StateId.MENU);
        } else {
            GameAction[] actions = GameAction.values();
            for (int i = 0; i < actions.length; i++) {
                if (keyBtn(i, 0, s.keyBindings).contains(mx, my)) {
                    captureAction = actions[i];
                    captureSlot = 0;
                    return;
                }
                if (keyBtn(i, 1, s.keyBindings).contains(mx, my)) {
                    captureAction = actions[i];
                    captureSlot = 1;
                    return;
                }
            }
        }
    }

    private void handleCapture() {
        KeyCode key = input.pollFirstJustPressed();
        if (key == null) {
            return;
        }
        if (key == KeyCode.ESCAPE) {
            captureAction = null;
            return;
        }
        KeyBindings current = SettingsService.get().keyBindings;
        KeyBindings next = current.withBinding(captureAction, captureSlot, key);
        if (next == null) {
            GameAction owner = current.ownerOf(key);
            String ownerName = owner != null ? owner.label : "其他动作";
            showMessage(keyName(key) + " 已被“" + ownerName + "”使用");
            return;
        }
        SettingsService.update(x -> x.withKeyBindings(next));
        captureAction = null;
    }

    private void showMessage(String text) {
        message = text;
        messageTimer = 3.0;
    }

    @Override
    public void render() {
        GraphicsContext gc = canvas.getGraphicsContext2D();
        UIUtils.drawBackgroundAndTrack(gc, time);

        // Panel
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(PANEL_X + 8, PANEL_Y + 8, PANEL_W, PANEL_H);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(PANEL_X, PANEL_Y, PANEL_W, PANEL_H);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(5.0);
        gc.strokeRect(PANEL_X, PANEL_Y, PANEL_W, PANEL_H);

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 46));
        gc.fillText("设置", 960, 135);

        GameSettings s = SettingsService.get();

        drawStepperRow(gc, 0, "主音量", percent(s.masterVolume));
        drawStepperRow(gc, 1, "音乐音量", percent(s.bgmVolume));
        drawStepperRow(gc, 2, "音效音量", percent(s.sfxVolume));
        drawStepperRow(gc, 3, "界面缩放", String.format("%.1f", s.uiScale));
        drawToggleRow(gc, 4, "显示帧率", s.showFps);
        drawToggleRow(gc, 5, "全屏", s.fullscreen);
        drawToggleRow(gc, 6, "屏幕震动", s.screenShake);
        drawToggleRow(gc, 7, "色盲辅助", s.colorBlindAssist);
        drawToggleRow(gc, 8, "调试信息面板", s.debugOverlay);

        // Key bindings column
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 28));
        gc.fillText("按键绑定", 1410, 218);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 16));
        gc.fillText("主按键", PRIMARY_X + KEY_BTN_W / 2.0, 252);
        gc.fillText("备用按键", SECONDARY_X + KEY_BTN_W / 2.0, 252);

        GameAction[] actions = GameAction.values();
        for (int i = 0; i < actions.length; i++) {
            double y = actionRowY(i);
            gc.setTextAlign(TextAlignment.LEFT);
            gc.setFill(UIUtils.BORDER);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 22));
            gc.fillText(actions[i].label, ACTION_LABEL_X, y + 33);
            UIUtils.drawNeoButton(gc, input, keyBtn(i, 0, s.keyBindings));
            UIUtils.drawNeoButton(gc, input, keyBtn(i, 1, s.keyBindings));
        }

        UIUtils.drawNeoButton(gc, input, restartTutorialBtn());
        UIUtils.drawNeoButton(gc, input, backBtn());

        if (captureAction == null && messageTimer > 0 && !message.isEmpty()) {
            gc.setTextAlign(TextAlignment.CENTER);
            gc.setFill(UIUtils.RED);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 18));
            gc.fillText(message, 1410, 680);
        }

        if (captureAction != null) {
            drawCaptureOverlay(gc);
        }
        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawCaptureOverlay(GraphicsContext gc) {
        gc.setFill(Color.rgb(0, 0, 0, 0.65));
        gc.fillRect(0, 0, com.ycom.core.Config.LOGICAL_WIDTH, com.ycom.core.Config.LOGICAL_HEIGHT);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.WHITE);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 40));
        String slotName = captureSlot == 0 ? "主按键" : "备用按键";
        gc.fillText("请按键设置：" + captureAction.label + "（" + slotName + "）", 960, 480);
        gc.setFill(UIUtils.YELLOW);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
        gc.fillText("按 Esc 取消", 960, 550);
        if (messageTimer > 0 && !message.isEmpty()) {
            gc.setFill(UIUtils.RED);
            gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 22));
            gc.fillText(message, 960, 620);
        }
    }

    private void drawStepperRow(GraphicsContext gc, int row, String label, String value) {
        double y = rowY(row);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
        gc.fillText(label, LABEL_X, y + 33);
        UIUtils.drawNeoButton(gc, input, minusBtn(y));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
        gc.fillText(value, VALUE_CX, y + 33);
        UIUtils.drawNeoButton(gc, input, plusBtn(y));
    }

    private void drawToggleRow(GraphicsContext gc, int row, String label, boolean on) {
        double y = rowY(row);
        gc.setTextAlign(TextAlignment.LEFT);
        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 24));
        gc.fillText(label, LABEL_X, y + 33);
        UIUtils.drawNeoButton(gc, input, toggleBtn(y, on));
    }

    private static String percent(double v) {
        return Math.round(v * 100) + "%";
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double rowY(int row) {
        return 185 + row * 64;
    }

    private static double actionRowY(int row) {
        return 262 + row * 72;
    }

    // Button definitions
    private UIUtils.NeoBtn minusBtn(double y) {
        return new UIUtils.NeoBtn(MINUS_X, y, 56, BTN_H, UIUtils.WHITE, "-", 26);
    }

    private UIUtils.NeoBtn plusBtn(double y) {
        return new UIUtils.NeoBtn(PLUS_X, y, 56, BTN_H, UIUtils.WHITE, "+", 26);
    }

    private UIUtils.NeoBtn toggleBtn(double y, boolean on) {
        return new UIUtils.NeoBtn(TOGGLE_X, y, 150, BTN_H,
                on ? UIUtils.GREEN : UIUtils.WHITE, on ? "开" : "关", 20);
    }

    private UIUtils.NeoBtn keyBtn(int actionIndex, int slot, KeyBindings kb) {
        GameAction action = GameAction.values()[actionIndex];
        String text = keyName(kb.keysFor(action).get(slot));
        double x = slot == 0 ? PRIMARY_X : SECONDARY_X;
        return new UIUtils.NeoBtn(x, actionRowY(actionIndex), KEY_BTN_W, BTN_H, UIUtils.CYAN, text, 16);
    }

    private String keyName(KeyCode key) {
        if (key == null) return "-";
        return switch (key) {
            case LEFT -> "左方向";
            case RIGHT -> "右方向";
            case UP -> "上方向";
            case DOWN -> "下方向";
            case SPACE -> "空格";
            case ESCAPE -> "Esc";
            case ENTER -> "回车";
            case BACK_SPACE -> "退格";
            case TAB -> "Tab";
            default -> key.getName();
        };
    }

    private UIUtils.NeoBtn restartTutorialBtn() {
        return new UIUtils.NeoBtn(150, 760, 400, 56, UIUtils.YELLOW, "重播教程", 22);
    }

    private UIUtils.NeoBtn backBtn() {
        return new UIUtils.NeoBtn(1420, 760, 350, 56, UIUtils.PINK, "返回菜单", 22);
    }
}
