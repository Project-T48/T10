package com.projectt48.T10.db;

import com.projectt48.T10.policy.PasswordHasher;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;
import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Rescue keys are hashed, so they can't be compared in SQL: verifyKeyByUser fetches candidates and
 * checks each one app-side through the hash vault.
 */
@Tag("credentials")
@Tag("slow")
class KeyDataBaseTest extends DatabaseTestBase {

    private static final String REALM = "realm-keys";

    private KeyDataBase keyDataBase;
    private String idUser;

    @BeforeEach
    void setUp() {
        keyDataBase = new KeyDataBase(dbManager, vault);
        idUser = "user-" + UUID.randomUUID();
    }

    private void store(String key) {
        keyDataBase.storeKeys(idUser, REALM, List.of(keyDataBase.hash(key, PasswordHasher.DEFAULT_LEVEL,
                PasswordHasher.DEFAULT_TYPE_HASH)), false);
    }
    @Test
    @DisplayName("A generated key verifies and returns its row id")
    void generatedKeyVerifies() {
        store("RESCUE-KEY-1");

        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "RESCUE-KEY-1"),
                "The generated key must be recognised");
    }

    @Test
    @DisplayName("A wrong key is rejected")
    void wrongKeyIsRejected() {
        store("RESCUE-KEY-1");

        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "WRONG-KEY"));
    }

    @Test
    @DisplayName("The right key is found among several candidates")
    void correctKeyIsFoundAmongSeveral() {
        // The realistic case: a user holds a batch of rescue keys and presents one of them.
        for (int i = 1; i <= 5; i++) {
            store("KEY-" + i);
        }

        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-1"), "first key");
        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-5"), "last key");
        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-6"), "nonexistent key");
    }

    @Test
    @DisplayName("Keys are scoped to their user and realm")
    void keysAreScopedToUserAndRealm() {
        String T10User = "user-" + UUID.randomUUID();
        store("SHARED-KEY");

        assertNull(keyDataBase.verifyKeyByUser(T10User, REALM, "SHARED-KEY"),
                "A user's key must not open another user's account");
        assertNull(keyDataBase.verifyKeyByUser(idUser, "autre-realm", "SHARED-KEY"),
                "A realm's key must not hold on another realm");
    }

    @Test
    @DisplayName("Consuming a key removes exactly that one")
    void deletingOneKeyLeavesTheOthers() {
        store("KEY-A");
        store("KEY-B");

        String idKeyA = keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-A");
        keyDataBase.deleteKey(idUser, REALM, idKeyA);

        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-A"), "The consumed key must disappear");
        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-B"), "The other keys must remain");
        assertEquals(1, keyDataBase.countKeysByUser(idUser, REALM));
    }

    @Test
    @DisplayName("Counting reflects generation and bulk deletion")
    void countTracksGenerationAndDeletion() {
        assertEquals(0, keyDataBase.countKeysByUser(idUser, REALM));

        for (int i = 1; i <= 3; i++) {
            store("KEY-" + i);
        }
        assertEquals(3, keyDataBase.countKeysByUser(idUser, REALM));

        keyDataBase.deleteAllKey(idUser, REALM);
        assertEquals(0, keyDataBase.countKeysByUser(idUser, REALM));
    }

    @Test
    @DisplayName("A set that cannot be stored whole leaves the former one good")
    void aFailedReplacementKeepsTheFormerKeys() {
        store("KEY-A");
        List<String> broken = new ArrayList<>();
        broken.add(keyDataBase.hash("KEY-B", PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH));
        broken.add(null);

        assertThrows(RuntimeException.class, () -> keyDataBase.storeKeys(idUser, REALM, broken, true));

        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "KEY-A"), "The one its holder has written down");
        assertEquals(1, keyDataBase.countKeysByUser(idUser, REALM));
    }
}
