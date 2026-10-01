package com.projectt48.T10.service;

import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Rescue-key generation — the slow half of registering a realm. */
@Tag("credentials")
@Tag("slow")
class RescueKeyGenerationTest extends DatabaseTestBase {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8);
    private static final String REALM = "realm-keys-" + RUN_ID;

    private static KeyService keyService;

    @BeforeAll
    static void createService() {
        keyService = new KeyService(dbManager, dbManager);
    }

    private static String freshUser() {
        return "user-keys-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("A full set is generated, and every key is distinct")
    void generatesAFullDistinctSet() {
        String idUser = freshUser();

        List<String> keys = keyService.setKeys(idUser, REALM, true);

        int expected = keyService.getEnumLength().getValue();
        assertEquals(expected, keys.size(), "Le jeu complet doit être rendu à l'appelant");
        assertEquals(expected, new HashSet<>(keys).size(), "Deux clés identiques : collision de la génération parallèle");
        assertEquals(expected, keyService.getCountKey(idUser, REALM), "Autant de lignes en base que de clés rendues");
    }

    @Test
    @DisplayName("Every key returned actually verifies against what was stored")
    void everyReturnedKeyVerifies() {
        // The real risk of parallelising: handing back a key whose row never landed, or landed
        // under another key's hash.
        String idUser = freshUser();
        List<String> keys = keyService.setKeys(idUser, REALM, true);

        for (String key : keys) {
            assertTrue(keyService.verifyRescueKey(idUser, REALM, key, false),
                    "Clé rendue mais non vérifiable : " + key);
        }
    }

    @Test
    @DisplayName("A wrong key is rejected without costing a derivation per stored key")
    void wrongKeyIsRejectedQuickly() {
        // The worst case: nothing matches, so every stored key is compared.
        String idUser = freshUser();
        keyService.setKeys(idUser, REALM, true);

        Instant start = Instant.now();
        boolean accepted = keyService.verifyRescueKey(idUser, REALM, "CETTE-CLE-N-EXISTE-PAS", false);
        Duration elapsed = Duration.between(start, Instant.now());

        assertFalse(accepted, "Une clé inconnue ne doit jamais être acceptée");
        assertTrue(elapsed.toSeconds() < 15,
                "Rejet en " + elapsed.toSeconds() + "s — les candidats semblent encore testés en série");
    }

    @Test
    @DisplayName("A key from another user never verifies")
    void keysAreScopedToTheirUser() {
        String alice = freshUser();
        String bob = freshUser();
        List<String> aliceKeys = keyService.setKeys(alice, REALM, true);
        keyService.setKeys(bob, REALM, true);

        assertFalse(keyService.verifyRescueKey(bob, REALM, aliceKeys.get(0), false),
                "Une clé doit rester liée à son utilisateur");
    }

    @Test
    @DisplayName("Regenerating replaces the set rather than adding to it")
    void regenerationReplaces() {
        String idUser = freshUser();
        List<String> first = keyService.setKeys(idUser, REALM, true);
        List<String> second = keyService.setKeys(idUser, REALM, true);

        assertEquals(keyService.getEnumLength().getValue(), keyService.getCountKey(idUser, REALM),
                "Le compte ne doit pas doubler après une régénération");

        // La clé valide d'abord : une vérification réussie remet le compteur anti-bruteforce à zéro
        // (BruteForceGuard#recordSuccess).
        assertTrue(keyService.verifyRescueKey(idUser, REALM, second.get(0), false));
        assertFalse(keyService.verifyRescueKey(idUser, REALM, first.get(0), false),
                "Une clé de l'ancien jeu ne doit plus être acceptée");
    }

    @Test
    @DisplayName("A full set is produced in well under the serial cost")
    void isFasterThanSerial() {
        // Not a benchmark
        String idUser = freshUser();

        Instant start = Instant.now();
        keyService.setKeys(idUser, REALM, true);
        Duration elapsed = Duration.between(start, Instant.now());

        assertTrue(elapsed.toSeconds() < 15,
                "Génération en " + elapsed.toSeconds() + "s — le chemin parallèle semble contourné");
    }
}
