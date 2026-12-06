package com.ycom.theme;

import javafx.scene.paint.Color;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The playable track themes ("maps"). Every map is unlocked from the start;
 * the selection is stored in {@code GameSettings.selectedTheme} by enum name.
 * Daily Challenge ignores the selection and derives the day's map from the
 * daily seed so all players race the same look. Endless mode rotates through
 * every map in a seed-shuffled order, one map per {@code zone}.
 *
 * <p>Maps are presentation-only: they never change chunk generation,
 * collisions, spawning or scoring. Adding a map therefore cannot affect
 * replays, fairness or the AI training harness.</p>
 */
public enum TrackTheme {

    CLASSIC_UKIYO_E("经典浮世绘", ThemeDefinition.builder()
            .background("background")
            .sky(Color.web("#01f7f2"), Color.web("#01f7f2"))
            .peaks(Color.web("#ffffff"), Color.rgb(220, 220, 220))
            .ground(Color.web("#F3E5AB"))
            .roadTexture(true)
            .track(Color.web("#E8D48F"), Color.web("#000000"))
            .scenery(Scenery.UKIYO)
            .accent(Color.web("#FFD700"))
            .obstacleKit(ObstacleKit.JAPANESE)
            .silhouette(ThemeDefinition.Silhouette.PEAKS)
            .build()),

    NEON_CITY("霓虹都市", ThemeDefinition.builder()
            .background("bg_neon_city")
            .sky(Color.web("#0a0e2a"), Color.web("#25306b"))
            .peaks(Color.web("#141a3c"), Color.web("#1f2a55"))
            .ground(Color.web("#101226"))
            .fog(Color.web("#3f6cff"), 0.30)
            .track(Color.web("#191c34"), Color.web("#01f7f2"))
            .obstacleTint(Color.rgb(40, 80, 255, 0.14))
            .accent(Color.web("#01f7f2"))
            .obstacleKit(ObstacleKit.URBAN)
            .bgm("BackgroundMusic_NeonCity.wav")
            .silhouette(ThemeDefinition.Silhouette.SKYLINE)
            .build()),

    SUBWAY("地铁隧道", ThemeDefinition.builder()
            .background("bg_subway")
            .sky(Color.web("#101216"), Color.web("#2c313a"))
            .peaks(Color.web("#22262e"), Color.web("#31363f"))
            .ground(Color.web("#26292f"))
            .fog(Color.web("#0b0c0f"), 0.40)
            .track(Color.web("#3a3e46"), Color.web("#FFD700"))
            .edge(ThemeDefinition.EdgeDressing.TUNNEL_RIBS)
            .chevrons(true)
            .obstacleTint(Color.rgb(255, 200, 0, 0.10))
            .accent(Color.web("#FFD700"))
            .obstacleKit(ObstacleKit.TUNNEL)
            .bgm("BackgroundMusic_Subway.wav")
            .silhouette(ThemeDefinition.Silhouette.TUNNEL)
            .build()),

    SUNSET_SHRINE("落日神社", ThemeDefinition.builder()
            .sky(Color.web("#2b0d2c"), Color.web("#ff6b4a"))
            .peaks(Color.web("#4a1c40"), Color.web("#7b2d56"))
            .ground(Color.web("#d99b66"))
            .fog(Color.web("#ff8a5b"), 0.26)
            .roadTexture(true)
            .track(Color.web("#c98a5b"), Color.web("#2b0d2c"))
            .scenery(Scenery.SHRINE)
            .obstacleTint(Color.rgb(255, 110, 50, 0.10))
            .accent(Color.web("#FF9F43"))
            .obstacleKit(ObstacleKit.JAPANESE)
            .silhouette(ThemeDefinition.Silhouette.PEAKS)
            .build()),

    CYBER_HIGHWAY("极光高架", ThemeDefinition.builder()
            .sky(Color.web("#061826"), Color.web("#0e4d64"))
            .peaks(Color.web("#0d2b3e"), Color.web("#16425b"))
            .ground(Color.web("#091520"))
            .fog(Color.web("#00f5d4"), 0.24)
            .track(Color.web("#14222c"), Color.web("#00f5d4"))
            .edge(ThemeDefinition.EdgeDressing.PYLONS)
            .chevrons(true)
            .obstacleTint(Color.rgb(0, 245, 212, 0.10))
            .accent(Color.web("#00F5D4"))
            .obstacleKit(ObstacleKit.URBAN)
            .bgm("BackgroundMusic_NeonCity.wav")
            .silhouette(ThemeDefinition.Silhouette.SKYLINE)
            .build()),

    DUNES_NIGHT("沙海星夜", ThemeDefinition.builder()
            .sky(Color.web("#071033"), Color.web("#7a3f57"))
            .peaks(Color.web("#d98b4a"), Color.web("#8a4d63"))
            .ground(Color.web("#b87840"))
            .fog(Color.web("#f7c48a"), 0.16)
            .track(Color.web("#5c4030"), Color.web("#ffd8a8"))
            .accent(Color.web("#ffb347"))
            .obstacleKit(ObstacleKit.DESERT)
            .silhouette(ThemeDefinition.Silhouette.DUNES)
            .skyLayer(ThemeDefinition.SkyLayer.STARS)
            .build()),

