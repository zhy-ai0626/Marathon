package com.ycom.theme;

import javafx.scene.paint.Color;

/**
 * Immutable visual recipe for one track theme. Themes affect presentation
 * only: colors, background layers, fog, track dressing and HUD accent.
 * Gameplay (collision, spawning, fairness) never reads from this record.
 *
 * <p>Optional members ({@code backgroundAsset}, {@code fog},
 * {@code obstacleTint}, {@code bgmFile}) may be {@code null}; renderers and
 * audio must fall back to the classic look/sound instead of failing.</p>
 */
public record ThemeDefinition(
        String backgroundAsset,
        Color skyTop,
        Color skyHorizon,
        Color nearPeak,
        Color farPeak,
        Color ground,
        Color fog,
        double fogStrength,
        boolean useRoadTexture,
        Color trackSurface,
        Color laneLine,
        boolean drawScenery,
        boolean tunnelRibs,
        boolean laneChevrons,
        Color obstacleTint,
        Color hudAccent,
        String bgmFile,
        Silhouette silhouette) {

    /** Shape family used for the parallax midground layer. */
    public enum Silhouette { PEAKS, SKYLINE, TUNNEL }
}
