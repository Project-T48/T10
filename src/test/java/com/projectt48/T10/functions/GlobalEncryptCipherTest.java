package com.projectt48.T10.functions;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Reversible encryption for secrets T10 must be able to read back (TOTP secrets, OIDC client
 * secrets) — as opposed to PasswordHasher's one-way hashing.
 * <p>
 * The property worth guarding is the physical key/ciphertext separation: GlobalEncrypt embeds the
 * symmetric key in the same model as the ciphertext by default, and this class strips it into a
 * separate vault table before storing. If that ever regressed, leaking the business table alone
 * (confUserRealm.twoFactorSecret, confOidcProvider.clientSecret) would be enough to decrypt
 * everything.
 */
class GlobalEncryptCipherTest extends DatabaseTestBase {

    private static final String SECRET = "JBSWY3DPEHPK3PXP"; // forme d'un secret TOTP

    @Test
    @DisplayName("An encrypted value decrypts back to the original")
    void encryptDecryptRoundTrip() {
        String blob = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);

        assertEquals(SECRET, GlobalEncryptCipher.decrypt(dbManager, blob));
    }

    @Test
    @DisplayName("The stored blob never contains the plaintext")
    void blobNeverContainsPlaintext() {
        String blob = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);

        assertFalse(blob.contains(SECRET), "Le blob stocké ne doit pas contenir le secret en clair");
    }

    @Test
    @DisplayName("The stored blob alone cannot decrypt itself")
    void blobAloneCannotDecryptItself() {
        String blob = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);

        // The whole point of the vault: the key lives in confEncryptKeyVault, not in the blob.
        // Deleting the vault entry must render the blob undecryptable — proof the key really was
        // extracted rather than merely blanked in a copy.
        GlobalEncryptCipher.deleteVaultEntry(dbManager, blob);

        assertThrows(IllegalStateException.class, () -> GlobalEncryptCipher.decrypt(dbManager, blob),
                "Sans son entrée de coffre, le blob ne doit plus être déchiffrable");
    }

    @Test
    @DisplayName("The same value encrypted twice yields different blobs")
    void encryptionIsNotDeterministic() {
        String first = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        String second = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);

        // Identical ciphertexts would let anyone reading the table tell which users share a
        // secret, without decrypting anything.
        assertNotEquals(first, second);
        assertEquals(SECRET, GlobalEncryptCipher.decrypt(dbManager, first));
        assertEquals(SECRET, GlobalEncryptCipher.decrypt(dbManager, second));
    }

    @Test
    @DisplayName("Null passes through untouched in both directions")
    void nullPassesThrough() {
        // Callers store a null twoFactorSecret for accounts without 2FA — that must not throw.
        assertNull(GlobalEncryptCipher.encrypt(dbManager, null,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES));
        assertNull(GlobalEncryptCipher.decrypt(dbManager, null));
    }

    @Test
    @DisplayName("Deleting a vault entry twice is harmless")
    void deletingVaultEntryTwiceIsHarmless() {
        String blob = GlobalEncryptCipher.encrypt(dbManager, SECRET,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);

        GlobalEncryptCipher.deleteVaultEntry(dbManager, blob);
        GlobalEncryptCipher.deleteVaultEntry(dbManager, blob);
        GlobalEncryptCipher.deleteVaultEntry(dbManager, null);
    }

    @Test
    @DisplayName("An unreadable blob is rejected rather than silently decrypted")
    void unreadableBlobIsRejected() {
        assertThrows(IllegalStateException.class,
                () -> GlobalEncryptCipher.decrypt(dbManager, "ceci n'est pas un blob"));
    }

    @Test
    @DisplayName("An empty value is refused: null is the convention for \"no secret\"")
    void emptyValueIsRefused() {
        // GlobalEncrypt itself rejects an empty plaintext. That is not a problem for T10 because
        // the codebase's convention is null, not "": disabling 2FA calls
        // Otp.updateTwoFactorSecret(realmId, idUser, null) (see OtpDisablePartOne), and
        // encrypt() short-circuits null before reaching the library. This test pins that
        // convention down — a future caller passing "" to mean "no secret" would throw at
        // runtime instead of storing an absent value.
        assertThrows(IllegalArgumentException.class, () -> GlobalEncryptCipher.encrypt(dbManager, "",
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES));

        assertNull(GlobalEncryptCipher.encrypt(dbManager, null,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES),
                "null doit rester la façon d'exprimer l'absence de secret");
    }
}
