package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Realms;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.internal.ServerStartTest;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules ServletSecurityFilter applies to a session before every request. */
@Tag("access")
@Tag("slow")
class SessionRulesTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    @AfterEach
    void restoreDefaults() {
        // Persisted per realm (the configuration database, whose test file outlives the JVM).
        Realms.setSessionTimeout(HOST_REALM, SessionTimeout.DEFAULT);
        Realms.setSessionTimeout(TECHNICAL_REALM, SessionTimeout.DEFAULT);
    }

    private static String loginOnHost(HttpSession session) {
        String email = "rules-" + UUID.randomUUID() + "@example.com";
        Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
        return signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session).idUser();
    }

    /** The technical realm refuses logins by design; its context is opened directly. */
    private static void openTechnicalRealm(HttpSession session) {
        SecurityContext.getHttp(session, AppContext.get().getConfig(TECHNICAL_REALM), TECHNICAL_REALM)
                .login(new UserId("u-" + UUID.randomUUID()), session);
    }

    @Test
    @DisplayName("A restart signs everybody out, and the login page says why")
    void restartSignsOut() {
        HttpSession session = new FakeHttpSession();
        loginOnHost(session);
        assertEquals(Set.of(), SessionRules.closeRealmsOfEarlierStart(session), "Same start");

        ServerStartTest.openedBeforeAStopOf(session, Duration.ofSeconds(20));
        SessionRules.enforce(session, System.currentTimeMillis());

        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertEquals("T10ConnectionClosedByRestart", Auth.consumeConnectionClosed(HOST_REALM, session).orElseThrow());

        loginOnHost(session);
        SessionRules.enforce(session, System.currentTimeMillis());
        assertTrue(Auth.isAuthenticated(HOST_REALM, session), "Signed in again: this start's session");
    }

    @Test
    @DisplayName("A second factor still waited for does not outlive a restart")
    void restartClosesAnAwaitedSecondFactor() {
        HttpSession session = new FakeHttpSession();
        SecurityContext context = SecurityContext.getHttp(session, AppContext.get().getConfig(HOST_REALM), HOST_REALM);
        context.setAwaiting2Fa(new UserId("u-" + UUID.randomUUID()), session);
        ServerStartTest.openedBeforeAStopOf(session, Duration.ofSeconds(20));

        assertEquals(Set.of(HOST_REALM), SessionRules.closeRealmsOfEarlierStart(session));
    }

    @Test
    @DisplayName("A realm that keeps its sessions keeps them through a short stop, and only a short one")
    void realmKeepsItsSessions() {
        Realms.setSessionKeptOnRestart(HOST_REALM, true);
        try {
            HttpSession session = new FakeHttpSession();
            loginOnHost(session);
            openTechnicalRealm(session);
            ServerStartTest.openedBeforeAStopOf(session, Duration.ofSeconds(20));
            assertEquals(Set.of(TECHNICAL_REALM), SessionRules.closeRealmsOfEarlierStart(session));
            assertTrue(Auth.isAuthenticated(HOST_REALM, session));

            ServerStartTest.openedBeforeAStopOf(session, Duration.ofHours(1));
            assertEquals(Set.of(HOST_REALM), SessionRules.closeRealmsOfEarlierStart(session));
        } finally {
            Realms.setSessionKeptOnRestart(HOST_REALM, false);
        }
    }

    @Test
    @DisplayName("A blocked account is logged out of its realm, and its login page says why")
    void blockedAccountIsLoggedOut() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "session-rules-test", Duration.ofMinutes(1));
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

            assertFalse(Auth.isAuthenticated(HOST_REALM, session));
            assertTrue(Auth.consumeAccountBlocked(HOST_REALM, session));
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A block made right after a check reaches the session at its next request")
    void blockAfterACheckIsNotWaitedFor() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));

        // The cached "not blocked" must not stand for its minute: the block moved the change count
        // the cache is tied to.
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "session-rules-test", Duration.ofMinutes(1));
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));
            assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }

    @Test
    @DisplayName("A lifted block lets the account straight back in")
    void unblockIsNotWaitedFor() {
        HttpSession session = new FakeHttpSession();
        String email = "rules-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "session-rules-test", Duration.ofMinutes(1));
        assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

        Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        signedIn(Auth.login(HOST_REALM, email, PASSWORD, null, null, session), HOST_REALM, session);

        // Without the change count, the cached "blocked" closed the fresh login again for a minute.
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));
        assertTrue(Auth.isAuthenticated(HOST_REALM, session));
    }

    @Test
    @DisplayName("A cached block does not close the next account that logs into the same realm")
    void cachedBlockDoesNotCloseTheNextAccount() {
        HttpSession session = new FakeHttpSession();
        String blockedAccount = loginOnHost(session);
        Admin.blockAccountWithoutProof(HOST_REALM, blockedAccount, "session-rules-test", Duration.ofMinutes(1));
        try {
            assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));

            loginOnHost(session);
            assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));
            assertTrue(Auth.isAuthenticated(HOST_REALM, session));
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, blockedAccount);
        }
    }

    @Test
    @DisplayName("A session still open on an account deleted elsewhere is closed at its next request")
    void deletedAccountSessionIsClosed() {
        HttpSession session = new FakeHttpSession();
        String idUser = loginOnHost(session);
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(session));

        // Deleted from another session
        com.projectt48.T10.service.RgpdService.deleteRealm(HOST_REALM, idUser);

        assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(session));
        assertFalse(Auth.isAuthenticated(HOST_REALM, session));
        assertTrue(Auth.consumeSessionExpired(HOST_REALM, session));
        assertFalse(Auth.consumeAccountBlocked(HOST_REALM, session), "A deleted account is not a blocked account");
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
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "session-rules-test", Duration.ofMinutes(1));
        try {
            SessionRules.enforce(session, System.currentTimeMillis());

            // Sized before the block was applied, the container would still hold sixty minutes for
            // a realm that is already closed.
            assertEquals(List.of(TECHNICAL_REALM), Auth.getAuthenticatedRealms(session));
            assertEquals(5 * 60, session.getMaxInactiveInterval());
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, idUser);
        }
    }
}
