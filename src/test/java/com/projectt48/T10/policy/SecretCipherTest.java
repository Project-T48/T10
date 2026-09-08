package com.projectt48.T10.policy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Encrypts the database connection password before it travels as a System Property (see
 * AppLifecycleObserver). It is the one secret that cannot use GlobalEncryptCipher: that class
 * stores its keys in a database table, and this value is needed *to open* that database.
 */
class SecretCipherTest {

    private static final String PASSWORD = "MotDePasseDeLaBase2024!";

    @Test
    @DisplayName("An encrypted value decrypts back to the original")
    void roundTrip() {
        String encrypted = SecretCipher.encrypt(PASSWORD);
        assertEquals(PASSWORD, SecretCipher.decrypt(encrypted));
    }

    @Test
    @DisplayName("The encrypted form does not contain the plaintext")
    void encryptedFormHidesThePlaintext() {
        assertFalse(SecretCipher.encrypt(PASSWORD).contains(PASSWORD));
    }

    @Test
    @DisplayName("Decrypting an already-plaintext value returns it unchanged")
    void plaintextPassesThroughUnchanged() {
        // Documented contract relied upon by AppLifecycleObserver#decryptDbConfigPassword, which
        // is called on configs that may or may not have been through encrypt() — a host supplying
        // its DB password directly must keep working.
        assertEquals("mot-de-passe-en-clair", SecretCipher.decrypt("mot-de-passe-en-clair"));
    }

    @Test
    @DisplayName("Null is handled in both directions")
    void nullIsHandled() {
        assertNull(SecretCipher.encrypt(null));
        assertNull(SecretCipher.decrypt(null));
    }

    @Test
    @DisplayName("Encryption is stable across calls within one installation")
    void decryptionWorksAcrossCalls() {
        // The key is derived per installation, not per call: a value encrypted at startup must
        // still decrypt after a restart, otherwise the app locks itself out of its own database.
        String first = SecretCipher.encrypt(PASSWORD);
        String second = SecretCipher.encrypt(PASSWORD);

        assertEquals(PASSWORD, SecretCipher.decrypt(first));
        assertEquals(PASSWORD, SecretCipher.decrypt(second));
    }
}
