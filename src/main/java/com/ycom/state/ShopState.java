package com.ycom.state;

import com.ycom.account.PlayerProfile;
import com.ycom.account.PlayerSkin;
import com.ycom.core.Config;
import com.ycom.resource.AssetManager;
import com.ycom.resource.AudioManager;
import com.ycom.system.InputSystem;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.input.KeyCode;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

public class ShopState implements GameState {
    public static final int CAPSULE_PRICE = 300;
    public static final int HEAD_START_PRICE = 150;

    private final GameStateManager gsm;
    private final Canvas canvas;
    private final InputSystem input;
    private final PlayerProfile profile;
    private String flashMessage = "";
    private double flashTimer = 0.0;
    private double time = 0.0;
    private int skinIndex = 0;

    public ShopState(GameStateManager gsm, Canvas canvas, InputSystem input, PlayerProfile profile) {
        this.gsm = gsm;
        this.canvas = canvas;
        this.input = input;
        this.profile = profile;
    }

    @Override
    public void onEnter() {
        flashMessage = "";
        flashTimer = 0.0;
        time = 0.0;
        skinIndex = profile.selectedSkin().ordinal();
    }

    @Override public void onExit() {}

    @Override
    public void update(double dt) {
        time += dt;
        if (flashTimer > 0.0) flashTimer = Math.max(0.0, flashTimer - dt);

        if (input.isKeyJustPressed(KeyCode.ESCAPE) || input.isKeyJustPressed(KeyCode.Q)) {
            gsm.setState(StateId.MENU);
            return;
        }
        if (!input.isMouseJustClicked()) return;

        if (btnBack().contains(input.getMouseX(), input.getMouseY())) {
            gsm.setState(StateId.MENU);
            return;
        }
        if (btnBuyCapsule().contains(input.getMouseX(), input.getMouseY())) {
            tryBuyCapsule();
            return;
        }
        if (btnSkinPrev().contains(input.getMouseX(), input.getMouseY())) {
            skinIndex = (skinIndex + PlayerSkin.values().length - 1) % PlayerSkin.values().length;
            return;
        }
        if (btnSkinNext().contains(input.getMouseX(), input.getMouseY())) {
            skinIndex = (skinIndex + 1) % PlayerSkin.values().length;
            return;
        }
        if (btnSkinAction().contains(input.getMouseX(), input.getMouseY())) {
            trySkinAction();
            return;
        }
        if (btnBuyHeadStart().contains(input.getMouseX(), input.getMouseY())) {
            tryBuyHeadStart();
        }
    }

    private void tryBuyCapsule() {
        if (!profile.isLoggedIn()) {
            flash("请先登录");
            return;
        }
        if (!profile.buyCapsule(CAPSULE_PRICE)) {
            flash("金币不足");
            return;
        }
        AudioManager.playSfx("coin");
        flash("复活胶囊已购买");
    }

    private void trySkinAction() {
        PlayerSkin skin = PlayerSkin.values()[skinIndex];
        if (!profile.isLoggedIn()) {
            flash("请先登录");
            return;
        }
        if (profile.ownsSkin(skin)) {
            if (profile.selectedSkin() == skin) {
                flash("正在使用");
            } else if (profile.selectSkin(skin)) {
                AudioManager.playSfx("coin");
                flash("皮肤已装备");
            }
            return;
        }
        if (profile.buySkin(skin)) {
            AudioManager.playSfx("coin");
            flash("皮肤已购买");
        } else {
            flash("金币不足");
        }
    }

    private void tryBuyHeadStart() {
        if (!profile.isLoggedIn()) {
            flash("请先登录");
            return;
        }
        if (!profile.buyHeadStart(HEAD_START_PRICE)) {
            flash("金币不足");
            return;
        }
        AudioManager.playSfx("coin");
        flash("开局冲刺已购买");
    }

    private void flash(String msg) {
        flashMessage = msg;
        flashTimer = 2.0;
    }

