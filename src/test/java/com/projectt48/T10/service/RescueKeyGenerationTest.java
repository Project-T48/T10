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
        keyService = new KeyService(dbManager, vault);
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
        assertEquals(expected, keys.size(), "The complete set must be returned to the caller");
        assertEquals(expected, new HashSet<>(keys).size(), "Two identical keys: collision of the parallel generation");
        assertEquals(expected, keyService.getCountKey(idUser, REALM), "As many rows in the database as keys returned");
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
                    "Key returned but not verifiable: " + key);
        }
    }

    @Test
    @DisplayName("A wrong key is rejected without costing a derivation per stored key")
    void wrongKeyIsRejectedQuickly() {
        // The worst case: nothing matches, so every stored key is compared.
        String idUser = freshUser();
        keyService.setKeys(idUser, REALM, true);

        Instant start = Instant.now();
        boolean accepted = keyService.verifyRescueKey(idUser, REALM, "THIS-KEY-DOES-NOT-EXIST", false);
        Duration elapsed = Duration.between(start, Instant.now());

        assertFalse(accepted, "An unknown key must never be accepted");
        assertTrue(elapsed.toSeconds() < 15,
                "Rejected in " + elapsed.toSeconds() + "s — the candidates still seem to be tested serially");
    }

    @Test
    @DisplayName("A key from another user never verifies")
    void keysAreScopedToTheirUser() {
        String alice = freshUser();
        String bob = freshUser();
        List<String> aliceKeys = keyService.setKeys(alice, REALM, true);
        keyService.setKeys(bob, REALM, true);

        assertFalse(keyService.verifyRescueKey(bob, REALM, aliceKeys.get(0), false),
                "A key must stay bound to its user");
    }

    @Test
    @DisplayName("Regenerating replaces the set rather than adding to it")
    void regenerationReplaces() {
        String idUser = freshUser();
        List<String> first = keyService.setKeys(idUser, REALM, true);
        List<String> second = keyService.setKeys(idUser, REALM, true);

        assertEquals(keyService.getEnumLength().getValue(), keyService.getCountKey(idUser, REALM),
                "The account must not double after a regeneration");

        // The valid key first: a successful verification resets the brute-force counter
        // (BruteForceGuard#recordSuccess).
        assertTrue(keyService.verifyRescueKey(idUser, REALM, second.get(0), false));
        assertFalse(keyService.verifyRescueKey(idUser, REALM, first.get(0), false),
                "A key from the old set must no longer be accepted");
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
                "Generation in " + elapsed.toSeconds() + "s — the parallel path seems bypassed");
    }

    @Test
    @DisplayName("Prepared keys are stored only when handed back, and a set that no longer fits is refused")
    void preparedKeysAreStoredOnlyWhenHandedBack() {
        String idUser = freshUser();
        int full = keyService.getEnumLength().getValue();

        List<String> prepared = keyService.prepareKeys(idUser, REALM, false);
        assertEquals(full, prepared.size(), "An empty set is topped up entirely");
        assertEquals(0, keyService.getCountKey(idUser, REALM), "Preparing writes nothing");

        // Another set landed in between: the prepared one no longer fits.
        List<String> landed = keyService.setKeys(idUser, REALM, true);
        assertFalse(keyService.storeKeys(idUser, REALM, prepared, false), "More keys than are missing");
        assertTrue(keyService.verifyRescueKey(idUser, REALM, landed.getFirst(), false), "The set in place is untouched");

        // A replacement takes a full set, and only a full set.
        List<String> replacing = keyService.prepareKeys(idUser, REALM, true);
        assertFalse(keyService.storeKeys(idUser, REALM, replacing.subList(0, 1), true), "Half a replacement");
        assertTrue(keyService.verifyRescueKey(idUser, REALM, landed.getFirst(), false));
        assertTrue(keyService.storeKeys(idUser, REALM, replacing, true));
        assertEquals(full, keyService.getCountKey(idUser, REALM));
        assertTrue(keyService.verifyRescueKey(idUser, REALM, replacing.getLast(), false));
        // Last: after a wrong key the brute-force guard delays the next try.
        assertFalse(keyService.verifyRescueKey(idUser, REALM, landed.getFirst(), false), "The replaced set is gone");
    }

    @Test
    @DisplayName("A set shown before is shown again, topped up when keys were used, new when it no longer fits")
    void shownKeysAreShownAgain() {
        String idUser = freshUser();
        int full = keyService.getEnumLength().getValue();
        List<String> shown = keyService.prepareKeys(idUser, REALM, false);

        assertEquals(shown, keyService.prepareKeys(idUser, REALM, false, shown), "Nothing changed: the same set");

        List<String> partial = shown.subList(0, full - 2);
        List<String> toppedUp = keyService.prepareKeys(idUser, REALM, false, partial);
        assertEquals(full, toppedUp.size());
        assertEquals(partial, toppedUp.subList(0, full - 2), "The keys shown first stay, new ones fill the set");

        keyService.setKeys(idUser, REALM, false);
        assertTrue(keyService.prepareKeys(idUser, REALM, false, shown).isEmpty(), "A full set leaves nothing to show");
        List<String> replacing = keyService.prepareKeys(idUser, REALM, true, shown);
        assertEquals(shown, replacing, "A replacement takes the full set shown before");
    }
}
