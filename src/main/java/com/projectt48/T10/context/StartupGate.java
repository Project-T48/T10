package com.projectt48.T10.context;

import com.projectt48.logFacility.LogAPI;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Makes a request that arrives before T10 has finished starting wait, instead of failing.
 * <p>
 * Under Quarkus nothing ordered T10's initialisation against the HTTP server accepting requests:
 * {@code T10StartupListener} observes StartupEvent with no priority, CDI observers have no
 * guaranteed order among themselves, and AccountSecurityFilter reaches
 * {@code AppContext.get()} unguarded. The result was intermittent — most starts were fine, some
 * greeted the first visitor with an IllegalStateException. "Sometimes" is the signature of a race,
 * and a race in the gate that decides who gets a session is not something to leave to luck.
 * <p>
 * Two halves fix it: {@code T10StartupListener} now runs first among startup observers, and this
 * gate covers whatever ordering that priority cannot guarantee. Waiting is the right behaviour
 * rather than failing — an initialisation takes seconds at most, and a visitor who waits two
 * seconds notices nothing, where an error page is remembered.
 * <p>
 * The wait is bounded: past {@link #MAX_WAIT} the caller is told T10 is not ready and shows the
 * startup view. An unbounded wait would turn a broken initialisation into a hung server, which is
 * harder to diagnose than a page that says what is happening.
 */
public final class StartupGate {

    /**
     * How long a request waits for initialisation before being shown the startup view. Generous
     * on purpose: the first start of an installation runs Flyway migrations and the admin
     * bootstrap, which is the slowest T10 ever is.
     */
    public static final Duration MAX_WAIT = Duration.ofMinutes(1);

    private static final CountDownLatch READY = new CountDownLatch(1);

    private StartupGate() {
        // utility class
    }

    /**
     * Signals that initialisation has finished — successfully or not. Called from a finally block:
     * a failed initialisation must release waiters too, otherwise every request would sit for the
     * full timeout before showing the same page.
     */
    public static void markReady() {
        READY.countDown();
    }

    /** True once initialisation has finished, without waiting. */
    public static boolean isReady() {
        return READY.getCount() == 0;
    }

    /**
     * Waits up to {@link #MAX_WAIT} for initialisation.
     *
     * @return true if T10 is ready, false if the wait ran out or the thread was interrupted
     */
    public static boolean awaitReady() {
        if (isReady()) {
            return true;
        }
        try {
            boolean ready = READY.await(MAX_WAIT.toMillis(), TimeUnit.MILLISECONDS);
            if (!ready) {
                LogAPI.warn("StartupGate", "[T10] Requête reçue alors que T10 n'est toujours pas initialisé après "
                        + MAX_WAIT.toSeconds() + "s — page de démarrage affichée.");
            }
            return ready;
        } catch (InterruptedException e) {
            // Restore the flag rather than swallow it: whoever interrupted this request thread is
            // shutting something down and must not be ignored.
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
