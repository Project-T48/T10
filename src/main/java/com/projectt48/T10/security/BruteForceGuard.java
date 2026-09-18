package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Generic exponential-backoff brute-force guard, keyed by an arbitrary string (e.g.
 * "login:REALM:email", "otp:REALM:idUser", "rescue:REALM:idUser").
 *
 * Each failure doubles the required delay before the next attempt (capped); success resets the
 * counter. State is in-memory and auto-expires after inactivity.
 *
 * Known limitation: state is per-JVM instance, not shared — single-instance deployments only.
 */
public final class BruteForceGuard {

    private static final Map<String, Attempt> ATTEMPTS = new ConcurrentHashMap<>();

    private static final int BASE_DELAY_SECONDS = 2;
    private static final int MAX_DELAY_SECONDS = 300; // cap: 5 minutes
    private static final long RESET_AFTER_SECONDS = 900; // forget failures after 15 min of inactivity

    // Lock striping (same pattern as functions/utilSave.java): a fixed number of locks hashed by
    // key, instead of one lock per key (unbounded growth) or one global lock (kills throughput
    // across unrelated keys). Two different keys may occasionally share a stripe — harmless
    // extra serialization, still correct.
    private static final int LOCK_STRIPES = 64;
    private static final ReentrantLock[] LOCKS = new ReentrantLock[LOCK_STRIPES];

    static {
        for (int i = 0; i < LOCK_STRIPES; i++) {
            LOCKS[i] = new ReentrantLock();
        }
    }

    static {
        // Periodic purge independent of access: without it, an attacker could grow ATTEMPTS
        // unbounded via failures under keys never looked up again (checkBlocked only purges the
        // key it reads).
        ScheduledExecutorService cleaner = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "brute-force-guard-cleaner");
            t.setDaemon(true);
            return t;
        });
        cleaner.scheduleAtFixedRate(BruteForceGuard::evictStaleEntries,
                RESET_AFTER_SECONDS, RESET_AFTER_SECONDS, TimeUnit.SECONDS);
    }

    private BruteForceGuard() {
    }

    private static void evictStaleEntries() {
        Instant threshold = Instant.now().minusSeconds(RESET_AFTER_SECONDS);
        ATTEMPTS.entrySet().removeIf(e -> e.getValue().lastFailureAt().isBefore(threshold));
    }

    private record Attempt(int failureCount, Instant lastFailureAt) {
    }

    /**
     * Unchecked-close AutoCloseable so callers can use try-with-resources without a checked
     * Exception catch block.
     */
    @FunctionalInterface
    public interface Guard extends AutoCloseable {
        @Override
        void close();
    }

    /**
     * Acquires the stripe lock for this key, serializing assertNotBlocked() + the eventual
     * recordFailure()/recordSuccess() against concurrent callers using the same key. Without
     * this, N parallel requests for the same key can all pass assertNotBlocked() before any of
     * them records a failure, letting an attacker submit N guesses per throttle window instead
     * of one. Always release via try-with-resources.
     */
    public static Guard acquire(String key) {
        ReentrantLock lock = LOCKS[Math.floorMod(key.hashCode(), LOCK_STRIPES)];
        lock.lock();
        return lock::unlock;
    }

    /**
     * Throws {@link TooManyAttemptsException} if the key is currently blocked. Call before any
     * password / OTP / rescue-key check.
     */
    public static void assertNotBlocked(String key) {
        checkBlocked(key).ifPresent(remaining -> {
            throw new TooManyAttemptsException(remaining.getSeconds() + 1);
        });
    }

    /**
     * Records a failure for the given key, incrementing the counter and the required delay.
     */
    public static void recordFailure(String key) {
        ATTEMPTS.compute(key, (k, existing) -> {
            int count = (existing == null) ? 1 : existing.failureCount() + 1;
            return new Attempt(count, Instant.now());
        });
    }

    /**
     * Resets the failure counter for the given key (call after a success).
     */
    public static void recordSuccess(String key) {
        ATTEMPTS.remove(key);
    }

    private static Optional<Duration> checkBlocked(String key) {
        Attempt attempt = ATTEMPTS.get(key);
        if (attempt == null) {
            return Optional.empty();
        }

        Duration sinceLastFailure = Duration.between(attempt.lastFailureAt(), Instant.now());
        if (sinceLastFailure.getSeconds() > RESET_AFTER_SECONDS) {
            ATTEMPTS.remove(key);
            return Optional.empty();
        }

        Duration requiredDelay = delayFor(attempt.failureCount());
        if (sinceLastFailure.compareTo(requiredDelay) < 0) {
            return Optional.of(requiredDelay.minus(sinceLastFailure));
        }
        return Optional.empty();
    }

    private static Duration delayFor(int failureCount) {
        long seconds = (long) (BASE_DELAY_SECONDS * Math.pow(2, Math.max(0, failureCount - 1)));
        return Duration.ofSeconds(Math.min(seconds, MAX_DELAY_SECONDS));
    }

    /**
     * A key currently under an active backoff delay — for admin visibility (see
     * view/part/SecurityMonitor). key is the raw string passed to assertNotBlocked/recordFailure
     * (e.g. "login:REALM:email") — already visible to an admin elsewhere (user search), not a new
     * exposure.
     */
    public record ActiveLockout(String key, int failureCount, Instant lastFailureAt, long retryAfterSeconds) {
    }

    /**
     * Every key currently blocked (not just tracked — a key with failures whose delay has already
     * elapsed is omitted), most-blocked-first. Read-only: does not evict or otherwise mutate
     * state, unlike assertNotBlocked's incidental cleanup on an individual expired key.
     */
    public static List<ActiveLockout> listActiveLockouts() {
        Instant now = Instant.now();
        List<ActiveLockout> result = new ArrayList<>();
        for (Map.Entry<String, Attempt> entry : ATTEMPTS.entrySet()) {
            Attempt attempt = entry.getValue();
            Duration sinceLastFailure = Duration.between(attempt.lastFailureAt(), now);
            Duration requiredDelay = delayFor(attempt.failureCount());
            if (sinceLastFailure.compareTo(requiredDelay) < 0) {
                long retryAfter = requiredDelay.minus(sinceLastFailure).getSeconds() + 1;
                result.add(new ActiveLockout(entry.getKey(), attempt.failureCount(), attempt.lastFailureAt(), retryAfter));
            }
        }
        result.sort(Comparator.comparingLong(ActiveLockout::retryAfterSeconds).reversed());
        return result;
    }

    /**
     * listActiveLockouts, limited to one realm's keys — for an administrator of that realm, who has no
     * business seeing, nor unlocking, the accounts of another.
     */
    public static List<ActiveLockout> listActiveLockouts(String realmId) {
        if (realmId == null) {
            return List.of();
        }
        return listActiveLockouts().stream()
                .filter(lockout -> realmId.equals(realmOf(lockout.key())))
                .toList();
    }

    /**
     * The realm a key belongs to. Every key T10 builds reads {@code action:REALM:rest} — "login:T11:
     * someone@example.com", "otp:T11:idUser", IpRateLimiter's "login:T11:hmac" — so it is the second
     * segment; null for a key of any other shape, which then appears in no realm's view.
     */
    static String realmOf(String key) {
        if (key == null) {
            return null;
        }
        String[] segments = key.split(":", 3);
        return segments.length == 3 ? segments[1] : null;
    }
}
