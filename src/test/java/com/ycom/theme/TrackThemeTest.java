package com.ycom.theme;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrackThemeTest {

    @Test
    void fromIdFallsBackToClassicForUnknownIds() {
        assertEquals(TrackTheme.CLASSIC_UKIYO_E, TrackTheme.fromId(null));
        assertEquals(TrackTheme.CLASSIC_UKIYO_E, TrackTheme.fromId(""));
        assertEquals(TrackTheme.CLASSIC_UKIYO_E, TrackTheme.fromId("LAVA_WORLD"));
        assertEquals(TrackTheme.CLASSIC_UKIYO_E, TrackTheme.fromId("neon_city"));
    }

    @Test
    void fromIdRoundTripsEveryTheme() {
        for (TrackTheme theme : TrackTheme.values()) {
            assertEquals(theme, TrackTheme.fromId(theme.name()));
        }
    }

    @Test
    void nextCyclesThroughAllThemesAndWraps() {
        TrackTheme current = TrackTheme.CLASSIC_UKIYO_E;
        Set<TrackTheme> seen = EnumSet.noneOf(TrackTheme.class);
        for (int i = 0; i < TrackTheme.values().length; i++) {
            seen.add(current);
            current = current.next();
        }
        assertEquals(TrackTheme.values().length, seen.size());
        assertEquals(TrackTheme.CLASSIC_UKIYO_E, current);
    }

    @Test
    void dailyThemeIsDeterministicAndHandlesNegativeSeeds() {
        assertEquals(TrackTheme.dailyTheme(20260710L), TrackTheme.dailyTheme(20260710L));
        for (long seed = -5; seed <= 5; seed++) {
            assertNotNull(TrackTheme.dailyTheme(seed));
        }
    }

    @Test
    void everyDefinitionIsCompleteEnoughToRender() {
        for (TrackTheme theme : TrackTheme.values()) {
            ThemeDefinition def = theme.definition();
            assertNotNull(theme.label(), theme.name());
            assertFalse(theme.label().isBlank(), theme.name());
            assertNotNull(def.skyTop(), theme.name());
            assertNotNull(def.skyHorizon(), theme.name());
            assertNotNull(def.nearPeak(), theme.name());
            assertNotNull(def.farPeak(), theme.name());
            assertNotNull(def.ground(), theme.name());
            assertNotNull(def.trackSurface(), theme.name());
            assertNotNull(def.laneLine(), theme.name());
            assertNotNull(def.hudAccent(), theme.name());
            assertNotNull(def.silhouette(), theme.name());
            assertNotNull(def.edge(), theme.name());
            assertNotNull(def.skyLayer(), theme.name());
            assertNotNull(def.weather(), theme.name());
            assertNotNull(def.obstacleKit(), theme.name());
            assertNotNull(def.sceneryKeys(), theme.name());
            assertTrue(def.fogStrength() >= 0.0 && def.fogStrength() <= 1.0, theme.name());
            if (def.fogStrength() > 0.0) {
                assertNotNull(def.fog(), theme.name());
            }
            if (def.backgroundAsset() != null) {
                assertFalse(def.backgroundAsset().isBlank(), theme.name());
            }
        }
    }

    @Test
    void classicKeepsTheLegacyLook() {
        ThemeDefinition classic = TrackTheme.CLASSIC_UKIYO_E.definition();
        assertEquals("background", classic.backgroundAsset());
        assertTrue(classic.useRoadTexture());
        assertTrue(classic.drawScenery());
        assertEquals(ThemeDefinition.EdgeDressing.NONE, classic.edge());
        assertFalse(classic.laneChevrons());
        assertEquals(ThemeDefinition.Silhouette.PEAKS, classic.silhouette());
        assertEquals(0.0, classic.fogStrength());
    }

    @Test
    void mapCatalogOffersAtLeastElevenMapsWithUniqueLabels() {
        assertTrue(TrackTheme.values().length >= 11,
                "expected at least 11 maps, found " + TrackTheme.values().length);
        Set<String> labels = new HashSet<>();
        for (TrackTheme theme : TrackTheme.values()) {
            assertTrue(labels.add(theme.label()), "duplicate map label: " + theme.label());
        }
    }

    @Test
    void themedScenesDeclareMatchingObstacleKits() {
        assertEquals(ObstacleKit.CHINESE, TrackTheme.CHANGAN_FESTIVAL.definition().obstacleKit());
        assertEquals(ObstacleKit.AMERICAN, TrackTheme.ROUTE_66.definition().obstacleKit());
        assertEquals(ObstacleKit.DESERT, TrackTheme.DUNES_NIGHT.definition().obstacleKit());
        assertEquals(ObstacleKit.SNOW, TrackTheme.GLACIER_PASS.definition().obstacleKit());
        assertEquals(ObstacleKit.JAPANESE, TrackTheme.CLASSIC_UKIYO_E.definition().obstacleKit());
    }

    @Test
    void everySignatureMechanicIsUsedByExactlyOneKit() {
        Set<ObstacleKit.Signature> used = EnumSet.noneOf(ObstacleKit.Signature.class);
        for (ObstacleKit kit : ObstacleKit.values()) {
            if (kit.hasSignature()) {
                assertTrue(used.add(kit.signature()), "duplicate signature mechanic: " + kit.signature());
            }
        }
        assertEquals(EnumSet.of(ObstacleKit.Signature.SWINGING, ObstacleKit.Signature.ROLLING,
                        ObstacleKit.Signature.RISING, ObstacleKit.Signature.FALLING),
                used);
    }

    @Test
    void newArchetypesCoverFourExtraSilhouetteFamilies() {
        Set<ThemeDefinition.Silhouette> families = EnumSet.noneOf(ThemeDefinition.Silhouette.class);
        for (TrackTheme theme : TrackTheme.values()) {
            families.add(theme.definition().silhouette());
        }
        assertTrue(families.containsAll(EnumSet.of(
                ThemeDefinition.Silhouette.DUNES,
                ThemeDefinition.Silhouette.FOREST,
                ThemeDefinition.Silhouette.GLACIER,
                ThemeDefinition.Silhouette.CAVERN,
                ThemeDefinition.Silhouette.WALL)),
                "desert / forest / glacier / cavern / city-wall silhouettes must all be used");
    }

    @Test
    void sceneryIsDeclaredExactlyWhenSceneryIsDrawn() {
        for (TrackTheme theme : TrackTheme.values()) {
            ThemeDefinition def = theme.definition();
            assertEquals(def.drawScenery(), !def.sceneryKeys().isEmpty(),
                    theme.name() + " must declare sprite keys iff scenery is drawn");
        }
    }

    @Test
    void sceneryKeysAreImmutableCopies() {
        ThemeDefinition def = TrackTheme.CLASSIC_UKIYO_E.definition();
        assertThrows(UnsupportedOperationException.class, () -> def.sceneryKeys().add("bldg_bell"));
    }

    @Test
    void weatherOverlaysAreOnlyDeclaredByOutdoorOrCavernMaps() {
        assertEquals(ThemeDefinition.Weather.SNOW, TrackTheme.GLACIER_PASS.definition().weather());
        assertEquals(ThemeDefinition.Weather.EMBERS, TrackTheme.LAVA_CAVERN.definition().weather());
        assertEquals(ThemeDefinition.SkyLayer.STARS, TrackTheme.DUNES_NIGHT.definition().skyLayer());
        assertEquals(ThemeDefinition.SkyLayer.AURORA, TrackTheme.GLACIER_PASS.definition().skyLayer());
    }

    @Test
    void endlessZoneThemeVisitsEveryBiomeBeforeRepeatingAndIsDeterministic() {
        int count = TrackTheme.values().length;
        assertTrue(count >= 9, "expected at least 9 track themes");

        for (TrackTheme start : TrackTheme.values()) {
            assertEquals(start, TrackTheme.endlessZoneTheme(start, 20261202L, 0));
            Set<TrackTheme> visited = EnumSet.noneOf(TrackTheme.class);
            TrackTheme prev = null;
            for (int zone = 0; zone < count; zone++) {
                TrackTheme picked = TrackTheme.endlessZoneTheme(start, 20261202L, zone);
                assertEquals(picked, TrackTheme.endlessZoneTheme(start, 20261202L, zone));
                assertFalse(picked == prev, "consecutive zones must not repeat the same theme");
                visited.add(picked);
                prev = picked;
            }
            assertEquals(count, visited.size(), "must visit every theme before repeating");
            assertEquals(start, TrackTheme.endlessZoneTheme(start, 20261202L, count));
        }

        // Different seeds should vary the rotation order after zone 0.
        boolean anyDiff = false;
        for (int zone = 1; zone < count; zone++) {
            if (TrackTheme.endlessZoneTheme(TrackTheme.CLASSIC_UKIYO_E, 1L, zone)
                    != TrackTheme.endlessZoneTheme(TrackTheme.CLASSIC_UKIYO_E, 99999L, zone)) {
                anyDiff = true;
                break;
            }
        }
        assertTrue(anyDiff, "different seeds should vary endless biome order");
    }
}
