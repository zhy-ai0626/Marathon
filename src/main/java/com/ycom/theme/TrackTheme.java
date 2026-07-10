package com.ycom.theme;

import javafx.scene.paint.Color;

/**
 * The playable track themes. Every theme is unlocked from the start; the
 * selection is stored in {@code GameSettings.selectedTheme} by enum name.
 * Daily Challenge ignores the selection and derives the day's theme from
 * the daily seed so all players race the same look.
 */
public enum TrackTheme {

    CLASSIC_UKIYO_E("经典浮世绘", new ThemeDefinition(
            "background",
            Color.web("#01f7f2"), Color.web("#01f7f2"),
            Color.web("#ffffff"), Color.rgb(220, 220, 220),
            Color.web("#F3E5AB"),
            null, 0.0,
            true, Color.web("#E8D48F"), Color.web("#000000"),
            true, false, false,
            null, Color.web("#FFD700"),
            null, ThemeDefinition.Silhouette.PEAKS)),

    NEON_CITY("霓虹都市", new ThemeDefinition(
            "bg_neon_city",
            Color.web("#0a0e2a"), Color.web("#25306b"),
            Color.web("#141a3c"), Color.web("#1f2a55"),
            Color.web("#101226"),
            Color.web("#3f6cff"), 0.30,
            false, Color.web("#191c34"), Color.web("#01f7f2"),
            false, false, false,
            Color.rgb(40, 80, 255, 0.14), Color.web("#01f7f2"),
            "BackgroundMusic_NeonCity.wav", ThemeDefinition.Silhouette.SKYLINE)),

    SUBWAY("地铁隧道", new ThemeDefinition(
            "bg_subway",
            Color.web("#101216"), Color.web("#2c313a"),
            Color.web("#22262e"), Color.web("#31363f"),
            Color.web("#26292f"),
            Color.web("#0b0c0f"), 0.40,
            false, Color.web("#3a3e46"), Color.web("#FFD700"),
            false, true, true,
            Color.rgb(255, 200, 0, 0.10), Color.web("#FFD700"),
            "BackgroundMusic_Subway.wav", ThemeDefinition.Silhouette.TUNNEL));

    private final String label;
    private final ThemeDefinition definition;

    TrackTheme(String label, ThemeDefinition definition) {
        this.label = label;
        this.definition = definition;
    }

    public String label() {
        return label;
    }

    public ThemeDefinition definition() {
        return definition;
    }

    /** Resolves a stored id; unknown or {@code null} ids fall back to classic. */
    public static TrackTheme fromId(String id) {
        if (id == null) {
            return CLASSIC_UKIYO_E;
        }
        for (TrackTheme theme : values()) {
            if (theme.name().equals(id)) {
                return theme;
            }
        }
        return CLASSIC_UKIYO_E;
    }

    /** The next theme in declaration order, wrapping around. */
    public TrackTheme next() {
        TrackTheme[] all = values();
        return all[(ordinal() + 1) % all.length];
    }

    /** Deterministic theme of the day, shared by every player on that seed. */
    public static TrackTheme dailyTheme(long seed) {
        TrackTheme[] all = values();
        return all[(int) Math.floorMod(seed, all.length)];
    }
}