    @Override
    public void render() {
        GraphicsContext gc = canvas.getGraphicsContext2D();

        UIUtils.drawBackgroundAndTrack(gc, time);

        gc.setTextAlign(TextAlignment.CENTER);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(10.0);
        gc.setFont(Font.font("Arial Black", FontWeight.EXTRA_BOLD, 76.0));
        gc.strokeText("商店", Config.LOGICAL_WIDTH / 2.0, 110.0);
        gc.setFill(UIUtils.YELLOW);
        gc.fillText("商店", Config.LOGICAL_WIDTH / 2.0, 110.0);

        drawWalletBar(gc);

        double w = 540, h = 360, gap = 40;
        double startX = (Config.LOGICAL_WIDTH - (3 * w + 2 * gap)) / 2.0;
        double startY = 395;
        
        drawCapsuleCard(gc, startX, startY);
        drawSkinsCard(gc, startX + w + gap, startY);
        drawBoostsCard(gc, startX + 2 * (w + gap), startY);

        UIUtils.drawNeoButton(gc, input, btnBack());
        drawFlash(gc);

        gc.setTextAlign(TextAlignment.LEFT);
    }

    private void drawWalletBar(GraphicsContext gc) {
        String text;
        if (!profile.isLoggedIn()) {
            text = "游客模式（登录后可购买）";
        } else {
            text = "金币：" + profile.coins() + "    胶囊：" + profile.capsules()
                    + "    开局冲刺：" + profile.headStarts();
        }

        double w = 1100, h = 68;
        double x = (Config.LOGICAL_WIDTH - w) / 2.0;
        double y = 150;

        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 6, y + 6, w, h);
        gc.setFill(UIUtils.WHITE);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(4.0);
        gc.strokeRect(x, y, w, h);

