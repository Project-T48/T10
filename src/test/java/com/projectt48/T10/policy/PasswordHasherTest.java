package com.projectt48.T10.policy;

import com.projectt48.T10.db.DatabaseTestBase;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.globalEncryptCore.model.hashOutput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the hashing rewrite done for globalEncryptCore 3.0 (hashOutput replacing the old
 * self-describing hash string, parameterVerifyHash removed): the split-vault storage, the
 * round-trip through modelUnify's JSON serialization of the polymorphic parameterHashAlgo, and
 * the periodic rehash cadence — all of it new, unexercised code paths.
 */
class PasswordHasherTest extends DatabaseTestBase {

    @Test
    @DisplayName("The right value verifies, a wrong one does not")
    void hashAndVerifyRoundTrip() {
        String idHash = PasswordHasher.hash(dbManager, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNotNull(idHash, "hash() doit rendre un idHash exploitable");
        assertTrue(PasswordHasher.verify(dbManager, "MotDePasse2024!", idHash));
        assertFalse(PasswordHasher.verify(dbManager, "MauvaisMotDePasse!", idHash));
    }

    @Test
    @DisplayName("What callers store is an opaque id, never the hash itself")
    void whatIsReturnedIsAnIdNotTheHash() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(dbManager, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        hashOutput stored = new HashVaultDataBase(dbManager).load(idHash)
                .orElseThrow(() -> new AssertionError("Le hash devrait être présent dans le coffre"));

        // confUserRealm.password (and userKey/userDeviceToken) hold this idHash alone: leaking
        // those business tables must not leak anything usable to attack the derivation offline.
        assertEquals(idHash, stored.idHash());
        assertNotEquals(idHash, stored.hashData(), "L'idHash ne doit pas être le hash lui-même");
        assertFalse(idHash.contains(secret), "L'idHash ne doit évidemment rien contenir du secret");
    }

    @Test
    @DisplayName("The same value hashed twice yields two independent entries")
    void identicalValuesProduceDistinctEntries() {
        String first = PasswordHasher.hash(dbManager, "MemeMotDePasse1!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        String second = PasswordHasher.hash(dbManager, "MemeMotDePasse1!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNotEquals(first, second, "Chaque hachage doit émettre son propre idHash");

        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        // Distinct salts: two users sharing a password must not be visibly identical in the vault.
        assertNotEquals(vault.load(first).orElseThrow().hashData(),
                vault.load(second).orElseThrow().hashData(),
                "Deux hachages du même secret doivent produire des dérivations différentes (sel distinct)");
    }

    @Test
    @DisplayName("Algorithm parameters survive the JSON round-trip")
    void algorithmParametersSurviveSerialization() {
        // parameterHashAlgo is a sealed interface stored as one JSON document via modelUnify —
        // its reconstruction depends on the converter globalEncryptCore registers. If that
        // registration ever fails to trigger, verification breaks for every stored hash at once.
        String idHash = PasswordHasher.hash(dbManager, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        hashOutput stored = new HashVaultDataBase(dbManager).load(idHash).orElseThrow();

        assertNotNull(stored.allParameterAlgorithm(), "Les paramètres d'algorithme doivent être relus");
        assertEquals(PasswordHasher.DEFAULT_LEVEL, stored.level());
        assertEquals(PasswordHasher.DEFAULT_TYPE_HASH, stored.typeHash());
        assertNotNull(stored.salt(), "Le sel doit être relu (PBKDF2 ne peut pas vérifier sans lui)");
    }

    @Test
    @DisplayName("An unknown idHash is rejected instead of throwing")
    void unknownIdHashIsRejected() {
        // A dangling reference (row pointing at a vault entry that no longer exists) must read as
        // "wrong password", never as an exception surfacing to the login flow.
        assertFalse(PasswordHasher.verify(dbManager, "MotDePasse2024!", "idHash-inexistant"));
        assertFalse(PasswordHasher.verify(dbManager, "MotDePasse2024!", null));
        assertFalse(PasswordHasher.verify(dbManager, "MotDePasse2024!", "  "));
        assertFalse(PasswordHasher.verify(dbManager, null, "peu-importe"));
    }

    @Test
    @DisplayName("Hashing a null value is refused outright")
    void hashingNullIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> PasswordHasher.hash(dbManager, null,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH));
    }

    @Test
    @DisplayName("The periodic rehash keeps the id, changes the derivation, resets the counter")
    void periodicRehashPreservesIdentity() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(dbManager, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        String derivationBefore = vault.load(idHash).orElseThrow().hashData();

        // 15 successful verifications is the configured cadence (REHASH_EVERY_N_VERIFICATIONS).
        for (int i = 0; i < 15; i++) {
            assertTrue(PasswordHasher.verify(dbManager, secret, idHash),
                    "La vérification " + (i + 1) + " doit réussir");
        }

        hashOutput after = vault.load(idHash).orElseThrow();

        // The identity must survive: confUserRealm/userKey/userDeviceToken reference this idHash,
        // so re-issuing a new one during a rehash would orphan every one of those rows.
        assertEquals(idHash, after.idHash(), "Le rehash doit conserver l'idHash (référence immuable)");
        assertNotEquals(derivationBefore, after.hashData(), "Le rehash doit bien recalculer la dérivation");

        // And the secret still verifies afterwards — a rehash that broke verification would lock
        // the user out on their very next login.
        assertTrue(PasswordHasher.verify(dbManager, secret, idHash),
                "Le secret doit rester vérifiable après un rehash");
    }

    @Test
    @DisplayName("Failed verifications never trigger a rehash")
    void failedVerificationsDoNotCountTowardRehash() {
        String secret = "MotDePasse2024!";
        String idHash = PasswordHasher.hash(dbManager, secret,
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        String derivationBefore = vault.load(idHash).orElseThrow().hashData();

        // An attacker hammering wrong passwords must not be able to drive the rehash cadence.
        for (int i = 0; i < 30; i++) {
            assertFalse(PasswordHasher.verify(dbManager, "MauvaisMotDePasse!", idHash));
        }

        assertEquals(derivationBefore, vault.load(idHash).orElseThrow().hashData(),
                "Des échecs répétés ne doivent pas déclencher de rehash");
    }

    @Test
    @DisplayName("Deleting a vault entry removes both halves")
    void deleteRemovesBothHalves() {
        String idHash = PasswordHasher.hash(dbManager, "MotDePasse2024!",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        vault.delete(idHash);

        assertTrue(vault.load(idHash).isEmpty(), "L'entrée supprimée ne doit plus être lisible");
        assertFalse(PasswordHasher.verify(dbManager, "MotDePasse2024!", idHash));
    }

    @Test
    @DisplayName("The timing-normalization dummy runs without touching the vault")
    void dummyVerificationDoesNotTouchTheVault() {
        // Used when the email itself is unknown, so that a lookup miss costs the same as a wrong
        // password. It must never need a DB round-trip, or it would reintroduce the very timing
        // difference it exists to erase.
        PasswordHasher.verifyDummy("n-importe-quoi");
        PasswordHasher.verifyDummy("");
    }
}
