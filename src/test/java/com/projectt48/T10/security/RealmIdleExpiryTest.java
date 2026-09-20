package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static com.projectt48.T10.context.SecurityContext.AuthStatus.ANONYMOUS;
import static com.projectt48.T10.context.SecurityContext.AuthStatus.AUTHENTICATED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Per-realm idle expiry: each realm of a session ends on its own timeout, counted from its own
 * activity, and the others stay.
 * <p>
 * Driven through the HttpSession, the way the Vaadin interceptor and the servlet filter drive it.
 * The interceptor's Vaadin side — session lock, UI removal, the browser reloading — needs a
 * running Vaadin service and is left to runtime checks.
 */
class RealmIdleExpiryTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    @AfterEach
    void restoreDefaults() {
        // Persisted per realm (RealmConfigOverrideStore writes a file that outlives the JVM).
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.DEFAULT);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.DEFAULT);
    }

    private static AppConfig config(String realmId) {
        return AppContext.get().getConfig(realmId);
    }

    private static SecurityContext.AuthStatus status(HttpSession session, String realmId) {
        return SecurityContext.getHttp(session, config(realmId), realmId).getStatus();
    }

    private static void loginOnHost(HttpSession session) {
        String email = "idle-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    /** The technical realm refuses logins by design; its context is opened directly. */
    private static void openTechnicalRealm(HttpSession session) {
        SecurityContext.getHttp(session, config(TECHNICAL_REALM), TECHNICAL_REALM)
                .login(new RecordIdUser("u-" + UUID.randomUUID()), session);
    }

    private static void lastActive(HttpSession session, String realmId, long now, long minutesAgo) {
        session.setAttribute(RealmIdleExpiry.activityAttribute(realmId), now - minutesAgo * MINUTE);
    }

    @Test
    @DisplayName("A realm is idle once its own timeout is reached since its own activity, not before")
    void eachRealmUsesItsOwnTimeout() {
        Map<String, SessionTimeout> timeouts = new LinkedHashMap<>();
        timeouts.put("strict", SessionTimeout.FIVE_MINUTES);
        timeouts.put("relaxed", SessionTimeout.SIXTY_MINUTES);
        long now = 100 * MINUTE;

        assertEquals(Set.of(), RealmIdleExpiry.idleRealms(timeouts,
                Map.of("strict", now - 5 * MINUTE + 1, "relaxed", now - 5 * MINUTE + 1), now));
        assertEquals(Set.of("strict"), RealmIdleExpiry.idleRealms(timeouts,
                Map.of("strict", now - 5 * MINUTE, "relaxed", now - 5 * MINUTE), now));
        assertEquals(Set.of("strict", "relaxed"), RealmIdleExpiry.idleRealms(timeouts,
                Map.of("strict", now - 60 * MINUTE, "relaxed", now - 60 * MINUTE), now));
        // Each realm against its own activity: the strict one idle, the relaxed one just used.
        assertEquals(Set.of("strict"), RealmIdleExpiry.idleRealms(timeouts,
                Map.of("strict", now - 6 * MINUTE, "relaxed", now), now));
    }

    @Test
    @DisplayName("The strict realm expires alone; the relaxed one stays logged in")
    void strictRealmExpiresAlone() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.SIXTY_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        openTechnicalRealm(session);
        long now = System.currentTimeMillis();
        lastActive(session, HOST_REALM, now, 6);
        lastActive(session, TECHNICAL_REALM, now, 6);

        assertEquals(Set.of(HOST_REALM), RealmIdleExpiry.expireIdleRealms(session, now));

        assertEquals(ANONYMOUS, status(session, HOST_REALM));
        assertEquals(AUTHENTICATED, status(session, TECHNICAL_REALM));
        // The expired realm's login page says why; the other realm has nothing to say.
        assertTrue(Auth.consumeSessionExpired(HOST_REALM, session));
        assertFalse(Auth.consumeSessionExpired(TECHNICAL_REALM, session));
    }

    @Test
    @DisplayName("Activity on one realm does not keep another realm alive")
    void activityOnOneRealmDoesNotKeepAnotherAlive() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.SIXTY_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        openTechnicalRealm(session);
        long now = System.currentTimeMillis();
        lastActive(session, HOST_REALM, now, 6);
        // The visitor kept working — on the other realm. Counted for the whole session, that kept the
        // stricter realm open however long it had been left alone.
        lastActive(session, TECHNICAL_REALM, now, 0);

        assertEquals(Set.of(HOST_REALM), RealmIdleExpiry.expireIdleRealms(session, now));
        assertEquals(ANONYMOUS, status(session, HOST_REALM));
        assertEquals(AUTHENTICATED, status(session, TECHNICAL_REALM));
    }

    @Test
    @DisplayName("Within its timeout, a realm stays logged in")
    void activeRealmStays() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        long now = System.currentTimeMillis();
        lastActive(session, HOST_REALM, now, 4);

        assertEquals(Set.of(), RealmIdleExpiry.expireIdleRealms(session, now));
        assertEquals(AUTHENTICATED, status(session, HOST_REALM));
    }

    @Test
    @DisplayName("Logging in counts as activity on the realm logged into")
    void loginRecordsActivity() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        // Activity from long before the login — an identity provider round trip, say. Counting from
        // there would close the realm the moment it opened.
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), System.currentTimeMillis() - 30 * MINUTE);

        long before = System.currentTimeMillis();
        loginOnHost(session);
        long after = System.currentTimeMillis();

        assertEquals(Set.of(), RealmIdleExpiry.expireIdleRealms(session, before + 4 * MINUTE));
        assertEquals(Set.of(HOST_REALM), RealmIdleExpiry.expireIdleRealms(session, after + 6 * MINUTE));
    }

    @Test
    @DisplayName("A realm waiting for its second factor expires too")
    void pendingSecondFactorExpires() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        SecurityContext.getHttp(session, config(HOST_REALM), HOST_REALM)
                .setAwaiting2Fa(new RecordIdUser("u-" + UUID.randomUUID()), session);
        long now = System.currentTimeMillis();
        lastActive(session, HOST_REALM, now, 6);

        // A password entered and left there must not stay usable beyond the realm's timeout.
        assertEquals(Set.of(HOST_REALM), RealmIdleExpiry.expireIdleRealms(session, now));
        assertEquals(ANONYMOUS, status(session, HOST_REALM));
    }

    @Test
    @DisplayName("A realm open with no activity recorded starts counting now, rather than guess")
    void realmWithoutActivityStartsCountingNow() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        session.removeAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM));
        long now = System.currentTimeMillis();

        assertEquals(Set.of(), RealmIdleExpiry.expireIdleRealms(session, now));
        assertEquals(now, RealmIdleExpiry.lastActivity(session, HOST_REALM));
    }

    @Test
    @DisplayName("Activity never moves backwards")
    void activityNeverMovesBackwards() {
        HttpSession session = new FakeHttpSession();

        // Concurrent requests can report out of order; the latest activity is the one that counts.
        RealmIdleExpiry.recordActivity(session, HOST_REALM, 2_000L);
        RealmIdleExpiry.recordActivity(session, HOST_REALM, 1_000L);

        assertEquals(2_000L, RealmIdleExpiry.lastActivity(session, HOST_REALM));
        assertEquals(0L, RealmIdleExpiry.lastActivity(session, TECHNICAL_REALM));
    }
}
