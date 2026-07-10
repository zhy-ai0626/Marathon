package com.ycom.system;

import com.ycom.core.Config;
import com.ycom.settings.GameAction;
import com.ycom.settings.InputBuffer;
import com.ycom.settings.KeyBindings;
import com.ycom.settings.SettingsService;
import javafx.scene.Scene;
import javafx.scene.input.KeyCode;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class InputSystem implements ActionInput {
    private final Set<KeyCode> activeKeys = new HashSet<>();
    private final Set<KeyCode> justPressed = new HashSet<>();
    private final Set<KeyCode> previousKeys = new HashSet<>();
    // Jump/slide presses are buffered a few ticks so a slightly-early press
    // (e.g. just before landing) still registers.
    private final Map<GameAction, InputBuffer> actionBuffers = new EnumMap<>(GameAction.class);
    private final Scene scene;
    private boolean pendingMouseClick;
    private boolean mouseJustClicked;
    private double mouseX;
    private double mouseY;

    public InputSystem(Scene scene) {
        this.scene = scene;
        actionBuffers.put(GameAction.JUMP, new InputBuffer());
        actionBuffers.put(GameAction.SLIDE, new InputBuffer());
        scene.setOnKeyPressed(e -> {
            synchronized (this) {
                activeKeys.add(e.getCode());
            }
        });
        scene.setOnKeyReleased(e -> {
            synchronized (this) {
                activeKeys.remove(e.getCode());
            }
        });
        scene.setOnMouseMoved(e -> updateMousePosition(e.getSceneX(), e.getSceneY()));
        scene.setOnMouseDragged(e -> updateMousePosition(e.getSceneX(), e.getSceneY()));



        scene.setOnMouseClicked(e -> {
            updateMousePosition(e.getSceneX(), e.getSceneY());
            synchronized (this) {
                pendingMouseClick = mouseX >= 0.0 && mouseX <= Config.LOGICAL_WIDTH
                        && mouseY >= 0.0 && mouseY <= Config.LOGICAL_HEIGHT;
            }
        });
    }

    public synchronized void update() {
        justPressed.clear();
        mouseJustClicked = pendingMouseClick;
        pendingMouseClick = false;
        for (KeyCode k : activeKeys) {
            if (!previousKeys.contains(k)) {
                justPressed.add(k);
            }
        }
        previousKeys.clear();
        previousKeys.addAll(activeKeys);

        KeyBindings kb = SettingsService.get().keyBindings;
        for (Map.Entry<GameAction, InputBuffer> e : actionBuffers.entrySet()) {
            e.getValue().tick(anyJustPressed(kb.keysFor(e.getKey())));
        }
    }

    private boolean anyJustPressed(List<KeyCode> keys) {
        for (KeyCode k : keys) {
            if (justPressed.contains(k)) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean isActionPressed(GameAction action) {
        for (KeyCode k : SettingsService.get().keyBindings.keysFor(action)) {
            if (activeKeys.contains(k)) {
                return true;
            }
        }
        return false;
    }

    public synchronized boolean isActionJustPressed(GameAction action) {
        return anyJustPressed(SettingsService.get().keyBindings.keysFor(action));
    }

    /**
     * Consumes a buffered press of {@code action} (JUMP/SLIDE keep a
     * {@link InputBuffer#BUFFER_TICKS}-tick buffer; other actions fall back
     * to the plain rising edge).
     */
    public synchronized boolean consumeBufferedAction(GameAction action) {
        InputBuffer buffer = actionBuffers.get(action);
        return buffer != null ? buffer.consume() : isActionJustPressed(action);
    }

    /** Peeks whether a buffered press is pending without consuming it. */
    public synchronized boolean hasBufferedAction(GameAction action) {
        InputBuffer buffer = actionBuffers.get(action);
        return buffer != null && buffer.isBuffered();
    }

    public synchronized boolean isKeyPressed(KeyCode code) {
        return activeKeys.contains(code);
    }

    public synchronized boolean isKeyJustPressed(KeyCode code) {
        return justPressed.contains(code);
    }

    /**
     * Removes and returns one key that went down this tick (for key-rebind
     * capture, so the key does not also trigger other handlers), or
     * {@code null} if none.
     */
    public synchronized KeyCode pollFirstJustPressed() {
        var it = justPressed.iterator();
        if (!it.hasNext()) {
            return null;
        }
        KeyCode key = it.next();
        it.remove();
        return key;
    }

    public synchronized boolean isMouseJustClicked() {
        return mouseJustClicked;
    }

    public synchronized double getMouseX() {
        return mouseX;
    }

    public synchronized double getMouseY() {
        return mouseY;
    }

    private synchronized void updateMousePosition(double sceneX, double sceneY) {
        double scale = Math.min(scene.getWidth() / Config.LOGICAL_WIDTH, scene.getHeight() / Config.LOGICAL_HEIGHT);
        double offsetX = (scene.getWidth() - Config.LOGICAL_WIDTH * scale) / 2.0;
        double offsetY = (scene.getHeight() - Config.LOGICAL_HEIGHT * scale) / 2.0;
        mouseX = (sceneX - offsetX) / scale;
        mouseY = (sceneY - offsetY) / scale;
    }

    public synchronized void reset() {
        activeKeys.clear();
        previousKeys.clear();
        justPressed.clear();
        pendingMouseClick = false;
        mouseJustClicked = false;
        for (InputBuffer buffer : actionBuffers.values()) {
            buffer.clear();
        }
    }
}