        gc.setFill(UIUtils.BORDER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 30.0));
        gc.setTextAlign(TextAlignment.CENTER);
        gc.fillText(text, Config.LOGICAL_WIDTH / 2.0, y + 46.0);
    }

    private void drawCapsuleCard(GraphicsContext gc, double x, double y) {
        drawNeoPanel(gc, x, y, 540, 360, UIUtils.YELLOW);

        String icon = AssetManager.revivalIcon();
        if (icon != null) {
            com.ycom.resource.AssetManager.draw(gc, icon, x + 200, y + 40, 140, 140);
        }

        gc.setFill(UIUtils.BORDER);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 34.0));
        gc.fillText("复活胶囊", x + 270, y + 210);

        gc.setFont(Font.font("Arial Black", FontWeight.NORMAL, 22.0));
        gc.fillText("价格：" + CAPSULE_PRICE + " 金币", x + 270, y + 250);

        UIUtils.drawNeoButton(gc, input, btnBuyCapsule());
    }

    private void drawSkinsCard(GraphicsContext gc, double x, double y) {
        drawNeoPanel(gc, x, y, 540, 360, UIUtils.CYAN);

        PlayerSkin skin = PlayerSkin.values()[skinIndex];
        drawSkinPreview(gc, skin, x + 200, y + 30, 140, 150);

        gc.setFill(UIUtils.BORDER);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 34.0));
        gc.fillText("皮肤：" + skin.displayName(), x + 270, y + 210);

        gc.setFont(Font.font("Arial Black", FontWeight.NORMAL, 22.0));
        String status;
        if (profile.selectedSkin() == skin) {
            status = "使用中";
        } else if (profile.ownsSkin(skin)) {
            status = "已拥有";
        } else {
            status = "价格：" + skin.price() + " 金币";
        }
        gc.fillText(status, x + 270, y + 250);

        UIUtils.drawNeoButton(gc, input, btnSkinPrev());
        UIUtils.drawNeoButton(gc, input, btnSkinNext());
        UIUtils.drawNeoButton(gc, input, btnSkinAction());
    }

    private void drawSkinPreview(GraphicsContext gc, PlayerSkin skin, double x, double y, double w, double h) {
        if (skin == PlayerSkin.CLASSIC) {
            int frame = (int) (time * 12.0) % Math.max(1, AssetManager.frameCount("run"));
            AssetManager.drawSpriteFrame(gc, "run", frame, x, y, w, h);
        } else {
            int frame = (int) (time * 8.0) % 2 + 1;
            AssetManager.draw(gc, AssetManager.runnerFrame(skin.id(), frame), x, y, w, h);
        }
    }

    private void drawBoostsCard(GraphicsContext gc, double x, double y) {
        drawNeoPanel(gc, x, y, 540, 360, UIUtils.PINK);

        com.ycom.resource.AssetManager.draw(gc, AssetManager.spriteIcon(), x + 200, y + 40, 140, 140);

        gc.setFill(UIUtils.BORDER);
        gc.setTextAlign(TextAlignment.CENTER);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 34.0));
        gc.fillText("开局冲刺", x + 270, y + 210);

        gc.setFont(Font.font("Arial Black", FontWeight.NORMAL, 22.0));
        gc.fillText("价格：" + HEAD_START_PRICE + " 金币（开局加速）", x + 270, y + 250);

        UIUtils.drawNeoButton(gc, input, btnBuyHeadStart());
    }

    private void drawNeoPanel(GraphicsContext gc, double x, double y, double w, double h, Color c) {
        gc.setFill(UIUtils.BORDER);
        gc.fillRect(x + 10, y + 10, w, h);
        gc.setFill(c);
        gc.fillRect(x, y, w, h);
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.strokeRect(x, y, w, h);
    }

    private void drawFlash(GraphicsContext gc) {
        if (flashTimer <= 0.0 || flashMessage.isEmpty()) return;
        gc.setGlobalAlpha(Math.min(1.0, flashTimer));
        
        gc.setStroke(UIUtils.BORDER);
        gc.setLineWidth(6.0);
        gc.setFont(Font.font("Arial Black", FontWeight.BOLD, 46.0));
        gc.strokeText(flashMessage, Config.LOGICAL_WIDTH / 2.0, 720);
        
        gc.setFill(UIUtils.RED);
        gc.fillText(flashMessage, Config.LOGICAL_WIDTH / 2.0, 720);
        gc.setGlobalAlpha(1.0);
    }

    private UIUtils.NeoBtn btnBuyCapsule() {
        double w = 540, h = 360, gap = 40;
        double startX = (Config.LOGICAL_WIDTH - (3 * w + 2 * gap)) / 2.0;
        return new UIUtils.NeoBtn(startX + (w - 240) / 2.0, 395 + h - 80 - 15, 240, 70, UIUtils.WHITE, "购买", 24);
    }

    private double skinsCardX() {
        double w = 540, gap = 40;
        return (Config.LOGICAL_WIDTH - (3 * w + 2 * gap)) / 2.0 + w + gap;
    }

    private UIUtils.NeoBtn btnSkinPrev() {
        return new UIUtils.NeoBtn(skinsCardX() + 30, 395 + 75, 60, 70, UIUtils.WHITE, "<", 28);
    }

    private UIUtils.NeoBtn btnSkinNext() {
        return new UIUtils.NeoBtn(skinsCardX() + 540 - 90, 395 + 75, 60, 70, UIUtils.WHITE, ">", 28);
    }

    private UIUtils.NeoBtn btnSkinAction() {
        PlayerSkin skin = PlayerSkin.values()[skinIndex];
        String label;
        if (profile.selectedSkin() == skin) {
            label = "使用中";
        } else if (profile.ownsSkin(skin)) {
            label = "选择";
        } else {
            label = "购买";
        }
        return new UIUtils.NeoBtn(skinsCardX() + (540 - 240) / 2.0, 395 + 360 - 80 - 15, 240, 70, UIUtils.WHITE, label, 24);
    }

    private UIUtils.NeoBtn btnBuyHeadStart() {
        double x = skinsCardX() + 540 + 40;
        return new UIUtils.NeoBtn(x + (540 - 240) / 2.0, 395 + 360 - 80 - 15, 240, 70, UIUtils.WHITE, "购买", 24);
    }

    private UIUtils.NeoBtn btnBack() {
        return new UIUtils.NeoBtn(80.0, 880.0, 240.0, 72.0, UIUtils.WHITE, "返回", 30);
    }
}
