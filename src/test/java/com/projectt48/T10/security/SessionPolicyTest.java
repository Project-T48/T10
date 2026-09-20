package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/**
 * The session-expiry policy: which realm's timeout actually reaches the HTTP session.
 * <p>
 * The rule under test is the multi-realm one — the container keeps the longest — because it is
 * the only part that is not obvious: a browser session can hold authentications on several realms
 * at once while the container tracks a single expiry. Each realm is closed on its own timeout by
 * RealmIdleExpiry (see RealmIdleExpiryTest), so anything shorter would end the relaxed realms
 * together with the strictest one.
 */
class SessionPolicyTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    @AfterEach
    void restoreDefaults() {
        // Persisted per realm (RealmConfigOverrideStore writes an XML file that outlives the JVM),
        // so a test leaving a 5-minute policy behind would silently change every later run.
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.DEFAULT);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.DEFAULT);
    }

    private String registerAndLogin(HttpSession session) {
        String email = "session-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        return email;
    }

    @Test
    @DisplayName("A realm with no configured timeout uses the default")
    void defaultWhenUnset() {
        assertEquals(SessionTimeout.DEFAULT, Realms.getSessionTimeout(HOST_REALM));
    }

    @Test
    @DisplayName("An anonymous session takes the visited realm's timeout")
    void anonymousSessionUsesVisitedRealm() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();

        // Nobody authenticated: the login screen's own session is still bounded.
        assertEquals(SessionTimeout.FIVE_MINUTES,
                SessionPolicy.resolve(session, AppContext.get().getConfig(HOST_REALM)));
    }

    @Test
    @DisplayName("An authenticated session takes its realm's timeout, not the visited one")
    void authenticatedSessionUsesItsOwnRealm() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.TEN_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.SIXTY_MINUTES);
        HttpSession session = new FakeHttpSession();
        registerAndLogin(session);

        // Visiting a page that resolves to the technical realm must not grant that realm's
        // sixty minutes to a session whose only authentication is on the ten-minute realm.
        assertEquals(SessionTimeout.TEN_MINUTES,
                SessionPolicy.resolve(session, AppContext.get().getConfig(TECHNICAL_REALM)));
    }

    @Test
    @DisplayName("A session authenticated on several realms is kept for the longest timeout")
    void severalRealmsKeepTheLongest() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.TEN_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.SIXTY_MINUTES);
        HttpSession session = new FakeHttpSession();
        registerAndLogin(session);
        // The technical realm refuses logins by design; its context is opened directly.
        SecurityContext.getHttp(session, AppContext.get().getConfig(TECHNICAL_REALM), TECHNICAL_REALM)
                .login(new RecordIdUser("u-" + UUID.randomUUID()), session);

        // The ten-minute realm is closed on its own (RealmIdleExpiry); ten minutes here would take
        // the sixty-minute realm down with it.
        assertEquals(SessionTimeout.SIXTY_MINUTES,
                SessionPolicy.resolve(session, AppContext.get().getConfig(HOST_REALM)));
    }

    @Test
    @DisplayName("apply() writes the resolved timeout onto the session, in seconds")
    void applyWritesMaxInactiveInterval() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIFTEEN_MINUTES);
        HttpSession session = new FakeHttpSession();
        registerAndLogin(session);

        SessionPolicy.apply(session, AppContext.get().getConfig(HOST_REALM));

        assertEquals(15 * 60, session.getMaxInactiveInterval());
    }

    @Test
    @DisplayName("Lowering a realm's timeout takes effect without re-authenticating")
    void changeAppliesToAnAlreadyOpenSession() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.SIXTY_MINUTES);
        HttpSession session = new FakeHttpSession();
        registerAndLogin(session);
        SessionPolicy.apply(session, AppContext.get().getConfig(HOST_REALM));
        assertEquals(60 * 60, session.getMaxInactiveInterval());

        // An admin tightening the policy from the configuration screen must not have to wait for
        // everyone to log out — the next navigation re-applies it.
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.FIVE_MINUTES);
        SessionPolicy.apply(session, AppContext.get().getConfig(HOST_REALM));

        assertEquals(5 * 60, session.getMaxInactiveInterval());
    }

    @Test
    @DisplayName("apply() tolerates a null session")
    void applyIgnoresNullSession() {
        SessionPolicy.apply(null, AppContext.get().getConfig(HOST_REALM));
    }

    @Test
    @DisplayName("fromMinutes falls back to the default for an unknown or absent value")
    void unknownMinuteCountFallsBack() {
        // 0 is what a realm configuration file written before this setting existed deserializes
        // to — it must not produce a session that expires immediately.
        assertEquals(SessionTimeout.DEFAULT, SessionTimeout.fromMinutes(0));
        assertEquals(SessionTimeout.DEFAULT, SessionTimeout.fromMinutes(7));
        assertEquals(SessionTimeout.FIVE_MINUTES, SessionTimeout.fromMinutes(5));
    }

    @Test
    @DisplayName("Every option converts to its exact second count")
    void secondsMatchMinutes() {
        for (SessionTimeout timeout : SessionTimeout.values()) {
            assertEquals(timeout.getMinutes() * 60, timeout.getSeconds(), timeout.name());
        }
    }
}
