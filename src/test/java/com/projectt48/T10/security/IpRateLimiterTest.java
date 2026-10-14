package com.projectt48.T10.security;

import com.projectt48.T10.exceptions.TooManyAttemptsException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * IpRateLimiter holds process-wide static state with no reset hook, so every test here uses a
 * freshly generated action name (uniqueAction()) as its namespace — isolation without needing to
 * expose a clear() method that only tests would ever call.
 */
@Tag("access")
class IpRateLimiterTest {

    private static final String IP = "203.0.113.7";

    private static String uniqueAction() {
        return "test-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("Attempts up to the strict cap pass, the one past it is rejected")
    void strictCapBlocksPastTheLimit() {
        String action = uniqueAction();
        int cap = IpRateLimiter.getStrictCap();

        for (int i = 0; i < cap; i++) {
            int attempt = i + 1;
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, IP, false),
                    "Attempt " + attempt + "/" + cap + " must pass");
        }

        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(action, IP, false),
                "Attempt " + (cap + 1) + " must be refused");
    }

    @Test
    @DisplayName("A recognized device raises the cap without removing it")
    void relaxedCapIsHigherButStillEnforced() {
        String action = uniqueAction();
        int strictCap = IpRateLimiter.getStrictCap();
        int relaxedCap = IpRateLimiter.getRelaxedCap();

        assertTrue(relaxedCap > strictCap, "The relaxed threshold must be strictly above the strict one");

        // Past the strict cap but under the relaxed one: a recognized device still gets through.
        for (int i = 0; i < strictCap + 1; i++) {
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, IP, true));
        }

        // ...but the relaxation is a higher ceiling, never an exemption (a stolen device token or a
        // shared-NAT IP must still hit a backstop).
        for (int i = strictCap + 1; i < relaxedCap; i++) {
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, IP, true));
        }
        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(action, IP, true),
                "The relaxed threshold must remain a ceiling, not an exemption");
    }

    @Test
    @DisplayName("Two actions from the same IP are counted separately")
    void actionsAreCountedIndependently() {
        String actionA = uniqueAction();
        String actionB = uniqueAction();

        for (int i = 0; i < IpRateLimiter.getStrictCap(); i++) {
            IpRateLimiter.assertNotRateLimited(actionA, IP, false);
        }
        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(actionA, IP, false));

        // Exhausting "login" must not lock the user out of OTP verification too.
        assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(actionB, IP, false),
                "A saturated action must not block the other actions");
    }

    @Test
    @DisplayName("Two IPs on the same action are counted separately")
    void ipsAreCountedIndependently() {
        String action = uniqueAction();

        for (int i = 0; i < IpRateLimiter.getStrictCap(); i++) {
            IpRateLimiter.assertNotRateLimited(action, "198.51.100.1", false);
        }
        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(action, "198.51.100.1", false));

        assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, "198.51.100.2", false),
                "A saturated IP must not block the other IPs");
    }

    @Test
    @DisplayName("A null/blank IP fails open rather than blocking every caller")
    void missingIpIsANoOp() {
        String action = uniqueAction();

        // No request context (a non-web caller): there is nothing to key on.
        for (int i = 0; i < IpRateLimiter.getStrictCap() * 3; i++) {
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, null, false));
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, "  ", false));
        }
    }

    @Test
    @DisplayName("The admin view exposes counts, never the IP itself")
    void activeWindowsNeverExposeTheRawIp() {
        String action = uniqueAction();
        String ip = "192.0.2.55";

        IpRateLimiter.assertNotRateLimited(action, ip, false);
        IpRateLimiter.assertNotRateLimited(action, ip, false);

        var window = IpRateLimiter.listActiveWindows().stream()
                .filter(w -> w.key().startsWith(action + ":"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("The active window should be listed"));

        assertEquals(2, window.count(), "The counter must reflect the recorded attempts");
        // The whole point of hashing the IP: the admin panel can show volume per anonymous source,
        // never which source.
        assertTrue(window.key().startsWith(action + ":"), "The key must remain prefixed by the action");
        assertFalse(window.key().contains(ip), "The key must never contain the IP in clear");
    }

    @Test
    @DisplayName("A realm's view lists that realm's windows only")
    void windowsAreListedPerRealm() {
        String realmA = "realmA-" + UUID.randomUUID();
        String realmB = "realmB-" + UUID.randomUUID();
        IpRateLimiter.assertNotRateLimited("login:" + realmA, IP, false);
        IpRateLimiter.assertNotRateLimited("login:" + realmB, IP, false);

        var seenFromA = IpRateLimiter.listActiveWindows(realmA);

        assertEquals(1, seenFromA.size(), "Only one window belongs to realm A");
        assertTrue(seenFromA.getFirst().key().startsWith("login:" + realmA + ":"));
    }
}
