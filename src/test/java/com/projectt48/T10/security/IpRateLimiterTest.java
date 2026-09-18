package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
                    "La tentative " + attempt + "/" + cap + " doit passer");
        }

        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(action, IP, false),
                "La tentative " + (cap + 1) + " doit être refusée");
    }

    @Test
    @DisplayName("A recognized device raises the cap without removing it")
    void relaxedCapIsHigherButStillEnforced() {
        String action = uniqueAction();
        int strictCap = IpRateLimiter.getStrictCap();
        int relaxedCap = IpRateLimiter.getRelaxedCap();

        assertTrue(relaxedCap > strictCap, "Le seuil assoupli doit être strictement supérieur au strict");

        // Past the strict cap but under the relaxed one: a recognized device still gets through.
        for (int i = 0; i < strictCap + 1; i++) {
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, IP, true));
        }

        // ...but the relaxation is a higher ceiling, never an exemption (a stolen device token
        // or a shared-NAT IP must still hit a backstop).
        for (int i = strictCap + 1; i < relaxedCap; i++) {
            assertDoesNotThrow(() -> IpRateLimiter.assertNotRateLimited(action, IP, true));
        }
        assertThrows(TooManyAttemptsException.class,
                () -> IpRateLimiter.assertNotRateLimited(action, IP, true),
                "Le seuil assoupli doit rester un plafond, pas une exemption");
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
                "Une action saturée ne doit pas bloquer les autres actions");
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
                "Une IP saturée ne doit pas bloquer les autres IP");
    }

    @Test
    @DisplayName("A null/blank IP fails open rather than blocking every caller")
    void missingIpIsANoOp() {
        String action = uniqueAction();

        // No request context (a non-web caller): there is nothing to key on. Deliberately fails
        // open — the alternative would throttle a shared "unknown" bucket, i.e. block everyone.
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
                .orElseThrow(() -> new AssertionError("La fenêtre active devrait être listée"));

        assertEquals(2, window.count(), "Le compteur doit refléter les tentatives enregistrées");
        // The whole point of hashing the IP: the admin panel can show volume per anonymous
        // source, never which source. A regression here would leak IPs into the UI.
        assertTrue(window.key().startsWith(action + ":"), "La clé doit rester préfixée par l'action");
        assertFalse(window.key().contains(ip), "La clé ne doit jamais contenir l'IP en clair");
    }

    @Test
    @DisplayName("A realm's view lists that realm's windows only")
    void windowsAreListedPerRealm() {
        String realmA = "realmA-" + UUID.randomUUID();
        String realmB = "realmB-" + UUID.randomUUID();
        IpRateLimiter.assertNotRateLimited("login:" + realmA, IP, false);
        IpRateLimiter.assertNotRateLimited("login:" + realmB, IP, false);

        var seenFromA = IpRateLimiter.listActiveWindows(realmA);

        assertEquals(1, seenFromA.size(), "Une seule fenêtre appartient au realm A");
        assertTrue(seenFromA.getFirst().key().startsWith("login:" + realmA + ":"));
    }
}
