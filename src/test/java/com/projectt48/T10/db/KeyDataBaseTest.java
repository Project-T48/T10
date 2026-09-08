package com.projectt48.T10.db;

import com.projectt48.T10.policy.PasswordHasher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Rescue keys are hashed, so they can't be compared in SQL: verifyKeyByUser fetches candidates and
 * checks each one app-side through the hash vault. This covers that loop after the globalEncrypt
 * 3.0 rewrite (level/typeHash no longer travel on the row — they're resolved from the vault).
 */
class KeyDataBaseTest extends DatabaseTestBase {

    private static final String REALM = "realm-keys";

    private KeyDataBase keyDataBase;
    private String idUser;

    @BeforeEach
    void setUp() {
        keyDataBase = new KeyDataBase(dbManager);
        idUser = "user-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("A generated key verifies and returns its row id")
    void generatedKeyVerifies() {
        keyDataBase.generateKey(idUser, REALM, "CLE-DE-SECOURS-1",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-DE-SECOURS-1"),
                "La clé générée doit être reconnue");
    }

    @Test
    @DisplayName("A wrong key is rejected")
    void wrongKeyIsRejected() {
        keyDataBase.generateKey(idUser, REALM, "CLE-DE-SECOURS-1",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "MAUVAISE-CLE"));
    }

    @Test
    @DisplayName("The right key is found among several candidates")
    void correctKeyIsFoundAmongSeveral() {
        // The realistic case: a user holds a batch of rescue keys and presents one of them. The
        // app-side loop must try every candidate, not just the first row returned.
        for (int i = 1; i <= 5; i++) {
            keyDataBase.generateKey(idUser, REALM, "CLE-" + i,
                    PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        }

        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-1"), "première clé");
        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-5"), "dernière clé");
        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-6"), "clé inexistante");
    }

    @Test
    @DisplayName("Keys are scoped to their user and realm")
    void keysAreScopedToUserAndRealm() {
        String T10User = "user-" + UUID.randomUUID();
        keyDataBase.generateKey(idUser, REALM, "CLE-PARTAGEE",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        assertNull(keyDataBase.verifyKeyByUser(T10User, REALM, "CLE-PARTAGEE"),
                "La clé d'un utilisateur ne doit pas ouvrir le compte d'un autre");
        assertNull(keyDataBase.verifyKeyByUser(idUser, "autre-realm", "CLE-PARTAGEE"),
                "La clé d'un realm ne doit pas valoir sur un autre realm");
    }

    @Test
    @DisplayName("Consuming a key removes exactly that one")
    void deletingOneKeyLeavesTheOthers() {
        keyDataBase.generateKey(idUser, REALM, "CLE-A",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        keyDataBase.generateKey(idUser, REALM, "CLE-B",
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);

        String idKeyA = keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-A");
        keyDataBase.deleteKey(idUser, REALM, idKeyA);

        assertNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-A"), "La clé consommée doit disparaître");
        assertNotNull(keyDataBase.verifyKeyByUser(idUser, REALM, "CLE-B"), "Les autres clés doivent rester");
        assertEquals(1, keyDataBase.countKeysByUser(idUser, REALM));
    }

    @Test
    @DisplayName("Counting reflects generation and bulk deletion")
    void countTracksGenerationAndDeletion() {
        assertEquals(0, keyDataBase.countKeysByUser(idUser, REALM));

        for (int i = 1; i <= 3; i++) {
            keyDataBase.generateKey(idUser, REALM, "CLE-" + i,
                    PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        }
        assertEquals(3, keyDataBase.countKeysByUser(idUser, REALM));

        keyDataBase.deleteAllKey(idUser, REALM);
        assertEquals(0, keyDataBase.countKeysByUser(idUser, REALM));
    }
}
