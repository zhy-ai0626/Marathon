package com.ycom.theme;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
        java.util.Set<TrackTheme> seen = java.util.EnumSet.noneOf(TrackTheme.class);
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
        assertFalse(classic.tunnelRibs());
        assertFalse(classic.laneChevrons());
        assertEquals(ThemeDefinition.Silhouette.PEAKS, classic.silhouette());
        assertEquals(0.0, classic.fogStrength());
    }

    @Test
    void endlessZoneThemeVisitsEveryBiomeBeforeRepeatingAndIsDeterministic() {
        int count = TrackTheme.values().length;
        assertTrue(count >= 5, "expected at least 5 track themes");

        for (TrackTheme start : TrackTheme.values()) {
            assertEquals(start, TrackTheme.endlessZoneTheme(start, 20261202L, 0));
            java.util.Set<TrackTheme> visited = java.util.EnumSet.noneOf(TrackTheme.class);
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
