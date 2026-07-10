package com.ycom.settings;

import com.ycom.util.Json;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Loads and stores {@code settings.json} in the game data directory
 * ({@code ~/.marathon_runner}, overridable via the {@code ycom.data.dir}
 * system property — same convention as {@code AccountStore}).
 *
 * <p>Writes are atomic: content goes to a temp file which is fsynced and then
 * moved over the target. A corrupt or unparseable file is backed up to
 * {@code settings.json.corrupt} and replaced by defaults. A file written by a
 * newer schema version is left untouched (loads as defaults, saving disabled)
 * so downgrading the game never destroys newer settings.
 */
public final class SettingsRepository {

    public static final int SCHEMA_VERSION = 1;
    private static final String FILE_NAME = "settings.json";

    private final Path dir;
    private volatile boolean writable = true;

    public SettingsRepository() {
        this(defaultDir());
    }

    public SettingsRepository(Path dir) {
        this.dir = dir;
    }

    private static Path defaultDir() {
        String override = System.getProperty("ycom.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".marathon_runner");
    }

    public Path settingsFile() {
        return dir.resolve(FILE_NAME);
    }

    public boolean isWritable() {
        return writable;
    }

    public GameSettings load() {
        Path file = settingsFile();
        if (!Files.exists(file)) {
            return GameSettings.defaults();
        }
        try {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> root = Json.parseObject(text);
            int schema = Json.getInt(root, "schemaVersion", 1);
            if (schema > SCHEMA_VERSION) {
                System.err.println("settings.json has newer schemaVersion " + schema
                        + " > " + SCHEMA_VERSION + "; using defaults, saving disabled");
                writable = false;
                return GameSettings.defaults();
            }
            return fromJson(root);
        } catch (IOException | IllegalArgumentException ex) {
            System.err.println("settings.json unreadable (" + ex.getMessage()
                    + "); backing up and using defaults");
            backupCorrupt(file);
            return GameSettings.defaults();
        }
    }

    public void save(GameSettings settings) {
        if (!writable) {
            return;
        }
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(FILE_NAME + ".tmp");
            byte[] bytes = Json.write(toJson(settings.sanitized())).getBytes(StandardCharsets.UTF_8);
            try (FileChannel ch = FileChannel.open(tmp,
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                    StandardOpenOption.TRUNCATE_EXISTING)) {
                ch.write(java.nio.ByteBuffer.wrap(bytes));
                ch.force(true);
            }
            try {
                Files.move(tmp, settingsFile(), StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(tmp, settingsFile(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            System.err.println("Failed to save settings: " + ex.getMessage());
        }
    }

    private void backupCorrupt(Path file) {
        try {
            Files.move(file, dir.resolve(FILE_NAME + ".corrupt"),
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            System.err.println("Failed to back up corrupt settings: " + ex.getMessage());
        }
    }

    static Map<String, Object> toJson(GameSettings s) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        root.put("masterVolume", s.masterVolume);
        root.put("bgmVolume", s.bgmVolume);
        root.put("sfxVolume", s.sfxVolume);
        root.put("showFps", s.showFps);
        root.put("debugOverlay", s.debugOverlay);
        root.put("fullscreen", s.fullscreen);
        root.put("uiScale", s.uiScale);
        root.put("screenShake", s.screenShake);
        root.put("colorBlindAssist", s.colorBlindAssist);
        root.put("tutorialCompleted", s.tutorialCompleted);
        root.put("selectedTheme", s.selectedTheme);
        root.put("keyBindings", s.keyBindings.toJson());
        return root;
    }

    static GameSettings fromJson(Map<String, Object> root) {
        GameSettings d = GameSettings.defaults();
        return new GameSettings(
                Json.getDouble(root, "masterVolume", d.masterVolume),
                Json.getDouble(root, "bgmVolume", d.bgmVolume),
                Json.getDouble(root, "sfxVolume", d.sfxVolume),
                Json.getBool(root, "showFps", d.showFps),
                Json.getBool(root, "debugOverlay", d.debugOverlay),
                Json.getBool(root, "fullscreen", d.fullscreen),
                Json.getDouble(root, "uiScale", d.uiScale),
                Json.getBool(root, "screenShake", d.screenShake),
                Json.getBool(root, "colorBlindAssist", d.colorBlindAssist),
                Json.getBool(root, "tutorialCompleted", d.tutorialCompleted),
                Json.getString(root, "selectedTheme", d.selectedTheme),
                KeyBindings.fromJson(Json.getObject(root, "keyBindings"))
        ).sanitized();
    }
}
