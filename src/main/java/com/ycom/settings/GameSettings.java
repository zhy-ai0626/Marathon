package com.ycom.settings;

/**
 * Immutable snapshot of all user-adjustable settings. Use the {@code withX}
 * copy methods to derive changed instances; {@link #sanitized()} clamps every
 * numeric field into its legal range so repository loads can never produce an
 * out-of-range value.
 */
public final class GameSettings {

    public static final double MIN_UI_SCALE = 0.7;
    public static final double MAX_UI_SCALE = 1.5;

    public final double masterVolume;
    public final double bgmVolume;
    public final double sfxVolume;
    public final boolean showFps;
    public final boolean debugOverlay;
    public final boolean fullscreen;
    public final double uiScale;
    public final boolean screenShake;
    public final boolean colorBlindAssist;
    public final boolean tutorialCompleted;
    public final String selectedTheme;
    public final KeyBindings keyBindings;

    public GameSettings(double masterVolume, double bgmVolume, double sfxVolume,
                        boolean showFps, boolean debugOverlay, boolean fullscreen,
                        double uiScale, boolean screenShake, boolean colorBlindAssist,
                        boolean tutorialCompleted, String selectedTheme,
                        KeyBindings keyBindings) {
        this.masterVolume = masterVolume;
        this.bgmVolume = bgmVolume;
        this.sfxVolume = sfxVolume;
        this.showFps = showFps;
        this.debugOverlay = debugOverlay;
        this.fullscreen = fullscreen;
        this.uiScale = uiScale;
        this.screenShake = screenShake;
        this.colorBlindAssist = colorBlindAssist;
        this.tutorialCompleted = tutorialCompleted;
        this.selectedTheme = selectedTheme;
        this.keyBindings = keyBindings;
    }

    /** Defaults reproduce the pre-V2 fixed behaviour (audio levels, FPS on, windowed). */
    public static GameSettings defaults() {
        return new GameSettings(0.5, 1.0, 1.0, true, false, false, 1.0, true, false, false,
                "CLASSIC_UKIYO_E", KeyBindings.defaults());
    }

    public GameSettings sanitized() {
        return new GameSettings(
                clamp01(masterVolume), clamp01(bgmVolume), clamp01(sfxVolume),
                showFps, debugOverlay, fullscreen,
                clamp(uiScale, MIN_UI_SCALE, MAX_UI_SCALE),
                screenShake, colorBlindAssist, tutorialCompleted,
                com.ycom.theme.TrackTheme.fromId(selectedTheme).name(),
                keyBindings == null ? KeyBindings.defaults() : keyBindings);
    }

    public GameSettings withMasterVolume(double v) {
        return new GameSettings(v, bgmVolume, sfxVolume, showFps, debugOverlay, fullscreen,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings).sanitized();
    }

    public GameSettings withBgmVolume(double v) {
        return new GameSettings(masterVolume, v, sfxVolume, showFps, debugOverlay, fullscreen,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings).sanitized();
    }

    public GameSettings withSfxVolume(double v) {
        return new GameSettings(masterVolume, bgmVolume, v, showFps, debugOverlay, fullscreen,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings).sanitized();
    }

    public GameSettings withShowFps(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, v, debugOverlay, fullscreen,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings);
    }

    public GameSettings withDebugOverlay(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, v, fullscreen,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings);
    }

    public GameSettings withFullscreen(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay, v,
                uiScale, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings);
    }

    public GameSettings withUiScale(double v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, v, screenShake, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings).sanitized();
    }

    public GameSettings withScreenShake(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, uiScale, v, colorBlindAssist, tutorialCompleted, selectedTheme,
                keyBindings);
    }

    public GameSettings withColorBlindAssist(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, uiScale, screenShake, v, tutorialCompleted, selectedTheme,
                keyBindings);
    }

    public GameSettings withTutorialCompleted(boolean v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, uiScale, screenShake, colorBlindAssist, v, selectedTheme,
                keyBindings);
    }

    public GameSettings withSelectedTheme(String v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, uiScale, screenShake, colorBlindAssist, tutorialCompleted, v,
                keyBindings).sanitized();
    }

    public GameSettings withKeyBindings(KeyBindings v) {
        return new GameSettings(masterVolume, bgmVolume, sfxVolume, showFps, debugOverlay,
                fullscreen, uiScale, screenShake, colorBlindAssist, tutorialCompleted,
                selectedTheme, v == null ? keyBindings : v);
    }

    private static double clamp01(double v) {
        return clamp(v, 0.0, 1.0);
    }

    private static double clamp(double v, double min, double max) {
        if (Double.isNaN(v)) return min;
        return Math.max(min, Math.min(max, v));
    }
}
