package com.ycom.account;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PasswordHasherTest {

    @Test
    void hashThenVerifyRoundTrip() {
        String stored = PasswordHasher.hash("secret123");
        assertTrue(PasswordHasher.verify("secret123", stored));
    }

    @Test
    void wrongPasswordFailsVerification() {
        String stored = PasswordHasher.hash("secret123");
        assertFalse(PasswordHasher.verify("secret124", stored));
    }

    @Test
    void samePasswordProducesDifferentHashesThanksToSalt() {
        assertNotEquals(PasswordHasher.hash("secret123"), PasswordHasher.hash("secret123"));
    }

    @Test
    void hashedFormatIsRecognized() {
        assertTrue(PasswordHasher.isHashed(PasswordHasher.hash("abcdef")));
        assertFalse(PasswordHasher.isHashed("abcdef"));
        assertFalse(PasswordHasher.isHashed(null));
        assertFalse(PasswordHasher.isHashed(""));
    }

    @Test
    void hashContainsNoSemicolonForAccountFileFormat() {
        String stored = PasswordHasher.hash("secret123");
        assertFalse(stored.contains(";"));
        assertFalse(stored.contains("\n"));
    }

    @Test
    void verifyRejectsMalformedStoredValues() {
        assertFalse(PasswordHasher.verify("x", "pbkdf2$notanumber$AA$AA"));
        assertFalse(PasswordHasher.verify("x", "pbkdf2$65536$AA"));
        assertFalse(PasswordHasher.verify("x", "plaintext"));
        assertFalse(PasswordHasher.verify(null, PasswordHasher.hash("x")));
    }
}
