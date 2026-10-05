package com.projectt48.T10.service;

import com.projectt48.T10.db.DatabaseTestBase;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** A rescue-key check waits on its own account's lock, not on one shared by every account. */
@Tag("credentials")
class RescueKeyLockTest extends DatabaseTestBase {

    @Test
    @DisplayName("A rescue-key check does not wait on the service's monitor")
    void checkDoesNotWaitOnTheServiceMonitor() throws Exception {
        KeyService keys = new KeyService(dbManager, vault);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            // Held by the test thread while another thread checks a key.
            synchronized (keys) {
                Future<Boolean> check = executor.submit(() ->
                        keys.verifyRescueKey("user-" + UUID.randomUUID(), "realm-lock", "nonexistent-key", false));
                assertFalse(check.get(20, TimeUnit.SECONDS),
                        "The verification must complete without waiting for the service's monitor");
            }
        } finally {
            executor.shutdownNow();
        }
    }
}
