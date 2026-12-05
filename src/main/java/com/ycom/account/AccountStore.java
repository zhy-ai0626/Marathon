package com.ycom.account;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * File-backed registry of all {@link Account}s.
 *
 * <p>Persists accounts in the versioned JSON store {@code accounts.json}
 * (in {@code ~/.marathon_runner}, overridable via the {@code ycom.data.dir}
 * system property). Loading first runs {@link SaveMigration}, which
 * converts a legacy semicolon-delimited {@code accounts.dat} (4/5/8-field
 * lines, plaintext passwords upgraded to PBKDF2 on first successful
 * login) into JSON exactly once. Saves are atomic and keep a {@code .bak}
 * backup. Also enforces the username/password validation rules used at
 * registration.
 */
public class AccountStore {
    public static final int MIN_USERNAME = 3;
    public static final int MAX_USERNAME = 16;
    public static final int MIN_PASSWORD = 6;
    public static final int MAX_PASSWORD = 32;

    private static final Path DIR = resolveDataDir();
    private static final SaveMigration SAVE_FILE = new SaveMigration(DIR);
    private static final Path LAST_USER_FILE = DIR.resolve("last_user.txt");

    private static final Map<String, Account> accounts = new LinkedHashMap<>();
    private static boolean loaded = false;

    private static Path resolveDataDir() {
        String override = System.getProperty("ycom.data.dir");
        if (override != null && !override.isBlank()) {
            return Paths.get(override);
        }
        return Paths.get(System.getProperty("user.home"), ".marathon_runner");
    }

    public static synchronized void load() {
        accounts.clear();
        loaded = true;
        SAVE_FILE.migrateIfNeeded();
        for (Account acc : SAVE_FILE.loadAccounts()) {
            accounts.put(acc.getUsername(), acc);
        }
    }

    public static synchronized Account register(String username, String password) {
        ensureLoaded();
        validateUsername(username);
        validatePassword(password);
        if (accounts.containsKey(username)) {
            throw new IllegalStateException("DUPLICATE");
        }
        Account acc = new Account(username, PasswordHasher.hash(password), 0, 0, 0);
        accounts.put(username, acc);
        save();
        return acc;
    }

    public static synchronized Account authenticate(String username, String password) {
        ensureLoaded();
        Account acc = accounts.get(username);
        if (acc == null || !acc.checkPassword(password)) {
            return null;
        }
        if (acc.hasLegacyPassword()) {
            // Transparently migrate plaintext records from older versions.
            acc.upgradePasswordHash(PasswordHasher.hash(password));
            save();
        }
        return acc;
    }

    public static synchronized void save() {
        SAVE_FILE.saveAccounts(accounts.values());
    }

    public static synchronized void saveLastUsername(String username) {
        try {
            Files.createDirectories(DIR);
            Files.write(LAST_USER_FILE, (username == null ? "" : username).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            System.err.println("AccountStore: saveLastUsername failed - " + ex.getMessage());
        }
    }

    public static synchronized String loadLastUsername() {
        if (!Files.exists(LAST_USER_FILE)) return "";
        try {
            String s = new String(Files.readAllBytes(LAST_USER_FILE), StandardCharsets.UTF_8).trim();
            return s;
        } catch (IOException ex) {
            return "";
        }
    }

    /** The best {@code limit} accounts by high score (descending), zero-score accounts excluded. */
    public static synchronized List<Account> topByHighScore(int limit) {
        ensureLoaded();
        return accounts.values().stream()
                .filter(a -> a.getHighScore() > 0)
                .sorted(Comparator.comparingInt(Account::getHighScore).reversed())
                .limit(limit)
                .toList();
    }

    /** The best {@code limit} accounts in Endless mode (score, then distance, then survival time). */
    public static synchronized List<Account> topByEndlessHighScore(int limit) {
        ensureLoaded();
        return accounts.values().stream()
                .filter(a -> a.getEndlessHighScore() > 0)
                .sorted(Comparator.comparingInt(Account::getEndlessHighScore)
                        .thenComparingInt(Account::getEndlessBestDistance)
                        .thenComparingInt(Account::getEndlessBestTimeSeconds)
                        .reversed())
                .limit(limit)
                .toList();
    }

    private static void ensureLoaded() {
        if (!loaded) load();
    }

    private static void validateUsername(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("EMPTY");
        if (s.length() < MIN_USERNAME) throw new IllegalArgumentException("USER_SHORT");
        if (s.length() > MAX_USERNAME) throw new IllegalArgumentException("TOO_LONG");
        if (s.indexOf(';') >= 0 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            throw new IllegalArgumentException("BAD_CHAR");
        }
    }

    private static void validatePassword(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("EMPTY");
        if (s.length() < MIN_PASSWORD) throw new IllegalArgumentException("SHORT");
        if (s.length() > MAX_PASSWORD) throw new IllegalArgumentException("TOO_LONG");
    }
}
