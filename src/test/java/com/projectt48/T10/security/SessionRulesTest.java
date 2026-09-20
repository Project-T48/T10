package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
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

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rules ServletSecurityFilter applies to a session before every request.
 * <p>
 * The kill switch reads its JVM flag once, at class initialisation, and cannot be engaged from a
 * test: closeEveryRealm, which it triggers, is exercised directly.
 */
class SessionRulesTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    @AfterEach
    void restoreDefaults() {
        // Persisted per realm (RealmConfigOverrideStore writes a file that outlives the JVM).
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.DEFAULT);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.DEFAULT);
    }

    private static String loginOnHost(HttpSession session) {
        String email = "rules-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        return assertInstanceOf(AuthResult.Success.class,
                Auth.login(HOST_REALM, email, PASSWORD, null, null, session)).idUser();
    }

    /** The technical realm refuses logins by design; its context is opened directly. */
    private static void openTechnicalRealm(HttpSession session) {
        SecurityContext.getHttp(session, AppContext.get().getConfig(TECHNICAL_REALM), TECHNICAL_REALM)
                .login(new RecordIdUser("u-" + UUID.randomUUID()), session);
    }

    @Test
    @DisplayName("A blocked account is logged out of its realm, and its login page says why")
    void blockedAccountIsLoggedOut() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        Admin.blockAccount(HOST_REALM, idUser, "session-rules-test", MINUTE);
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

            assertFalse(Auth.isAuthenticated(HOST_REALM, session));
            assertTrue(Auth.consumeAccountBlocked(HOST_REALM, session));
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A block made right after a check reaches the session at its next request")
    void blockAfterACheckIsNotWaitedFor() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));

        // The cached "not blocked" must not stand for its minute: the block moved the change count
        // the cache is tied to. Found on the runtime walkthrough, where a blocked visitor kept
        // working until the minute ran out.
        Admin.blockAccount(HOST_REALM, idUser, "session-rules-test", MINUTE);
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));
            assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A lifted block lets the account straight back in")
    void unblockIsNotWaitedFor() {
        HttpSession session = new FakeHttpSession();
        String email = "rules-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué")).idUser();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        Admin.blockAccount(HOST_REALM, idUser, "session-rules-test", MINUTE);
        assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

        Admin.unblockAccount(HOST_REALM, idUser);
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));

        // Without the change count, the cached "blocked" closed the fresh login again for a minute.
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));
        assertTrue(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("A cached block does not close the next account that logs into the same realm")
    void cachedBlockDoesNotCloseTheNextAccount() {
        HttpSession session = new FakeHttpSession();
        String blockedAccount = loginOnHost(session);
        Admin.blockAccount(HOST_REALM, blockedAccount, "session-rules-test", MINUTE);
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

            loginOnHost(session);
            assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));
            assertTrue(Auth.isAuthenticated(HOST_REALM, session));
        } finally {
            Admin.unblockAccount(HOST_REALM, blockedAccount);
        }
    }

    @Test
    @DisplayName("A session still open on an account deleted elsewhere is closed at its next request")
    void deletedAccountSessionIsClosed() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));

        // Deleted from another session — by its owner, or an erasure; this session knew nothing of it, and
        // its cached answer was not a minute old.
        com.projectt48.T10.Service.Rgpd.deleteRealm(HOST_REALM, idUser);

        assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(Auth.consumeSessionExpired(HOST_REALM, session));
        assertFalse(Auth.consumeAccountBlocked(HOST_REALM, session), "Un compte supprimé n'est pas un compte bloqué");
    }

    @Test
    @DisplayName("Under the kill switch, every realm of the session is closed")
    void killSwitchClosesEveryRealm() {
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        openTechnicalRealm(session);

        SessionRules.closeEveryRealm(session);

        assertEquals(List.of(), Auth.getAuthenticatedRealms(session));
    }

    @Test
    @DisplayName("enforce() closes an idle realm and leaves the others")
    void enforceClosesIdleRealms() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.SIXTY_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        openTechnicalRealm(session);
        long now = System.currentTimeMillis();
        session.setAttribute(RealmIdleExpiry.activityAttribute(HOST_REALM), now - 6 * MINUTE);
        session.setAttribute(RealmIdleExpiry.activityAttribute(TECHNICAL_REALM), now - 6 * MINUTE);

        SessionRules.enforce(session, now);

        assertEquals(List.of(HOST_REALM), Auth.getAuthenticatedRealms(session));
        assertEquals(60 * 60, session.getMaxInactiveInterval());
    }

    @Test
    @DisplayName("enforce() sizes the container on the realms left after closing the blocked ones")
    void enforceSizesTheContainerLast() {
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.SIXTY_MINUTES);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.FIVE_MINUTES);
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        openTechnicalRealm(session);
        Admin.blockAccount(HOST_REALM, idUser, "session-rules-test", MINUTE);
        try {
            SessionRules.enforce(session, System.currentTimeMillis());

            // Sized before the block was applied, the container would still hold sixty minutes
            // for a realm that is already closed.
            assertEquals(List.of(TECHNICAL_REALM), Auth.getAuthenticatedRealms(session));
            assertEquals(5 * 60, session.getMaxInactiveInterval());
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
    }
}
