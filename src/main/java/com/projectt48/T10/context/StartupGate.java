package com.projectt48.T10.context;

import com.projectt48.T10.functions.T10Instance;
import com.projectt48.logFacility.LogAPI;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Makes a request that arrives before T10 has finished starting wait, instead of failing. */
public final class StartupGate {

    /** How long a request waits for initialisation before being shown the startup view. */
    public static final Duration MAX_WAIT = Duration.ofMinutes(1);

    private static final CountDownLatch READY = new CountDownLatch(1);

    private StartupGate() {
        // utility class
    }

    /** Signals that initialisation has finished — successfully or not. */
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
                LogAPI.warn("StartupGate", "[T10] Request received while T10 is still not initialized after "
                        + MAX_WAIT.toSeconds() + "s — startup page displayed."
                        + (T10Instance.isGiven() ? "" : " T10 waits for its default realm: no realm declared with "
                        + "AppConfig#withDefaultRealm(\"<instance>\") has registered."));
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
