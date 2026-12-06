package com.ycom.theme;

import javafx.scene.paint.Color;

import java.util.List;
import java.util.Objects;

/**
 * Immutable visual recipe for one track theme (one "map"). Themes affect
 * presentation only: colors, background layers, fog, track dressing, weather,
 * sky decoration and HUD accent. Gameplay (collision, spawning, fairness)
 * never reads from this record.
 *
 * <p>Optional members ({@code backgroundAsset}, {@code fog},
 * {@code obstacleTint}, {@code bgmFile}) may be {@code null}; renderers and
 * audio must fall back to the classic look/sound instead of failing. All
 * enum members are normalized to a non-null default, and {@code sceneryKeys}
 * is an immutable copy so callers can never mutate a shared theme.</p>
 *
 * <p>Use {@link #builder()} to construct definitions: the canonical record
 * constructor has 21 components and positional construction is error prone.</p>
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
        EdgeDressing edge,
        boolean laneChevrons,
        Color obstacleTint,
        Color hudAccent,
        String bgmFile,
        Silhouette silhouette,
        SkyLayer skyLayer,
        Weather weather,
        List<String> sceneryKeys,
        ObstacleKit obstacleKit) {

    /** Shape family used for the parallax midground layer. */
    public enum Silhouette { PEAKS, SKYLINE, TUNNEL, DUNES, FOREST, GLACIER, CAVERN, WALL }

    /** Extra geometry marching along the track edges with the camera. */
    public enum EdgeDressing { NONE, TUNNEL_RIBS, PYLONS, CAVERN }

    /** Decoration baked into the cached background plate (never animated). */
    public enum SkyLayer { NONE, STARS, AURORA }

    /** Lightweight per-frame overlay drawn in front of the world. */
    public enum Weather { NONE, SNOW, EMBERS }

    public ThemeDefinition {
        Objects.requireNonNull(skyTop, "skyTop");
        Objects.requireNonNull(skyHorizon, "skyHorizon");
        Objects.requireNonNull(nearPeak, "nearPeak");
        Objects.requireNonNull(farPeak, "farPeak");
        Objects.requireNonNull(ground, "ground");
        Objects.requireNonNull(trackSurface, "trackSurface");
        Objects.requireNonNull(laneLine, "laneLine");
        Objects.requireNonNull(hudAccent, "hudAccent");
        if (fogStrength < 0.0 || fogStrength > 1.0) {
            throw new IllegalArgumentException("fogStrength must be within [0, 1]: " + fogStrength);
        }
        edge = edge == null ? EdgeDressing.NONE : edge;
        silhouette = silhouette == null ? Silhouette.PEAKS : silhouette;
        skyLayer = skyLayer == null ? SkyLayer.NONE : skyLayer;
        weather = weather == null ? Weather.NONE : weather;
        sceneryKeys = sceneryKeys == null ? List.of() : List.copyOf(sceneryKeys);
        obstacleKit = obstacleKit == null ? ObstacleKit.JAPANESE : obstacleKit;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Fluent builder; every member has a safe default so themes stay terse. */
    public static final class Builder {
        private String backgroundAsset;
        private Color skyTop = Color.web("#01f7f2");
        private Color skyHorizon = Color.web("#01f7f2");
        private Color nearPeak = Color.WHITE;
        private Color farPeak = Color.LIGHTGRAY;
        private Color ground = Color.web("#F3E5AB");
        private Color fog;
        private double fogStrength;
        private boolean useRoadTexture;
        private Color trackSurface = Color.web("#E8D48F");
        private Color laneLine = Color.BLACK;
        private boolean drawScenery;
        private EdgeDressing edge = EdgeDressing.NONE;
        private boolean laneChevrons;
        private Color obstacleTint;
        private Color hudAccent = Color.web("#FFD700");
        private String bgmFile;
        private Silhouette silhouette = Silhouette.PEAKS;
        private SkyLayer skyLayer = SkyLayer.NONE;
        private Weather weather = Weather.NONE;
        private List<String> sceneryKeys = List.of();
        private ObstacleKit obstacleKit = ObstacleKit.JAPANESE;

        private Builder() {
        }

        /** Texture key for the static background plate; {@code null} uses the sky gradient. */
        public Builder background(String asset) {
            this.backgroundAsset = asset;
            return this;
        }

        public Builder sky(Color top, Color horizon) {
            this.skyTop = top;
            this.skyHorizon = horizon;
            return this;
        }

        public Builder peaks(Color near, Color far) {
            this.nearPeak = near;
            this.farPeak = far;
            return this;
        }

        public Builder ground(Color color) {
            this.ground = color;
            return this;
        }

        public Builder fog(Color color, double strength) {
            this.fog = color;
            this.fogStrength = strength;
            return this;
        }

        public Builder roadTexture(boolean enabled) {
            this.useRoadTexture = enabled;
            return this;
        }

        public Builder track(Color surface, Color line) {
            this.trackSurface = surface;
            this.laneLine = line;
            return this;
        }

        /** Declares the roadside sprites; a non-empty list enables scenery. */
        public Builder scenery(List<String> keys) {
            this.sceneryKeys = keys == null ? List.of() : List.copyOf(keys);
            this.drawScenery = !this.sceneryKeys.isEmpty();
            return this;
        }

        public Builder edge(EdgeDressing dressing) {
            this.edge = dressing;
            return this;
        }

        public Builder chevrons(boolean enabled) {
            this.laneChevrons = enabled;
            return this;
        }

        public Builder obstacleTint(Color tint) {
            this.obstacleTint = tint;
            return this;
        }

        public Builder accent(Color color) {
            this.hudAccent = color;
            return this;
        }

        public Builder bgm(String file) {
            this.bgmFile = file;
            return this;
        }

        public Builder silhouette(Silhouette family) {
            this.silhouette = family;
            return this;
        }

        public Builder skyLayer(SkyLayer layer) {
            this.skyLayer = layer;
            return this;
        }

        public Builder weather(Weather overlay) {
            this.weather = overlay;
            return this;
        }

        /** Selects the obstacle language for this map. */
        public Builder obstacleKit(ObstacleKit kit) {
            this.obstacleKit = kit;
            return this;
        }

        public ThemeDefinition build() {
            return new ThemeDefinition(backgroundAsset, skyTop, skyHorizon, nearPeak, farPeak,
                    ground, fog, fogStrength, useRoadTexture, trackSurface, laneLine,
                    drawScenery, edge, laneChevrons, obstacleTint, hudAccent, bgmFile,
                    silhouette, skyLayer, weather, sceneryKeys, obstacleKit);
        }
    }
}
