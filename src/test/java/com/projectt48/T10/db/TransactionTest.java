package com.projectt48.T10.db;

import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.globalEncryptCore.model.hashOutput;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What is written together is kept whole, or not at all. */
@Tag("db")
class TransactionTest extends DatabaseTestBase {

    private static final String COUNT = "SELECT COUNT(*) AS total FROM confHashValueVault WHERE idHash = ?";

    private static void insert(String idHash) {
        JdbcSupport.executeUpdate(vault, "INSERT INTO confHashValueVault (idHash, hashData, createdAt) VALUES (?, ?, ?)",
                "insert", idHash, "x", System.currentTimeMillis());
    }

    private static int count(String idHash) {
        return JdbcSupport.querySingle(vault, COUNT, rs -> rs.getInt("total"), idHash).orElseThrow();
    }

    @Test
    @DisplayName("A failure takes back everything written before it, an inner transaction included")
    void aFailureTakesEverythingBack() {
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();

        assertThrows(IllegalStateException.class, () -> JdbcSupport.inTransaction(vault, () -> {
            insert(first);
            JdbcSupport.inTransaction(vault, () -> insert(second));
            // Seen from inside, on the same connection.
            assertEquals(1, count(first));
            throw new IllegalStateException("the third write failed");
        }));

        assertEquals(0, count(first));
        assertEquals(0, count(second));
        // The connection given back works alone again.
        insert(first);
        assertEquals(1, count(first));
    }

    @Test
    @DisplayName("Without a failure, everything is kept")
    void everythingIsKept() {
        String first = UUID.randomUUID().toString();
        String second = UUID.randomUUID().toString();

        JdbcSupport.inTransaction(vault, () -> {
            insert(first);
            insert(second);
        });

        assertEquals(1, count(first));
        assertEquals(1, count(second));
    }

    @Test
    @DisplayName("Two verifications rehashing at once: the second one writes nothing, and the password still opens")
    void aLateRehashWritesNothing() {
        String password = "MotDePasse2024!";
        HashVaultDataBase hashes = new HashVaultDataBase(vault);
        String idHash = PasswordHasher.hash(vault, password, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        HashVaultDataBase.Loaded read = hashes.loadForVerify(idHash).orElseThrow();
        String elsewhere = PasswordHasher.hash(vault, password, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        String another = PasswordHasher.hash(vault, password, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        hashes.rehash(read, as(idHash, hashes.load(elsewhere).orElseThrow()));
        String kept = hashes.load(idHash).orElseThrow().hashData();
        // Read before the first one wrote: its salt must not land beside the other's hash.
        hashes.rehash(read, as(idHash, hashes.load(another).orElseThrow()));

        assertEquals(kept, hashes.load(idHash).orElseThrow().hashData());
        assertTrue(PasswordHasher.verify(vault, password, idHash));
    }

    private static hashOutput as(String idHash, hashOutput hash) {
        return new hashOutput(idHash, hash.hashData(), hash.salt(), hash.allParameterAlgorithm(), hash.level(),
                hash.typeHash());
    }

    @Test
    @DisplayName("A random secret is kept as a digest, verified as one, and never found in the vault")
    void aTokenIsKeptAsADigest() {
        String token = "secret-" + UUID.randomUUID();
        String idHash = PasswordHasher.hashToken(vault, token);

        HashVaultDataBase.Loaded stored = new HashVaultDataBase(vault).loadForVerify(idHash).orElseThrow();
        assertNull(stored.hash());
        assertFalse(stored.digest().contains(token));
        assertTrue(PasswordHasher.verify(vault, token, idHash));
        assertFalse(PasswordHasher.verify(vault, token + "x", idHash));

        new HashVaultDataBase(vault).delete(idHash);
        assertFalse(PasswordHasher.verify(vault, token, idHash));
    }

    @Test
    @DisplayName("A token stored derived, before 0.0.192, still opens")
    void aTokenStoredBeforeStillOpens() {
        String token = "secret-" + UUID.randomUUID();
        String idHash = PasswordHasher.hash(vault, token, PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertTrue(PasswordHasher.verify(vault, token, idHash));
    }
}
