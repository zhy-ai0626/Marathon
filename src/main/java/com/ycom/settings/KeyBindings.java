package com.ycom.settings;

import javafx.scene.input.KeyCode;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable action-to-keys mapping with two slots (primary/secondary) per
 * action. Duplicate keys across actions are rejected at construction, so a
 * valid instance never has conflicting bindings.
 */
public final class KeyBindings {

    private final Map<GameAction, List<KeyCode>> bindings;

    private KeyBindings(Map<GameAction, List<KeyCode>> bindings) {
        this.bindings = bindings;
    }

    public static KeyBindings defaults() {
        Map<GameAction, List<KeyCode>> map = new EnumMap<>(GameAction.class);
        for (GameAction action : GameAction.values()) {
            map.put(action, List.of(action.defaultPrimary, action.defaultSecondary));
        }
        return new KeyBindings(Collections.unmodifiableMap(map));
    }

    public List<KeyCode> keysFor(GameAction action) {
        return bindings.get(action);
    }

    public boolean matches(GameAction action, KeyCode key) {
        return bindings.get(action).contains(key);
    }

    /** Action already using {@code key}, or {@code null} if the key is free. */
    public GameAction ownerOf(KeyCode key) {
        for (Map.Entry<GameAction, List<KeyCode>> e : bindings.entrySet()) {
            if (e.getValue().contains(key)) {
                return e.getKey();
            }
        }
        return null;
    }

    /**
     * Returns a copy with {@code slot} (0 = primary, 1 = secondary) of
     * {@code action} bound to {@code key}, or {@code null} if the key is
     * already bound to a different action or a different slot of the same
     * action.
     */
    public KeyBindings withBinding(GameAction action, int slot, KeyCode key) {
        if (key == null || slot < 0 || slot > 1) {
            return null;
        }
        GameAction owner = ownerOf(key);
        if (owner != null && !(owner == action && bindings.get(action).indexOf(key) == slot)) {
            return null;
        }
        Map<GameAction, List<KeyCode>> map = new EnumMap<>(GameAction.class);
        map.putAll(bindings);
        List<KeyCode> old = bindings.get(action);
        map.put(action, slot == 0 ? List.of(key, old.get(1)) : List.of(old.get(0), key));
        return new KeyBindings(Collections.unmodifiableMap(map));
    }

    // ---- serialization ----------------------------------------------------

    public Map<String, Object> toJson() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<GameAction, List<KeyCode>> e : bindings.entrySet()) {
            out.put(e.getKey().name(), e.getValue().stream().map(Enum::name).toList());
        }
        return out;
    }

    /**
     * Rebuilds bindings from JSON, falling back to per-action defaults for
     * missing/invalid entries and discarding any key that would conflict
     * with an earlier action.
     */
    public static KeyBindings fromJson(Map<String, Object> json) {
        KeyBindings result = defaults();
        if (json == null) {
            return result;
        }
        for (GameAction action : GameAction.values()) {
            Object raw = json.get(action.name());
            if (!(raw instanceof List<?> keys)) {
                continue;
            }
            for (int slot = 0; slot < 2 && slot < keys.size(); slot++) {
                KeyCode key = parseKey(keys.get(slot));
                if (key == null) {
                    continue;
                }
                KeyBindings next = result.withBinding(action, slot, key);
                if (next != null) {
                    result = next;
                }
            }
        }
        return result;
    }

    private static KeyCode parseKey(Object raw) {
        if (!(raw instanceof String name)) {
            return null;
        }
        try {
            return KeyCode.valueOf(name);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