    BAMBOO_DAWN("竹林晨雾", ThemeDefinition.builder()
            .sky(Color.web("#0f3327"), Color.web("#cfe9cf"))
            .peaks(Color.web("#2f6b46"), Color.web("#7fae86"))
            .ground(Color.web("#3f6349"))
            .fog(Color.web("#d7f0d7"), 0.32)
            .track(Color.web("#2b3d33"), Color.web("#c9f5b8"))
            .scenery(Scenery.BAMBOO)
            .accent(Color.web("#7bd88f"))
            .obstacleKit(ObstacleKit.JAPANESE)
            .silhouette(ThemeDefinition.Silhouette.FOREST)
            .build()),

    GLACIER_PASS("冰川极光", ThemeDefinition.builder()
            .sky(Color.web("#041a2e"), Color.web("#2f7f9e"))
            .peaks(Color.web("#cfe4f5"), Color.web("#6f9fc4"))
            .ground(Color.web("#cfe0ea"))
            .fog(Color.web("#dff2ff"), 0.28)
            .track(Color.web("#46606e"), Color.web("#a8f0ff"))
            .scenery(Scenery.GLACIER)
            .accent(Color.web("#66e0ff"))
            .obstacleKit(ObstacleKit.SNOW)
            .silhouette(ThemeDefinition.Silhouette.GLACIER)
            .skyLayer(ThemeDefinition.SkyLayer.AURORA)
            .weather(ThemeDefinition.Weather.SNOW)
            .build()),

    LAVA_CAVERN("熔岩洞窟", ThemeDefinition.builder()
            .sky(Color.web("#140404"), Color.web("#7a1e08"))
            .peaks(Color.web("#2a1512"), Color.web("#4a1712"))
            .ground(Color.web("#2a1411"))
            .fog(Color.web("#ff5a1f"), 0.30)
            .track(Color.web("#38201b"), Color.web("#ff9a4d"))
            .edge(ThemeDefinition.EdgeDressing.CAVERN)
            .chevrons(true)
            .accent(Color.web("#ff6b35"))
            .obstacleKit(ObstacleKit.LAVA)
            .silhouette(ThemeDefinition.Silhouette.CAVERN)
            .weather(ThemeDefinition.Weather.EMBERS)
            .build()),

    CHANGAN_FESTIVAL("长安灯会", ThemeDefinition.builder()
            .sky(Color.web("#1b0610"), Color.web("#8c1f24"))
            .peaks(Color.web("#3d1119"), Color.web("#5e1a20"))
            .ground(Color.web("#2a0c10"))
            .fog(Color.web("#ff6b5a"), 0.22)
            .track(Color.web("#5a2a26"), Color.web("#ffd166"))
            .scenery(Scenery.LANTERN)
            .accent(Color.web("#ff4d4d"))
            .obstacleKit(ObstacleKit.CHINESE)
            .silhouette(ThemeDefinition.Silhouette.WALL)
            .skyLayer(ThemeDefinition.SkyLayer.STARS)
            .build()),

    ROUTE_66("66 号公路", ThemeDefinition.builder()
            .sky(Color.web("#1e6fb8"), Color.web("#a8d8f0"))
            .peaks(Color.web("#6b7a86"), Color.web("#97a6ae"))
            .ground(Color.web("#8a6b45"))
            .fog(Color.web("#f0d9a8"), 0.18)
            .track(Color.web("#3a3a3a"), Color.web("#ffd400"))
            .edge(ThemeDefinition.EdgeDressing.PYLONS)
            .accent(Color.web("#ff6b35"))
            .obstacleKit(ObstacleKit.AMERICAN)
            .silhouette(ThemeDefinition.Silhouette.SKYLINE)
            .build());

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

    /** Deterministic map of the day, shared by every player on that seed. */
    public static TrackTheme dailyTheme(long seed) {
        TrackTheme[] all = values();
        return all[(int) Math.floorMod(seed, all.length)];
    }

    /**
     * Deterministic Endless biome for {@code zoneIndex} (0 = {@code startTheme},
     * then cycling through every theme in a seed-shuffled order before repeating).
     */
    public static TrackTheme endlessZoneTheme(TrackTheme startTheme, long seed, int zoneIndex) {
        TrackTheme start = startTheme == null ? CLASSIC_UKIYO_E : startTheme;
        if (zoneIndex <= 0) {
            return start;
        }
        List<TrackTheme> others = new ArrayList<>();
        for (TrackTheme t : values()) {
            if (t != start) {
                others.add(t);
            }
        }
        Collections.shuffle(others, new Random(seed ^ 0x5EEDBEEFL));
        List<TrackTheme> order = new ArrayList<>(values().length);
        order.add(start);
        order.addAll(others);
        return order.get(zoneIndex % order.size());
    }

    /**
     * Roadside sprite sets. Held in a nested class so enum constants can use
     * them during their own static initialization.
     */
    private static final class Scenery {
        private static final List<String> UKIYO = List.of(
                "pagoda", "sakura", "bldg_torii", "bldg_castle", "bldg_lantern",
                "bldg_shop", "bldg_bamboo", "bldg_pine", "bldg_kitsune", "bldg_bell");
        private static final List<String> SHRINE = List.of(
                "bldg_torii", "sakura", "pagoda", "bldg_lantern",
                "bldg_kitsune", "bldg_bell", "bldg_pine");
        private static final List<String> BAMBOO = List.of(
                "bldg_bamboo", "bldg_bell", "pagoda", "sakura", "bldg_lantern");
        private static final List<String> GLACIER = List.of(
                "bldg_pine", "bldg_bell");
        private static final List<String> LANTERN = List.of(
                "bldg_lantern", "pagoda", "bldg_bell", "bldg_shop");
    }
}
