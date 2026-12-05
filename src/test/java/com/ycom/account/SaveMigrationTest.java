package com.ycom.account;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SaveMigrationTest {

    private Path dir;
    private SaveMigration migration;

    @BeforeEach
    void setUp() throws Exception {
        dir = Paths.get("target", "save-migration-" + System.nanoTime()).toAbsolutePath();
        Files.createDirectories(dir);
        migration = new SaveMigration(dir);
    }

    private void writeLegacy(String... lines) throws Exception {
        Files.write(migration.legacyFile(), List.of(lines), StandardCharsets.UTF_8);
    }

    @Test
    void migratesEightFieldLegacyLineWithAllFields() throws Exception {
        writeLegacy("alice;somehash;120;2;4200;cheryl;cheryl;1");

        assertTrue(migration.migrateIfNeeded());
        assertTrue(Files.exists(migration.jsonFile()), "accounts.json must be created");
        assertFalse(Files.exists(migration.legacyFile()), "accounts.dat must be moved aside");
        assertTrue(Files.exists(dir.resolve("accounts.dat.migrated")),
                "original file must survive as backup");

        List<Account> accounts = migration.loadAccounts();
        assertEquals(1, accounts.size());
        Account a = accounts.get(0);
        assertEquals("alice", a.getUsername());
        assertEquals(120, a.getCoins());
        assertEquals(2, a.getCapsules());
        assertEquals(4200, a.getHighScore());
        assertTrue(a.ownsSkin("cheryl"));
        assertEquals("cheryl", a.getSelectedSkinId());
        assertEquals(1, a.getHeadStarts());
    }

    @Test
    void migratesFourAndFiveFieldLegacyLinesWithDefaults() throws Exception {
        writeLegacy("old4;pw4444;10;1", "old5;pw5555;20;2;300");

        assertTrue(migration.migrateIfNeeded());
        List<Account> accounts = migration.loadAccounts();
        assertEquals(2, accounts.size());

        Account four = accounts.get(0);
        assertEquals("old4", four.getUsername());
        assertEquals(0, four.getHighScore(), "4-field line has no high score");
        assertEquals(PlayerSkin.CLASSIC.id(), four.getSelectedSkinId());
        assertEquals(0, four.getHeadStarts());

        Account five = accounts.get(1);
        assertEquals(300, five.getHighScore());
        assertEquals(PlayerSkin.CLASSIC.id(), five.getSelectedSkinId());
        assertEquals(0, five.getHeadStarts());
    }

    @Test
    void plaintextPasswordSurvivesMigrationVerbatim() throws Exception {
        writeLegacy("legacyuser;oldplaintext;50;1;900");

        assertTrue(migration.migrateIfNeeded());
        Account a = migration.loadAccounts().get(0);
        assertEquals("oldplaintext", a.getPasswordHash(),
                "migration must never rewrite credentials");
        assertFalse(PasswordHasher.isHashed(a.getPasswordHash()));
        assertTrue(a.checkPassword("oldplaintext"));
    }

    @Test
    void hashedPasswordSurvivesMigrationVerbatim() throws Exception {
        String hash = PasswordHasher.hash("secret123");
        writeLegacy("alice;" + hash + ";0;0;0");

        assertTrue(migration.migrateIfNeeded());
        Account a = migration.loadAccounts().get(0);
        assertEquals(hash, a.getPasswordHash());
        assertTrue(a.checkPassword("secret123"));
    }

    @Test
    void migrationIsIdempotentAndNeverOverwritesNewerJson() throws Exception {
        writeLegacy("alice;somehash;120;2;4200;;classic;0");
        assertTrue(migration.migrateIfNeeded());
        assertFalse(migration.migrateIfNeeded(), "second run must be a no-op");

        // A stale legacy file reappearing must not clobber the JSON store.
        writeLegacy("intruder;otherhash;0;0;0");
        assertFalse(migration.migrateIfNeeded());
        List<Account> accounts = migration.loadAccounts();
        assertEquals(1, accounts.size());
        assertEquals("alice", accounts.get(0).getUsername());
    }

    @Test
    void malformedLegacyLinesAreSkipped() throws Exception {
        writeLegacy(
                "broken-line-without-fields",
                "alice;hash;notanumber;0;0",
                "bob;hash;1;2;3",
                "");

        assertTrue(migration.migrateIfNeeded());
        List<Account> accounts = migration.loadAccounts();
        assertEquals(1, accounts.size());
        assertEquals("bob", accounts.get(0).getUsername());
    }

    @Test
    void saveKeepsBackupOfPreviousStoreAndLeavesNoTempFile() throws Exception {
        Account first = new Account("alice", "hash1", 10, 0, 0);
        migration.saveAccounts(List.of(first));

        Account second = new Account("alice", "hash1", 999, 0, 0);
        migration.saveAccounts(List.of(second));

        assertEquals(999, migration.loadAccounts().get(0).getCoins());
        Path backup = dir.resolve("accounts.json.bak");
        assertTrue(Files.exists(backup), "previous store must be backed up");
        assertTrue(Files.readString(backup, StandardCharsets.UTF_8).contains("10"),
                "backup must hold the previous state");
        assertFalse(Files.exists(dir.resolve("accounts.json.tmp")),
                "atomic write must not leave a temp file");
    }

    @Test
    void corruptJsonIsBackedUpAndLoadsEmpty() throws Exception {
        Files.writeString(migration.jsonFile(), "{not valid json", StandardCharsets.UTF_8);

        assertTrue(migration.loadAccounts().isEmpty());
        assertFalse(Files.exists(migration.jsonFile()), "corrupt store must be moved aside");
        assertTrue(Files.exists(dir.resolve("accounts.json.corrupt")));
    }

    @Test
    void roundTripPreservesSkinsWalletAndHeadStarts() throws Exception {
        Account acc = new Account("dana", PasswordHasher.hash("secret123"), 500, 3, 7777);
        acc.unlockSkin(PlayerSkin.CHERYL.id());
        acc.setSelectedSkinId(PlayerSkin.CHERYL.id());
        acc.addHeadStarts(2);
        migration.saveAccounts(List.of(acc));

        Account reloaded = migration.loadAccounts().get(0);
        assertEquals("dana", reloaded.getUsername());
        assertEquals(500, reloaded.getCoins());
        assertEquals(3, reloaded.getCapsules());
        assertEquals(7777, reloaded.getHighScore());
        assertTrue(reloaded.ownsSkin(PlayerSkin.CHERYL.id()));
        assertEquals(PlayerSkin.CHERYL.id(), reloaded.getSelectedSkinId());
        assertEquals(2, reloaded.getHeadStarts());
        assertTrue(reloaded.checkPassword("secret123"));
    }

    @Test
    void v1AccountsJsonLoadsWithZeroEndlessStatsAndUpgradesOnSave() throws Exception {
        String v1Json = """
                {
                  "schemaVersion": 1,
                  "accounts": [
                    {
                      "username": "legacyv1",
                      "passwordHash": "hashv1",
                      "coins": 80,
                      "capsules": 1,
                      "highScore": 6400,
                      "ownedSkins": [],
                      "selectedSkin": "classic",
                      "headStarts": 0
                    }
                  ]
                }
                """;
        Files.writeString(migration.jsonFile(), v1Json, StandardCharsets.UTF_8);

        List<Account> loaded = migration.loadAccounts();
        assertEquals(1, loaded.size());
        Account a = loaded.get(0);
        assertEquals(6400, a.getHighScore());
        assertEquals(0, a.getEndlessHighScore());
        assertEquals(0, a.getEndlessBestDistance());
        assertEquals(0, a.getEndlessBestTimeSeconds());

        a.tryUpdateEndlessHighScore(12345);
        a.tryUpdateEndlessBestDistance(4200);
        a.tryUpdateEndlessBestTimeSeconds(185);
        migration.saveAccounts(List.of(a));

        Account upgraded = migration.loadAccounts().get(0);
        assertEquals(12345, upgraded.getEndlessHighScore());
        assertEquals(4200, upgraded.getEndlessBestDistance());
        assertEquals(185, upgraded.getEndlessBestTimeSeconds());
    }
}
