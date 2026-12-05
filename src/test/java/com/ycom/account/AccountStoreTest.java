package com.ycom.account;

import com.ycom.util.Json;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountStoreTest {

    private static final Path DATA_DIR;

    static {
        // Must be set before AccountStore is first loaded so the store
        // writes into target/ instead of the real user home.
        DATA_DIR = Paths.get("target", "test-data-" + System.nanoTime()).toAbsolutePath();
        System.setProperty("ycom.data.dir", DATA_DIR.toString());
    }

    @BeforeEach
    void resetStore() throws Exception {
        Files.createDirectories(DATA_DIR);
        Files.deleteIfExists(DATA_DIR.resolve("accounts.dat"));
        Files.deleteIfExists(DATA_DIR.resolve("accounts.dat.bak"));
        Files.deleteIfExists(DATA_DIR.resolve("accounts.dat.migrated"));
        Files.deleteIfExists(DATA_DIR.resolve("accounts.json"));
        Files.deleteIfExists(DATA_DIR.resolve("accounts.json.bak"));
        AccountStore.load();
    }

    /** Reads {@code passwordHash} for {@code username} straight from accounts.json. */
    private static String storedHash(String username) throws Exception {
        Map<String, Object> root = Json.parseObject(
                Files.readString(DATA_DIR.resolve("accounts.json")));
        for (Object entry : Json.getList(root, "accounts")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> obj = (Map<String, Object>) entry;
            if (username.equals(Json.getString(obj, "username", null))) {
                return Json.getString(obj, "passwordHash", null);
            }
        }
        return null;
    }

    @Test
    void registerStoresHashedPasswordNotPlaintext() throws Exception {
        AccountStore.register("alice", "secret123");
        String hash = storedHash("alice");
        assertNotNull(hash);
        assertTrue(PasswordHasher.isHashed(hash), "password must be stored hashed");
        assertNotEquals("secret123", hash);
    }

    @Test
    void authenticateSucceedsWithCorrectPassword() {
        AccountStore.register("alice", "secret123");
        assertNotNull(AccountStore.authenticate("alice", "secret123"));
    }

    @Test
    void authenticateFailsWithWrongPasswordOrUnknownUser() {
        AccountStore.register("alice", "secret123");
        assertNull(AccountStore.authenticate("alice", "wrongpass"));
        assertNull(AccountStore.authenticate("nobody", "secret123"));
    }

    @Test
    void duplicateRegistrationRejected() {
        AccountStore.register("alice", "secret123");
        assertThrows(IllegalStateException.class, () -> AccountStore.register("alice", "other456"));
    }

    @Test
    void usernameAndPasswordValidationRules() {
        assertThrows(IllegalArgumentException.class, () -> AccountStore.register("ab", "secret123"));
        assertThrows(IllegalArgumentException.class, () -> AccountStore.register("a".repeat(17), "secret123"));
        assertThrows(IllegalArgumentException.class, () -> AccountStore.register("bad;name", "secret123"));
        assertThrows(IllegalArgumentException.class, () -> AccountStore.register("alice", "short"));
        assertThrows(IllegalArgumentException.class, () -> AccountStore.register("alice", "p".repeat(33)));
    }

    @Test
    void legacyPlaintextRecordStillAuthenticatesAndIsUpgraded() throws Exception {
        Files.write(DATA_DIR.resolve("accounts.dat"),
                List.of("legacyuser;oldplaintext;50;1;900"));
        AccountStore.load();

        Account acc = AccountStore.authenticate("legacyuser", "oldplaintext");
        assertNotNull(acc, "legacy plaintext account must still log in");
        assertEquals(50, acc.getCoins());

        String storedHash = storedHash("legacyuser");
        assertTrue(PasswordHasher.isHashed(storedHash), "legacy record must be migrated to hash");
        assertNotNull(AccountStore.authenticate("legacyuser", "oldplaintext"));
        assertNull(AccountStore.authenticate("legacyuser", "wrong"));
    }

    @Test
    void malformedLinesAreSkippedOnLoad() throws Exception {
        Files.write(DATA_DIR.resolve("accounts.dat"),
                List.of("broken-line-without-fields", "alice;hash;notanumber;0;0", "bob;h;1;2;3"));
        AccountStore.load();
        assertNull(AccountStore.authenticate("alice", "hash"));
        assertNotNull(AccountStore.authenticate("bob", "h"));
    }

    @Test
    void skinsAndHeadStartsPersistThroughSaveAndReload() throws Exception {
        Account acc = AccountStore.register("dana", "secret123");
        acc.addCoins(1000);
        acc.unlockSkin(PlayerSkin.CHERYL.id());
        acc.setSelectedSkinId(PlayerSkin.CHERYL.id());
        acc.addHeadStarts(2);
        AccountStore.save();
        AccountStore.load();

        Account reloaded = AccountStore.authenticate("dana", "secret123");
        assertNotNull(reloaded);
        assertTrue(reloaded.ownsSkin(PlayerSkin.CHERYL.id()));
        assertEquals(PlayerSkin.CHERYL.id(), reloaded.getSelectedSkinId());
        assertEquals(2, reloaded.getHeadStarts());
        assertTrue(reloaded.ownsSkin(PlayerSkin.CLASSIC.id()), "classic is always owned");
    }

    @Test
    void legacyFiveFieldRecordLoadsWithDefaultSkinState() throws Exception {
        Files.write(DATA_DIR.resolve("accounts.dat"),
                List.of("legacyuser;oldplaintext;50;1;900"));
        AccountStore.load();

        Account acc = AccountStore.authenticate("legacyuser", "oldplaintext");
        assertNotNull(acc);
        assertEquals(PlayerSkin.CLASSIC.id(), acc.getSelectedSkinId());
        assertEquals(0, acc.getHeadStarts());
    }

    @Test
    void highScorePersistsThroughSaveAndReload() throws Exception {
        Account acc = AccountStore.register("carol", "secret123");
        acc.tryUpdateHighScore(4200);
        acc.addCoins(77);
        AccountStore.save();
        AccountStore.load();

        Account reloaded = AccountStore.authenticate("carol", "secret123");
        assertNotNull(reloaded);
        assertEquals(4200, reloaded.getHighScore());
        assertEquals(77, reloaded.getCoins());
    }

    @Test
    void endlessStatsPersistAndRankIndependentlyFromTargetRun() {
        Account alice = AccountStore.register("alice", "secret123");
        alice.tryUpdateHighScore(9999);
        alice.tryUpdateEndlessHighScore(5000);
        alice.tryUpdateEndlessBestDistance(1800);
        alice.tryUpdateEndlessBestTimeSeconds(95);

        Account bob = AccountStore.register("bob", "secret123");
        bob.tryUpdateEndlessHighScore(8200);
        bob.tryUpdateEndlessBestDistance(3100);
        bob.tryUpdateEndlessBestTimeSeconds(160);

        Account carol = AccountStore.register("carol", "secret123");
        carol.tryUpdateEndlessHighScore(8200);
        carol.tryUpdateEndlessBestDistance(3400);
        carol.tryUpdateEndlessBestTimeSeconds(150);

        AccountStore.save();
        AccountStore.load();

        List<Account> endlessTop = AccountStore.topByEndlessHighScore(10);
        assertEquals(3, endlessTop.size());
        assertEquals("carol", endlessTop.get(0).getUsername());
        assertEquals("bob", endlessTop.get(1).getUsername());
        assertEquals("alice", endlessTop.get(2).getUsername());

        List<Account> targetTop = AccountStore.topByHighScore(10);
        assertEquals(1, targetTop.size());
        assertEquals("alice", targetTop.get(0).getUsername());

        Account reloadedBob = AccountStore.authenticate("bob", "secret123");
        assertNotNull(reloadedBob);
        assertEquals(0, reloadedBob.getHighScore());
        assertEquals(8200, reloadedBob.getEndlessHighScore());
        assertEquals(3100, reloadedBob.getEndlessBestDistance());
        assertEquals(160, reloadedBob.getEndlessBestTimeSeconds());
    }

    @Test
    void playerProfileSettleEndlessRunUpdatesEndlessOnly() {
        Account acc = AccountStore.register("dana", "secret123");
        Session.login(acc);
        try {
            PlayerProfile profile = new PlayerProfile();
            PlayerProfile.RunSettlement first = profile.settleEndlessRun(4500, 1200, 75, 120, 2);
            assertTrue(first.newHighScore());
            assertTrue(first.newDistanceRecord());
            assertTrue(first.newTimeRecord());
            assertEquals(0, profile.highScore(), "endless settlement must not alter target high score");
            assertEquals(4500, profile.endlessHighScore());
            assertEquals(1200, profile.endlessBestDistance());
            assertEquals(75, profile.endlessBestTimeSeconds());
        } finally {
            Session.logout();
        }
    }
}
