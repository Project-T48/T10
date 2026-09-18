package com.projectt48.T10.Service;

import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * A rescue-key check waits on its own account's lock, not on one shared by every account.
 * <p>
 * verifyRescueKey was a synchronized method of a singleton service: each check — a round of hash
 * derivations — held the one monitor every other account's check queued behind.
 */
class RescueKeyLockTest extends DatabaseTestBase {

    @Test
    @DisplayName("A rescue-key check does not wait on the service's monitor")
    void checkDoesNotWaitOnTheServiceMonitor() throws Exception {
        Key keys = new Key(dbManager);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // Held by the test thread while another thread checks a key.
            synchronized (keys) {
                Future<Boolean> check = executor.submit(() ->
                        keys.verifyRescueKey("user-" + UUID.randomUUID(), "realm-verrou", "cle-inexistante", false));
                assertFalse(check.get(20, TimeUnit.SECONDS),
                        "La vérification doit aboutir sans attendre le moniteur du service");
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
