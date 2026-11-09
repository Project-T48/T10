package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.records.RenewalLifetime;
import com.projectt48.T10.service.SessionRenewalService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A session renewed by token, never by password (0.0.172): each token spent once, a copy revoking
 * its lineage, every check of a login but the password, the arrival before anything usable, and the
 * cuts and the realm's lifetime ending lineages.
 */
@Tag("credentials")
@Tag("slow")
class SessionRenewalsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private String email;
    private String idUser;

    @BeforeEach
    void account() {
        email = "renouvellement-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "r-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        firstKeysNoted(HOST_REALM, idUser);
    }

    @AfterEach
    void defaultLifetime() {
        AppContext.get().getSessionRenewalService().setLifetime(HOST_REALM, RenewalLifetime.DEFAULT);
    }

    private HttpSession login() {
        HttpSession session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
        return session;
    }

    private static String token(HttpSession session) {
        return SessionRenewals.issue(HOST_REALM, session)
                .orElseThrow(() -> new AssertionError("No renewal token given")).token();
    }

    private static AuthResult renew(String token, HttpSession session) {
        return SessionRenewals.renew(HOST_REALM, token, null, session);
    }

    @Test
    @DisplayName("A token renews the session without a password, once; the session it opens is given the next")
    void renewsOnceAndHandsTheNext() {
        HttpSession first = login();
        String token = token(first);
        assertTrue(token.startsWith(SessionRenewalService.TOKEN_PREFIX));
        Auth.logout(HOST_REALM, first);

        HttpSession second = new FakeHttpSession();
        AuthResult renewed = renew(token, second);
        assertEquals(idUser, assertInstanceOf(AuthResult.Success.class, renewed).idUser());
        assertTrue(Auth.isAuthenticated(HOST_REALM, second));

        String next = token(second);
        assertNotEquals(token, next);
        Auth.logout(HOST_REALM, second);
        HttpSession third = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, renew(next, third), "The next token renews in its turn");
    }

    @Test
    @DisplayName("A spent token presented again is a copy: the lineage is revoked, its session closed")
    void copyRevokesTheLineage() {
        String token = token(login());
        HttpSession renewed = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, renew(token, renewed));
        String next = token(renewed);

        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(token, new FakeHttpSession()));

        assertFalse(Auth.isAuthenticated(HOST_REALM, renewed), "The session the lineage held is closed");
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(next, new FakeHttpSession()),
                "Revoked: its latest token renews nothing either");
    }

    @Test
    @DisplayName("A renewal replaces the session the lineage still holds")
    void renewalReplacesTheSessionHeld() {
        HttpSession held = login();
        String token = token(held);

        assertInstanceOf(AuthResult.Success.class, renew(token, new FakeHttpSession()));

        assertFalse(Auth.isAuthenticated(HOST_REALM, held));
        assertEquals(Optional.of(SessionRenewals.CLOSED_BY_RENEWAL), Auth.consumeConnectionClosed(HOST_REALM, held));
    }

    @Test
    @DisplayName("Anything owed: the renewal is held at its arrival, never usable")
    void owedIsHeldAtTheArrival() {
        HttpSession session = login();
        String token = token(session);
        assertTrue(Orders.ask(HOST_REALM, PendingOrderType.resetKey, session));
        Auth.logout(HOST_REALM, session);

        HttpSession renewed = new FakeHttpSession();
        assertInstanceOf(AuthResult.ArrivalRequired.class, renew(token, renewed));
        assertFalse(Auth.isAuthenticated(HOST_REALM, renewed));
        assertTrue(Arrival.isDue(HOST_REALM, renewed));
        assertTrue(SessionRenewals.issue(HOST_REALM, renewed).isEmpty(), "No token to a session that is not usable");
    }

    @Test
    @DisplayName("A blocked account is refused, its lineage kept for when the block ends")
    void blockedIsRefusedAndKept() {
        String token = token(login());
        Admin.blockAccount(HOST_REALM, idUser, "admin-test", BlockDuration.ONE_DAY.getMillis());
        try {
            assertInstanceOf(AuthResult.Blocked.class, renew(token, new FakeHttpSession()));
        } finally {
            Admin.unblockAccount(HOST_REALM, idUser);
        }
        assertInstanceOf(AuthResult.Success.class, renew(token, new FakeHttpSession()));
    }

    @Test
    @DisplayName("Logging out revokes the lineage; a session that ends of itself keeps it, listed in Connexions")
    void logoutRevokesEndingKeeps() {
        HttpSession ending = login();
        String token = token(ending);
        // Ends of itself (idle, as RealmIdleExpiry does): the lineage stays, and shows.
        Auth.logout(HOST_REALM, ending);
        HttpSession mine = login();
        List<ConnectionInfo> listed = Connections.list(HOST_REALM, mine);
        ConnectionInfo dormant = listed.stream().filter(ConnectionInfo::dormant).findFirst()
                .orElseThrow(() -> new AssertionError("The lineage is not listed: " + listed));
        assertTrue(dormant.renewable());

        HttpSession renewed = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, renew(token, renewed));
        String next = token(renewed);
        SessionRenewals.revoke(HOST_REALM, renewed);
        Auth.logout(HOST_REALM, renewed);
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(next, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A lineage cut from Connexions, for a rescue key, renews nothing any more")
    void cutFromConnections() {
        HttpSession ending = login();
        String token = token(ending);
        Auth.logout(HOST_REALM, ending);
        HttpSession mine = login();
        String dormant = Connections.list(HOST_REALM, mine).stream().filter(ConnectionInfo::dormant)
                .map(ConnectionInfo::connectionId).findFirst().orElseThrow();

        String key = RescueKeys.regenerateRescueKeys(HOST_REALM, idUser).getFirst();
        assertTrue(Connections.close(HOST_REALM, dormant, key, mine));

        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(token, new FakeHttpSession()));
        assertTrue(Connections.list(HOST_REALM, mine).stream().noneMatch(ConnectionInfo::dormant));
    }

    @Test
    @DisplayName("The realm's lifetime: 0 days renews nothing; past the hours unused, a token is refused")
    void realmLifetime() {
        String token = token(login());
        SessionRenewals.setLifetime(HOST_REALM, 0, 24);
        assertTrue(SessionRenewals.issue(HOST_REALM, login()).isEmpty());
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(token, new FakeHttpSession()));

        SessionRenewals.setLifetime(HOST_REALM, 7, 1);
        HttpSession session = login();
        String idle = token(session);
        String lineage = (String) session.getAttribute(SessionRenewalService.SESSION_ATTRIBUTE);
        AppContext.get().getSessionRenewalService().touch(lineage,
                System.currentTimeMillis() - TimeUnit.HOURS.toMillis(2));
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(idle, new FakeHttpSession()));
        assertEquals(new RenewalLifetime(7, 1), SessionRenewals.lifetime(HOST_REALM));
        assertThrows(IllegalArgumentException.class, () -> SessionRenewals.setLifetime(HOST_REALM, 7, 0));
    }

    @Test
    @DisplayName("Anything but a renewal token renews nothing — a password least of all")
    void onlyATokenRenews() {
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(PASSWORD, new FakeHttpSession()));
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew("t10r_inconnu_secret", new FakeHttpSession()));
        assertInstanceOf(AuthResult.InvalidCredentials.class, renew(null, new FakeHttpSession()));
    }
}
