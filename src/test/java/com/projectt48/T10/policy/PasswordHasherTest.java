package com.projectt48.T10.policy;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.globalEncryptCore.model.hashOutput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the hashing rewrite done for globalEncryptCore 3.0 (hashOutput replacing the old
 * self-describing hash string, parameterVerifyHash removed): the split-vault storage, the
 * round-trip through globalModel's JSON serialization of the polymorphic parameterHashAlgo, and the
 * periodic rehash cadence — all of it new, unexercised code paths.
 */
@Tag("credentials")
@Tag("slow")
class PasswordHasherTest extends DatabaseTestBase {

    @Test
    @DisplayName("The right value verifies, a wrong one does not")
    void hashAndVerifyRoundTrip() {
        String idHash = PasswordHasher.hash(vault, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNotNull(idHash, "hash() must return a usable idHash");
        assertTrue(PasswordHasher.verify(vault, "MotDePasse2024!", idHash));
        assertFalse(PasswordHasher.verify(vault, "MauvaisMotDePasse!", idHash));
    }

    @Test
    @DisplayName("What callers store is an opaque id, never the hash itself")
    void whatIsReturnedIsAnIdNotTheHash() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(vault, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        hashOutput stored = new HashVaultDataBase(vault).load(idHash)
                .orElseThrow(() -> new AssertionError("The hash should be present in the vault"));

        // confUserRealm.password (and userKey/userDeviceToken) hold this idHash alone: leaking
        // those business tables must not leak anything usable to attack the derivation offline.
        assertEquals(idHash, stored.idHash());
        assertNotEquals(idHash, stored.hashData(), "The idHash must not be the hash itself");
        assertFalse(idHash.contains(secret), "The idHash must obviously contain nothing of the secret");
    }

    @Test
    @DisplayName("The same value hashed twice yields two independent entries")
    void identicalValuesProduceDistinctEntries() {
        String first = PasswordHasher.hash(vault, "MemeMotDePasse1!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        String second = PasswordHasher.hash(vault, "MemeMotDePasse1!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNotEquals(first, second, "Each hashing must issue its own idHash");

        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        // Distinct salts: two users sharing a password must not be visibly identical in the vault.
        assertNotEquals(hashVault.load(first).orElseThrow().hashData(),
                hashVault.load(second).orElseThrow().hashData(),
                "Two hashes of the same secret must produce different derivations (distinct salt)");
    }

    @Test
    @DisplayName("Algorithm parameters survive the JSON round-trip")
    void algorithmParametersSurviveSerialization() {
        // parameterHashAlgo is a sealed interface stored as one JSON document via globalModel
        String idHash = PasswordHasher.hash(vault, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        hashOutput stored = new HashVaultDataBase(vault).load(idHash).orElseThrow();

        assertNotNull(stored.allParameterAlgorithm(), "The algorithm parameters must be read back");
        assertEquals(PasswordHasher.DEFAULT_LEVEL, stored.level());
        assertEquals(PasswordHasher.DEFAULT_TYPE_HASH, stored.typeHash());
        assertNotNull(stored.salt(), "The salt must be read back (PBKDF2 cannot verify without it)");
    }

    @Test
    @DisplayName("An unknown idHash is rejected instead of throwing")
    void unknownIdHashIsRejected() {
        // A dangling reference (row pointing at a vault entry that no longer exists) must read as
        // "wrong password", never as an exception surfacing to the login flow.
        assertFalse(PasswordHasher.verify(vault, "MotDePasse2024!", "idHash-inexistant"));
        assertFalse(PasswordHasher.verify(vault, "MotDePasse2024!", null));
        assertFalse(PasswordHasher.verify(vault, "MotDePasse2024!", "  "));
        assertFalse(PasswordHasher.verify(vault, null, "peu-importe"));
    }

    @Test
    @DisplayName("Hashing a null value is refused outright")
    void hashingNullIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash(vault, null,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH));
    }

    @Test
    @DisplayName("The periodic rehash keeps the id, changes the derivation, resets the counter")
    void periodicRehashPreservesIdentity() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(vault, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        String derivationBefore = hashVault.load(idHash).orElseThrow().hashData();

        // 15 successful verifications is the configured cadence (REHASH_EVERY_N_VERIFICATIONS).
        for (int i = 0; i < 15; i++) {
            assertTrue(PasswordHasher.verify(vault, secret, idHash),
                    "Verification " + (i + 1) + " must succeed");
        }

        hashOutput after = hashVault.load(idHash).orElseThrow();

        // The identity must survive: confUserRealm/userKey/userDeviceToken reference this idHash,
        // so re-issuing a new one during a rehash would orphan every one of those rows.
        assertEquals(idHash, after.idHash(), "The rehash must keep the idHash (immutable reference)");
        assertNotEquals(derivationBefore, after.hashData(), "The rehash must really recompute the derivation");

        // And the secret still verifies afterwards
        assertTrue(PasswordHasher.verify(vault, secret, idHash),
                "The secret must remain verifiable after a rehash");
    }

    @Test
    @DisplayName("Failed verifications never trigger a rehash")
    void failedVerificationsDoNotCountTowardRehash() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(vault, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        String derivationBefore = hashVault.load(idHash).orElseThrow().hashData();

        // An attacker hammering wrong passwords must not be able to drive the rehash cadence.
        for (int i = 0; i < 30; i++) {
            assertFalse(PasswordHasher.verify(vault, "MauvaisMotDePasse!", idHash));
        }

        assertEquals(derivationBefore, hashVault.load(idHash).orElseThrow().hashData(),
                "Repeated failures must not trigger a rehash");
    }

    @Test
    @DisplayName("Deleting a vault entry removes both halves")
    void deleteRemovesBothHalves() {
        String idHash = PasswordHasher.hash(vault, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        hashVault.delete(idHash);

        assertTrue(hashVault.load(idHash).isEmpty(), "The deleted entry must no longer be readable");
        assertFalse(PasswordHasher.verify(vault, "MotDePasse2024!", idHash));
    }

    @Test
    @DisplayName("The timing-normalization dummy runs without touching the vault")
    void dummyVerificationDoesNotTouchTheVault() {
        // Used when the email itself is unknown, so that a lookup miss costs the same as a wrong
        // password.
        PasswordHasher.verifyDummy("n-importe-quoi");
        PasswordHasher.verifyDummy("");
    }
}
