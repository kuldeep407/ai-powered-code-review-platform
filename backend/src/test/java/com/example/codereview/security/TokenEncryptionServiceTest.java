package com.example.codereview.security;

import org.junit.jupiter.api.Test;

import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class TokenEncryptionServiceTest {

    @Test
    void encryptAndDecryptRoundTripWithPassphrase() {
        TokenEncryptionService service = new TokenEncryptionService("super-strong-passphrase-for-tests-123");
        service.init();

        String rawToken = "ghp_1234567890abcdefghijklmnopqrstuvwxyz";
        String encrypted1 = service.encrypt(rawToken);
        String encrypted2 = service.encrypt(rawToken);

        assertNotNull(encrypted1);
        assertTrue(encrypted1.startsWith("enc:v1:"));
        assertFalse(encrypted1.contains(rawToken));
        assertNotEquals(encrypted1, encrypted2, "Each encryption must use a fresh random IV");

        assertEquals(rawToken, service.decrypt(encrypted1));
        assertEquals(rawToken, service.decrypt(encrypted2));
    }

    @Test
    void encryptAndDecryptRoundTripWithBase64Key() {
        byte[] rawKey = new byte[32];
        for (int i = 0; i < 32; i++) {
            rawKey[i] = (byte) (i + 1);
        }
        String base64Key = Base64.getEncoder().encodeToString(rawKey);

        TokenEncryptionService service = new TokenEncryptionService(base64Key);
        service.init();

        String token = "github_pat_test_secret_token_987654321";
        String encrypted = service.encrypt(token);
        assertEquals(token, service.decrypt(encrypted));
    }

    @Test
    void rejectsTamperedOrUnencryptedTokens() {
        TokenEncryptionService service = new TokenEncryptionService("super-strong-passphrase-for-tests-123");
        service.init();

        String encrypted = service.encrypt("ghp_abcdef1234567890");
        String tampered = encrypted.substring(0, encrypted.length() - 4) + "AAAA";

        assertThrows(IllegalStateException.class, () -> service.decrypt(tampered));
        assertThrows(IllegalStateException.class, () -> service.decrypt("ghp_plaintext_token"));
    }

    @Test
    void rejectsMissingOrShortKey() {
        TokenEncryptionService empty = new TokenEncryptionService("");
        assertThrows(IllegalStateException.class, empty::init);

        TokenEncryptionService shortKey = new TokenEncryptionService("too-short");
        assertThrows(IllegalStateException.class, shortKey::init);
    }

    @Test
    void redactsSensitiveTokensInLogsAndErrors() {
        String msg = "Auth failed for Bearer ghp_abc1234567890XYZ and key gsk_live9876543210abc";
        String redacted = SensitiveDataMasker.redact(msg);
        assertFalse(redacted.contains("ghp_abc1234567890XYZ"));
        assertFalse(redacted.contains("gsk_live9876543210abc"));
        assertTrue(redacted.contains("[REDACTED]"));
    }
}
