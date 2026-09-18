package com.projectt48.T10.security;

import com.projectt48.T10.interfaces.TooManyAttemptsException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Like IpRateLimiterTest, every case works under a freshly generated key so the class's
 * process-wide static state can't leak between tests.
 * <p>
 * Note on timing: BruteForceGuard's first backoff step is 2s, so tests assert on the *presence*
 * and growth of the delay (via listActiveLockouts) rather than sleeping through it — a test suite
 * that waits out exponential backoff would take minutes.
 */
class BruteForceGuardTest {

    private static String uniqueKey() {
        return "test:" + UUID.randomUUID();
    }

    @Test
    @DisplayName("An untouched key is not blocked")
    void freshKeyIsNotBlocked() {
        assertDoesNotThrow(() -> BruteForceGuard.assertNotBlocked(uniqueKey()));
    }

    @Test
    @DisplayName("One failure is enough to start throttling")
    void firstFailureStartsBackoff() {
        String key = uniqueKey();
        BruteForceGuard.recordFailure(key);

        TooManyAttemptsException blocked = assertThrows(TooManyAttemptsException.class,
                () -> BruteForceGuard.assertNotBlocked(key));
        assertTrue(blocked.getRetryAfterSeconds() > 0, "Le délai communiqué doit être exploitable par l'UI");
    }

    @Test
    @DisplayName("Each failure lengthens the required delay")
    void delayGrowsWithEachFailure() {
        String key = uniqueKey();

        BruteForceGuard.recordFailure(key);
        long afterOne = retryAfterFor(key);

        BruteForceGuard.recordFailure(key);
        BruteForceGuard.recordFailure(key);
        long afterThree = retryAfterFor(key);

        // The point of exponential backoff: a persistent attacker faces a rapidly rising cost,
        // rather than a flat delay they can simply wait out at a fixed rate.
        assertTrue(afterThree > afterOne,
                "Le délai après 3 échecs (" + afterThree + "s) doit dépasser celui après 1 (" + afterOne + "s)");
    }

    @Test
    @DisplayName("A success clears the accumulated failures")
    void successResetsTheCounter() {
        String key = uniqueKey();
        BruteForceGuard.recordFailure(key);
        BruteForceGuard.recordFailure(key);
        assertThrows(TooManyAttemptsException.class, () -> BruteForceGuard.assertNotBlocked(key));

        BruteForceGuard.recordSuccess(key);

        // A legitimate user who eventually types the right password must not stay throttled.
        assertDoesNotThrow(() -> BruteForceGuard.assertNotBlocked(key),
                "Une authentification réussie doit lever le verrou");
    }

    @Test
    @DisplayName("Failures on one key never throttle another")
    void keysAreIndependent() {
        String targeted = uniqueKey();
        String bystander = uniqueKey();

        for (int i = 0; i < 5; i++) {
            BruteForceGuard.recordFailure(targeted);
        }

        assertThrows(TooManyAttemptsException.class, () -> BruteForceGuard.assertNotBlocked(targeted));
        assertDoesNotThrow(() -> BruteForceGuard.assertNotBlocked(bystander),
                "Attaquer un compte ne doit pas verrouiller les autres");
    }

    @Test
    @DisplayName("The admin view lists blocked keys with their remaining delay")
    void activeLockoutsAreListedForAdmins() {
        String key = uniqueKey();
        BruteForceGuard.recordFailure(key);
        BruteForceGuard.recordFailure(key);

        BruteForceGuard.ActiveLockout lockout = BruteForceGuard.listActiveLockouts().stream()
                .filter(l -> l.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Le verrou actif devrait apparaître dans la vue admin"));

        assertEquals(2, lockout.failureCount(), "Le nombre d'échecs doit être exact");
        assertTrue(lockout.retryAfterSeconds() > 0, "Le délai restant doit être positif");
    }

    @Test
    @DisplayName("Listing lockouts does not itself unblock anything")
    void listingIsReadOnly() {
        String key = uniqueKey();
        BruteForceGuard.recordFailure(key);

        BruteForceGuard.listActiveLockouts();
        BruteForceGuard.listActiveLockouts();

        // The admin panel refreshes this view freely; it must never act as an accidental unlock.
        assertThrows(TooManyAttemptsException.class, () -> BruteForceGuard.assertNotBlocked(key),
                "Consulter la liste ne doit pas lever le verrou");
    }

    @Test
    @DisplayName("The admin unlock action releases exactly one key")
    void adminUnlockReleasesTheKey() {
        String key = uniqueKey();
        BruteForceGuard.recordFailure(key);
        BruteForceGuard.recordFailure(key);
        assertThrows(TooManyAttemptsException.class, () -> BruteForceGuard.assertNotBlocked(key));

        // What SecurityMonitor's "Débloquer" button calls.
        BruteForceGuard.recordSuccess(key);

        assertDoesNotThrow(() -> BruteForceGuard.assertNotBlocked(key));
        assertTrue(BruteForceGuard.listActiveLockouts().stream().noneMatch(l -> l.key().equals(key)),
                "La clé débloquée doit disparaître de la vue admin");
    }

    @Test
    @DisplayName("A realm's view lists that realm's lockouts only")
    void lockoutsAreListedPerRealm() {
        // The whole list gave an administrator of one realm the addresses under attack on every other realm.
        String realmA = "realmA-" + UUID.randomUUID();
        String realmB = "realmB-" + UUID.randomUUID();
        BruteForceGuard.recordFailure("login:" + realmA + ":alice@example.com");
        BruteForceGuard.recordFailure("login:" + realmB + ":bob@example.com");

        List<String> seenFromA = BruteForceGuard.listActiveLockouts(realmA).stream()
                .map(BruteForceGuard.ActiveLockout::key)
                .toList();

        assertEquals(List.of("login:" + realmA + ":alice@example.com"), seenFromA);
    }

    @Test
    @DisplayName("A key's realm is its second segment, whatever follows it")
    void realmIsTheSecondSegment() {
        assertEquals("T11", BruteForceGuard.realmOf("login:T11:someone@example.com"));
        assertEquals("T11", BruteForceGuard.realmOf("rescue:T11:un:identifiant"));
        assertNull(BruteForceGuard.realmOf("test:sans-realm"), "Une clé d'une autre forme n'appartient à aucun realm");
        assertNull(BruteForceGuard.realmOf(null));
    }

    private static long retryAfterFor(String key) {
        return BruteForceGuard.listActiveLockouts().stream()
                .filter(l -> l.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Clé attendue bloquée : " + key))
                .retryAfterSeconds();
    }
}
