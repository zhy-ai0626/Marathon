package com.ycom.settings;

import javafx.scene.input.KeyCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SettingsRepositoryTest {

    @TempDir
    Path dir;

    private SettingsRepository repo() {
        return new SettingsRepository(dir);
    }

    @Test
    void missingFileLoadsDefaults() {
        GameSettings s = repo().load();
        assertEquals(GameSettings.defaults().masterVolume, s.masterVolume);
        assertEquals(GameSettings.defaults().showFps, s.showFps);
        assertFalse(s.debugOverlay);
        assertFalse(s.tutorialCompleted);
        assertEquals(List.of(KeyCode.UP, KeyCode.W), s.keyBindings.keysFor(GameAction.JUMP));
    }

    @Test
    void saveThenLoadRoundTrips() {
        SettingsRepository repo = repo();
        GameSettings changed = GameSettings.defaults()
                .withMasterVolume(0.8)
                .withBgmVolume(0.3)
                .withSfxVolume(0.6)
                .withShowFps(false)
                .withDebugOverlay(true)
                .withFullscreen(true)
                .withUiScale(1.2)
                .withScreenShake(false)
                .withColorBlindAssist(true)
                .withTutorialCompleted(true)
                .withKeyBindings(KeyBindings.defaults().withBinding(GameAction.JUMP, 0, KeyCode.SPACE));

        repo.save(changed);
        assertTrue(Files.exists(repo.settingsFile()));

        GameSettings loaded = repo().load();
        assertEquals(0.8, loaded.masterVolume, 1e-9);
        assertEquals(0.3, loaded.bgmVolume, 1e-9);
        assertEquals(0.6, loaded.sfxVolume, 1e-9);
        assertFalse(loaded.showFps);
        assertTrue(loaded.debugOverlay);
        assertTrue(loaded.fullscreen);
        assertEquals(1.2, loaded.uiScale, 1e-9);
        assertFalse(loaded.screenShake);
        assertTrue(loaded.colorBlindAssist);
        assertTrue(loaded.tutorialCompleted);
        assertEquals(List.of(KeyCode.SPACE, KeyCode.W), loaded.keyBindings.keysFor(GameAction.JUMP));
    }

    @Test
    void corruptFileIsBackedUpAndDefaultsReturned() throws IOException {
        SettingsRepository repo = repo();
        Files.writeString(repo.settingsFile(), "{ not valid json !!!", StandardCharsets.UTF_8);

        GameSettings s = repo.load();

        assertEquals(GameSettings.defaults().masterVolume, s.masterVolume);
        assertTrue(Files.exists(dir.resolve("settings.json.corrupt")));
        assertFalse(Files.exists(repo.settingsFile()));
        assertTrue(repo.isWritable());
    }

    @Test
    void newerSchemaVersionLoadsDefaultsAndDisablesSaving() throws IOException {
        SettingsRepository repo = repo();
        String newer = "{\"schemaVersion\": 999, \"masterVolume\": 0.123}";
        Files.writeString(repo.settingsFile(), newer, StandardCharsets.UTF_8);

        GameSettings s = repo.load();
        assertEquals(GameSettings.defaults().masterVolume, s.masterVolume);
        assertFalse(repo.isWritable());

        repo.save(GameSettings.defaults().withMasterVolume(0.9));
        String after = Files.readString(repo.settingsFile(), StandardCharsets.UTF_8);
        assertEquals(newer, after, "newer-schema file must never be overwritten");
    }

    @Test
    void outOfRangeValuesAreClamped() throws IOException {
        SettingsRepository repo = repo();
        Files.writeString(repo.settingsFile(),
                "{\"schemaVersion\":1,\"masterVolume\":7.5,\"bgmVolume\":-3,\"uiScale\":99}",
                StandardCharsets.UTF_8);

        GameSettings s = repo.load();
        assertEquals(1.0, s.masterVolume, 1e-9);
        assertEquals(0.0, s.bgmVolume, 1e-9);
        assertEquals(GameSettings.MAX_UI_SCALE, s.uiScale, 1e-9);
    }

    @Test
    void unknownKeyNamesFallBackToDefaults() throws IOException {
        SettingsRepository repo = repo();
        Files.writeString(repo.settingsFile(),
                "{\"schemaVersion\":1,\"keyBindings\":{\"JUMP\":[\"NOT_A_KEY\",\"W\"]}}",
                StandardCharsets.UTF_8);

        GameSettings s = repo.load();
        assertEquals(List.of(KeyCode.UP, KeyCode.W), s.keyBindings.keysFor(GameAction.JUMP));
    }

    @Test
    void selectedThemeRoundTripsThroughJson() {
        repo().save(GameSettings.defaults().withSelectedTheme("NEON_CITY"));

        assertEquals("NEON_CITY", repo().load().selectedTheme);
    }

    @Test
    void invalidOrMissingThemeFallsBackToClassic() throws IOException {
        SettingsRepository repo = repo();
        Files.writeString(repo.settingsFile(),
                "{\"schemaVersion\":1,\"selectedTheme\":\"LAVA_WORLD\"}",
                StandardCharsets.UTF_8);
        assertEquals("CLASSIC_UKIYO_E", repo.load().selectedTheme);

        Files.writeString(repo.settingsFile(), "{\"schemaVersion\":1}", StandardCharsets.UTF_8);
        assertEquals("CLASSIC_UKIYO_E", repo().load().selectedTheme);
    }

    @Test
    void duplicateKeyAcrossActionsIsRejected() {
        KeyBindings kb = KeyBindings.defaults();
        // A is MOVE_LEFT's secondary; binding it to JUMP must fail.
        assertNull(kb.withBinding(GameAction.JUMP, 0, KeyCode.A));
        // Free key succeeds and reports the new owner.
        KeyBindings next = kb.withBinding(GameAction.JUMP, 0, KeyCode.SPACE);
        assertNotNull(next);
        assertEquals(GameAction.JUMP, next.ownerOf(KeyCode.SPACE));
        // Re-binding the same slot to its current key is a no-op, not a conflict.
        assertNotNull(next.withBinding(GameAction.JUMP, 0, KeyCode.SPACE));
    }

    @Test
    void conflictingBindingsInFileAreDiscarded() throws IOException {
        SettingsRepository repo = repo();
        // SLIDE tries to steal LEFT (MOVE_LEFT's primary): discarded, defaults kept.
        Files.writeString(repo.settingsFile(),
                "{\"schemaVersion\":1,\"keyBindings\":{\"SLIDE\":[\"LEFT\",\"S\"]}}",
                StandardCharsets.UTF_8);

        GameSettings s = repo.load();
        assertEquals(GameAction.MOVE_LEFT, s.keyBindings.ownerOf(KeyCode.LEFT));
        assertEquals(List.of(KeyCode.DOWN, KeyCode.S), s.keyBindings.keysFor(GameAction.SLIDE));
    }
}
