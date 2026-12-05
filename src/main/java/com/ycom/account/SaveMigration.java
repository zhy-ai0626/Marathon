package com.ycom.account;

import com.ycom.util.Json;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Versioned JSON persistence for accounts, plus the one-time migration
 * from the legacy semicolon-delimited {@code accounts.dat}.
 *
 * <p>The store lives in {@code accounts.json} (schemaVersion {@value
 * #SCHEMA_VERSION}) in the game data directory. On first load after
 * upgrading, an existing {@code accounts.dat} is parsed with the same
 * tolerance as before (4/5/8-field lines, malformed lines skipped),
 * written out as JSON and renamed to {@code accounts.dat.migrated} so the
 * original bytes survive as a backup. Password hashes — and legacy
 * plaintext passwords, which are upgraded to PBKDF2 on the next login —
 * are carried over verbatim; migration never touches credentials.
 *
 * <p>The migration is idempotent: once {@code accounts.json} exists it is
 * never overwritten by a re-run, so a newer JSON store always wins over a
 * stale legacy file. Saves are atomic (temp file, fsync, rename) and copy
 * the previous JSON to {@code accounts.json.bak} first; an unparseable
 * store is moved aside to {@code accounts.json.corrupt} instead of
 * crashing the game.
 */
public final class SaveMigration {

    public static final int SCHEMA_VERSION = 2;
    static final String JSON_FILE = "accounts.json";
    static final String JSON_BACKUP = "accounts.json.bak";
    static final String JSON_CORRUPT = "accounts.json.corrupt";
    static final String LEGACY_FILE = "accounts.dat";
    static final String LEGACY_MIGRATED = "accounts.dat.migrated";

    private final Path dir;

    public SaveMigration(Path dir) {
        this.dir = dir;
    }

    public Path jsonFile() {
        return dir.resolve(JSON_FILE);
    }

    public Path legacyFile() {
        return dir.resolve(LEGACY_FILE);
    }

    /**
     * Converts {@code accounts.dat} to {@code accounts.json} if — and only
     * if — the JSON store does not exist yet. Returns whether a migration
     * actually ran.
     */
    public boolean migrateIfNeeded() {
        Path json = jsonFile();
        Path legacy = legacyFile();
        if (Files.exists(json) || !Files.exists(legacy)) {
            return false;
        }
        try {
            List<Account> accounts = parseLegacyLines(
                    Files.readAllLines(legacy, StandardCharsets.UTF_8));
            writeAtomically(accounts);
            Files.move(legacy, dir.resolve(LEGACY_MIGRATED),
                    StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException ex) {
            System.err.println("SaveMigration: migration failed - " + ex.getMessage());
            return false;
        }
    }

    /**
     * Loads all accounts from {@code accounts.json}. Missing file yields an
     * empty list; an unparseable file is backed up to
     * {@code accounts.json.corrupt} and likewise yields an empty list.
     */
    public List<Account> loadAccounts() {
        Path json = jsonFile();
        if (!Files.exists(json)) {
            return List.of();
        }
        try {
            Map<String, Object> root =
                    Json.parseObject(Files.readString(json, StandardCharsets.UTF_8));
            int schema = Json.getInt(root, "schemaVersion", 1);
            if (schema > SCHEMA_VERSION) {
                System.err.println("SaveMigration: accounts.json has newer schemaVersion "
                        + schema + " > " + SCHEMA_VERSION + "; loading known fields only");
            }
            List<Object> entries = Json.getList(root, "accounts");
            if (entries == null) {
                return List.of();
            }
            List<Account> accounts = new ArrayList<>(entries.size());
            for (Object entry : entries) {
                if (entry instanceof Map<?, ?> map) {
                    @SuppressWarnings("unchecked")
                    Account acc = fromJson((Map<String, Object>) map);
                    if (acc != null) {
                        accounts.add(acc);
                    }
                }
            }
            return accounts;
        } catch (IOException | IllegalArgumentException ex) {
            System.err.println("SaveMigration: accounts.json unreadable ("
                    + ex.getMessage() + "); backing up to " + JSON_CORRUPT);
            try {
                Files.move(json, dir.resolve(JSON_CORRUPT),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moveEx) {
                System.err.println("SaveMigration: backup failed - " + moveEx.getMessage());
            }
            return List.of();
        }
    }

    /** Backs up the current JSON store, then atomically replaces it. */
    public void saveAccounts(Collection<Account> accounts) {
        try {
            Files.createDirectories(dir);
            Path json = jsonFile();
            if (Files.exists(json)) {
                Files.copy(json, dir.resolve(JSON_BACKUP), StandardCopyOption.REPLACE_EXISTING);
            }
            writeAtomically(accounts);
        } catch (IOException ex) {
            System.err.println("SaveMigration: save failed - " + ex.getMessage());
        }
    }

    private void writeAtomically(Collection<Account> accounts) throws IOException {
        Files.createDirectories(dir);
        Path tmp = dir.resolve(JSON_FILE + ".tmp");
        byte[] bytes = Json.write(toJson(accounts)).getBytes(StandardCharsets.UTF_8);
        try (FileChannel ch = FileChannel.open(tmp,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            ch.write(ByteBuffer.wrap(bytes));
            ch.force(true);
        }
        try {
            Files.move(tmp, jsonFile(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ex) {
            Files.move(tmp, jsonFile(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * Parses legacy {@code accounts.dat} lines: 8 fields
     * {@code username;passwordHash;coins;capsules;highScore;ownedSkins;selectedSkin;headStarts},
     * with 4/5-field lines from older versions tolerated and malformed
     * lines skipped. Passwords (hashed or plaintext) pass through untouched.
     */
    static List<Account> parseLegacyLines(List<String> lines) {
        List<Account> accounts = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(";", -1);
            if (parts.length != 4 && parts.length != 5 && parts.length != 8) {
                System.err.println("SaveMigration: skipped malformed line " + (i + 1));
                continue;
            }
            try {
                int high = parts.length >= 5 ? Integer.parseInt(parts[4]) : 0;
                Account acc = new Account(
                        parts[0],
                        parts[1],
                        Integer.parseInt(parts[2]),
                        Integer.parseInt(parts[3]),
                        high);
                if (parts.length == 8) {
                    acc.restoreExtras(parts[5], parts[6], Integer.parseInt(parts[7]));
                }
                accounts.add(acc);
            } catch (NumberFormatException ex) {
                System.err.println("SaveMigration: skipped line " + (i + 1) + " (bad number)");
            }
        }
        return accounts;
    }

    static Map<String, Object> toJson(Collection<Account> accounts) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", SCHEMA_VERSION);
        List<Object> entries = new ArrayList<>(accounts.size());
        for (Account a : accounts) {
            Map<String, Object> obj = new LinkedHashMap<>();
            obj.put("username", a.getUsername());
            obj.put("passwordHash", a.getPasswordHash());
            obj.put("coins", a.getCoins());
            obj.put("capsules", a.getCapsules());
            obj.put("highScore", a.getHighScore());
            obj.put("endlessHighScore", a.getEndlessHighScore());
            obj.put("endlessBestDistance", a.getEndlessBestDistance());
            obj.put("endlessBestTimeSeconds", a.getEndlessBestTimeSeconds());
            List<Object> skins = new ArrayList<>();
            String csv = a.ownedSkinsCsv();
            if (!csv.isEmpty()) {
                for (String id : csv.split(",")) {
                    skins.add(id);
                }
            }
            obj.put("ownedSkins", skins);
            obj.put("selectedSkin", a.getSelectedSkinId());
            obj.put("headStarts", a.getHeadStarts());
            entries.add(obj);
        }
        root.put("accounts", entries);
        return root;
    }

    private static Account fromJson(Map<String, Object> obj) {
        String username = Json.getString(obj, "username", null);
        String passwordHash = Json.getString(obj, "passwordHash", null);
        if (username == null || username.isBlank() || passwordHash == null) {
            System.err.println("SaveMigration: skipped account entry without credentials");
            return null;
        }
        Account acc = new Account(
                username,
                passwordHash,
                Json.getInt(obj, "coins", 0),
                Json.getInt(obj, "capsules", 0),
                Json.getInt(obj, "highScore", 0));
        List<Object> skins = Json.getList(obj, "ownedSkins");
        StringBuilder csv = new StringBuilder();
        if (skins != null) {
            for (Object s : skins) {
                if (s instanceof String id && !id.isBlank()) {
                    if (csv.length() > 0) csv.append(',');
                    csv.append(id);
                }
            }
        }
        acc.restoreExtras(csv.toString(),
                Json.getString(obj, "selectedSkin", PlayerSkin.CLASSIC.id()),
                Json.getInt(obj, "headStarts", 0));
        acc.restoreEndlessStats(
                Json.getInt(obj, "endlessHighScore", 0),
                Json.getInt(obj, "endlessBestDistance", 0),
                Json.getInt(obj, "endlessBestTimeSeconds", 0));
        return acc;
    }
}
