package com.ycom.settings;

import com.ycom.app.GameApp;
import com.ycom.resource.AudioManager;

import java.util.function.UnaryOperator;

/**
 * Single owner of the live {@link GameSettings} instance. States read via
 * {@link #get()} and change settings through {@link #update(UnaryOperator)},
 * which sanitizes, persists and applies side effects (audio volumes,
 * fullscreen). Display-only flags (FPS counter, debug overlay) are read
 * straight from {@link #get()} by the render loop each frame. UI never
 * touches the settings file directly.
 */
public final class SettingsService {

    private static volatile SettingsRepository repository = new SettingsRepository();
    private static volatile GameSettings current = GameSettings.defaults();

    private SettingsService() {}

    public static synchronized void init() {
        repository = new SettingsRepository();
        current = repository.load();
        apply(current);
    }

    public static GameSettings get() {
        return current;
    }

    public static synchronized void update(UnaryOperator<GameSettings> change) {
        GameSettings next = change.apply(current);
        if (next == null) {
            return;
        }
        current = next.sanitized();
        apply(current);
        repository.save(current);
    }

    private static void apply(GameSettings s) {
        AudioManager.applyVolumes(s.masterVolume, s.bgmVolume, s.sfxVolume);
        GameApp.applyFullscreen(s.fullscreen);
    }
}
