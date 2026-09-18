package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * IP-scoped fixed-window rate limiter, RAM only: no raw IP is ever written to disk or kept in
 * cleartext anywhere persistent — an IP is reduced to an HMAC-SHA256 digest the moment it enters
 * this class, keyed under a secret that itself never leaves the JVM and is discarded (rotated)
 * every 24h.
 * <p>
 * Complementary to {@link BruteForceGuard}, not a replacement: BruteForceGuard punishes repeated
 * FAILURES against one key (e.g. "login:REALM:email") with exponential backoff — it does nothing
 * for an attacker who spreads guesses across many different emails from one IP. This class caps
 * total ATTEMPTS (success or failure) per (action, IP) in a rolling 60s window, regardless of
 * which account is targeted.
 */
public final class IpRateLimiter {

    private static final String HMAC_ALGO = "HmacSHA256";

    private static final int WINDOW_SECONDS = 60;
    private static final int STRICT_CAP = 20;
    // Recognized device (see DeviceTokenService) relaxes, but never fully exempts: a leaked
    // device token or several legitimate users behind one shared-NAT IP must still hit a
    // backstop.
    private static final int RELAXED_CAP = STRICT_CAP * 5;
    private static final long KEY_ROTATION_SECONDS = TimeUnit.HOURS.toSeconds(24);
    // Independent of the 24h full-clear: bounds memory between rotations against one-off
    // (action, ip) pairs never looked up again — same rationale as BruteForceGuard's cleaner.
    private static final long CLEANUP_INTERVAL_SECONDS = WINDOW_SECONDS * 2L;

    private static volatile SecretKeySpec hmacKey = generateKey();

    private static final Map<String, Window> COUNTS = new ConcurrentHashMap<>();

    static {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ip-rate-limiter-maintenance");
            t.setDaemon(true);
            return t;
        });
        // Rotating the key AND clearing COUNTS together is deliberate: old HMACs are meaningless
        // under a new key anyway, so this single action satisfies both "renewed every 24h" and
        // bounded memory — no separate expiry logic needed for the 24h part.
        scheduler.scheduleAtFixedRate(IpRateLimiter::rotateKey,
                KEY_ROTATION_SECONDS, KEY_ROTATION_SECONDS, TimeUnit.SECONDS);
        scheduler.scheduleAtFixedRate(IpRateLimiter::evictStaleEntries,
                CLEANUP_INTERVAL_SECONDS, CLEANUP_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    private IpRateLimiter() {
    }

    private record Window(int count, Instant windowStart) {
    }

    private static SecretKeySpec generateKey() {
        byte[] keyBytes = new byte[32];
        new SecureRandom().nextBytes(keyBytes);
        return new SecretKeySpec(keyBytes, HMAC_ALGO);
    }

    private static void rotateKey() {
        hmacKey = generateKey();
        COUNTS.clear();
    }

    private static void evictStaleEntries() {
        Instant threshold = Instant.now().minusSeconds(WINDOW_SECONDS);
        COUNTS.entrySet().removeIf(e -> e.getValue().windowStart().isBefore(threshold));
    }

    /**
     * Throws {@link TooManyAttemptsException} if (action, ip)'s current 60s window is over cap.
     * Counts THIS call as one attempt regardless of outcome — unlike BruteForceGuard there is no
     * separate recordFailure()/recordSuccess(), the point is total volume, not failure streaks.
     * <p>
     * No-op if ip is null/blank: without a request context (e.g. called from a non-web caller),
     * there is nothing to key on — fail open rather than throw or silently block every caller.
     *
     * @param relaxed true for a recognized device (see DeviceTokenService) — a materially higher
     *                cap, not a full exemption; see class javadoc.
     */
    public static void assertNotRateLimited(String action, String ip, boolean relaxed) {
        if (ip == null || ip.isBlank()) {
            return;
        }
        String key = action + ":" + hmac(ip);
        int cap = relaxed ? RELAXED_CAP : STRICT_CAP;
        Instant now = Instant.now();

        Window updated = COUNTS.compute(key, (k, existing) -> {
            if (existing == null || Duration.between(existing.windowStart(), now).getSeconds() >= WINDOW_SECONDS) {
                return new Window(1, now);
            }
            return new Window(existing.count() + 1, existing.windowStart());
        });

        if (updated.count() > cap) {
            long retryAfter = WINDOW_SECONDS - Duration.between(updated.windowStart(), now).getSeconds();
            throw new TooManyAttemptsException(Math.max(retryAfter, 1));
        }
    }

    private static String hmac(String ip) {
        SecretKeySpec key = hmacKey; // snapshot: avoid mid-op rotation race
        try {
            Mac mac = Mac.getInstance(HMAC_ALGO);
            mac.init(key);
            byte[] digest = mac.doFinal(ip.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("[T10] Impossible de calculer le HMAC de l'IP", e);
        }
    }

    /**
     * A currently-active (action, IP) window — for admin visibility (see
     * view/part/SecurityMonitor). key is "action:hmac(ip)": the HMAC digest, never the raw IP —
     * that's the whole point of this class (see class javadoc), so this view can show volume per
     * anonymous source but never identify WHICH IP, by design. count is compared by the caller
     * against getStrictCap()/getRelaxedCap() to judge whether it's currently blocking.
     */
    public record ActiveWindow(String key, int count, Instant windowStart) {
    }

    /**
     * Every (action, IP) window still within its 60s lifetime, highest-count-first. Read-only.
     */
    public static List<ActiveWindow> listActiveWindows() {
        Instant now = Instant.now();
        List<ActiveWindow> result = new ArrayList<>();
        for (Map.Entry<String, Window> entry : COUNTS.entrySet()) {
            Window w = entry.getValue();
            if (Duration.between(w.windowStart(), now).getSeconds() < WINDOW_SECONDS) {
                result.add(new ActiveWindow(entry.getKey(), w.count(), w.windowStart()));
            }
        }
        result.sort(Comparator.comparingInt(ActiveWindow::count).reversed());
        return result;
    }

    /** listActiveWindows, limited to one realm's actions — see BruteForceGuard#realmOf. */
    public static List<ActiveWindow> listActiveWindows(String realmId) {
        if (realmId == null) {
            return List.of();
        }
        return listActiveWindows().stream()
                .filter(window -> realmId.equals(BruteForceGuard.realmOf(window.key())))
                .toList();
    }

    public static int getStrictCap() {
        return STRICT_CAP;
    }

    public static int getRelaxedCap() {
        return RELAXED_CAP;
    }
}
