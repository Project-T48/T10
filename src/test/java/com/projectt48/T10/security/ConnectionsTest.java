package com.projectt48.T10.security;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.api.Admin;
import com.projectt48.T10.api.Auth;
import com.projectt48.T10.api.Connections;
import com.projectt48.T10.api.RescueKeys;
import com.projectt48.T10.api.SessionRenewals;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.service.UserService;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttp;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mon compte → Connexions: an account's connections listed and cut one by one for a rescue key, the
 * emergency lock, and every connection closed when the password changes.
 */
@Tag("access")
@Tag("slow")
class ConnectionsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String NEW_PASSWORD = "NouveauMotDePasse2024!";

    /** An account of its own, so a test's cuts and locks reach nobody else's. */
    private record Account(String idUser, String email) {
    }

    private static Account newAccount() {
        String email = "connexions-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(HOST_REALM, email, "c-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("Creating the test account failed")).idUser();
        return new Account(idUser, email);
    }

    private static HttpSession login(Account account, String password) {
        HttpSession session = new FakeHttpSession();
        signedIn(Auth.login(HOST_REALM, account.email(), password, null, null, session), HOST_REALM, session);
        return session;
    }

    /** The account's other connection, as {@code asking} sees it listed. */
    private static String otherConnection(HttpSession asking) {
        return Connections.list(HOST_REALM, asking).stream()
                .filter(connection -> !connection.current())
                .map(ConnectionInfo::connectionId)
                .findFirst()
                .orElseThrow(() -> new AssertionError("No other connection in the list"));
    }

    private static String currentId(HttpSession session) {
        return Connections.list(HOST_REALM, session).stream()
                .filter(ConnectionInfo::current)
                .map(ConnectionInfo::connectionId)
                .findFirst()
                .orElseThrow();
    }

    @Test
    @DisplayName("Each login of the account is listed, the asking one first; another account's are not")
    void connectionsAreListed() {
        Account account = newAccount();
        HttpSession first = login(account, PASSWORD);
        HttpSession second = login(account, PASSWORD);
        HttpSession stranger = login(newAccount(), PASSWORD);

        List<ConnectionInfo> listed = Connections.list(HOST_REALM, first);

        assertEquals(2, listed.size(), "The account's two connections, nothing else: " + listed);
        assertTrue(listed.getFirst().current(), "Its own first");
        assertFalse(listed.get(1).current());
        assertEquals(1, Connections.list(HOST_REALM, stranger).size());
        assertTrue(Auth.isAuthenticated(HOST_REALM, second));
    }

    @Test
    @DisplayName("Cutting a connection costs a key and closes it at once; its login page says why")
    void cuttingCostsAKey() {
        Account account = newAccount();
        HttpSession mine = login(account, PASSWORD);
        HttpSession other = login(account, PASSWORD);
        String target = otherConnection(mine);

        assertThrows(IdentityProofRefusedException.class,
                () -> Connections.close(HOST_REALM, target, "INVENTED-KEY", mine));
        assertTrue(Auth.isAuthenticated(HOST_REALM, other), "A wrong key cuts nothing");

        assertTrue(Connections.close(HOST_REALM, target, rescueKeyOf(HOST_REALM, mine), mine));

        assertFalse(Auth.isAuthenticated(HOST_REALM, other));
        assertTrue(Auth.isAuthenticated(HOST_REALM, mine), "Only the targeted connection is cut");
        assertEquals(Optional.of(Connections.CLOSED_BY_HOLDER), Auth.consumeConnectionClosed(HOST_REALM, other));
        assertEquals(1, Connections.list(HOST_REALM, mine).size());
    }

    @Test
    @DisplayName("Another account's connection is not cut, and no key is spent on it")
    void anotherAccountsConnectionIsNotCut() {
        Account account = newAccount();
        HttpSession mine = login(account, PASSWORD);
        HttpSession stranger = login(newAccount(), PASSWORD);
        String strangerConnection = currentId(stranger);
        String key = rescueKeyOf(HOST_REALM, mine);
        int keysBefore = RescueKeys.countRemainingRescueKeys(HOST_REALM, account.idUser());

        assertFalse(Connections.close(HOST_REALM, strangerConnection, key, mine));

        assertTrue(Auth.isAuthenticated(HOST_REALM, stranger));
        assertEquals(keysBefore, RescueKeys.countRemainingRescueKeys(HOST_REALM, account.idUser()),
                "Nothing to cut: the key is not spent");
    }

    @Test
    @DisplayName("The emergency lock closes every connection and blocks the account, by its holder, for the developer's duration")
    void emergencyLock() {
        Account account = newAccount();
        HttpSession mine = login(account, PASSWORD);
        HttpSession other = login(account, PASSWORD);
        long before = System.currentTimeMillis();
        try {
            Connections.emergencyLock(HOST_REALM, rescueKeyOf(HOST_REALM, mine), mine);

            assertFalse(Auth.isAuthenticated(HOST_REALM, mine), "The one that locks too");
            assertFalse(Auth.isAuthenticated(HOST_REALM, other));
            assertEquals(Optional.of(Connections.CLOSED_BY_EMERGENCY_LOCK), Auth.consumeConnectionClosed(HOST_REALM, other));

            AccountBlock block = Admin.getActiveBlock(HOST_REALM, account.idUser()).orElseThrow();
            assertTrue(Connections.isEmergencyLock(account.idUser(), block), "Set by the holder themselves");
            assertEquals(HOST_REALM, block.idRealm(), "This realm only");
            long expectedEnd = before + Duration.ofDays(1).toMillis();
            assertTrue(block.timestampEnd() >= expectedEnd && block.timestampEnd() < expectedEnd + 60_000L,
                    "The default duration: one day");

            assertInstanceOf(AuthResult.Blocked.class,
                    Auth.login(HOST_REALM, account.email(), PASSWORD, null, null, new FakeHttpSession()));
        } finally {
            Admin.unblockAccountWithoutProof(HOST_REALM, account.idUser());
        }
        // Lifted by an administrator: the account logs in again.
        accepted(Auth.login(HOST_REALM, account.email(), PASSWORD, null, null, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A password change closes the account's other connections, and keeps the session making it")
    void passwordChangeClosesTheOthers() {
        Account account = newAccount();
        HttpSession changing = login(account, PASSWORD);
        HttpSession other = login(account, PASSWORD);
        HttpServletRequest previous = CurrentHttpRequest.set(new FakeHttp.Request().session(changing).build());
        try {
            assertTrue(Accounts.updatePasswordWithoutProof(HOST_REALM, account.idUser(), NEW_PASSWORD, NEW_PASSWORD));
        } finally {
            CurrentHttpRequest.set(previous);
        }

        assertTrue(Auth.isAuthenticated(HOST_REALM, changing), "The session that changes the password stays");
        assertFalse(Auth.isAuthenticated(HOST_REALM, other));
        assertEquals(Optional.of(UserService.CLOSED_BY_PASSWORD_CHANGE), Auth.consumeConnectionClosed(HOST_REALM, other));
        // Its next requests do not close it either: it is dated from the cut.
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(changing));
        assertTrue(Auth.isAuthenticated(HOST_REALM, changing));
    }

    @Test
    @DisplayName("A password change revokes the account's renewal lineages — the one of the session changing it aside")
    void passwordChangeRevokesTheRenewals() {
        Account account = newAccount();
        firstKeysNoted(HOST_REALM, account.idUser());
        SessionRenewals.setPolicy(HOST_REALM, com.projectt48.T10.records.RenewalPolicy.enabled(7, 24));
        HttpSession changing = login(account, PASSWORD);
        String kept = SessionRenewals.issue(HOST_REALM, changing).orElseThrow().token();
        String cut = SessionRenewals.issue(HOST_REALM, login(account, PASSWORD)).orElseThrow().token();
        HttpServletRequest previous = CurrentHttpRequest.set(new FakeHttp.Request().session(changing).build());
        try {
            assertTrue(Accounts.updatePasswordWithoutProof(HOST_REALM, account.idUser(), NEW_PASSWORD, NEW_PASSWORD));
        } finally {
            CurrentHttpRequest.set(previous);
        }

        assertInstanceOf(AuthResult.InvalidCredentials.class,
                SessionRenewals.renew(HOST_REALM, cut, null, new FakeHttpSession()));
        assertInstanceOf(AuthResult.Success.class,
                SessionRenewals.renew(HOST_REALM, kept, null, new FakeHttpSession()));
    }

    @Test
    @DisplayName("A session this server does not list is closed at its next request when it opened before the cut")
    void unlistedSessionIsClosedByTheDate() {
        Account account = newAccount();
        HttpSession unlisted = login(account, PASSWORD);
        // As after a restart, or on another server: the session holds its stamp, the list lost it.
        ConnectionRegistry.sessionEnded(unlisted);

        // A rescue: changed with no session of the account making it.
        assertTrue(Accounts.updatePasswordWithoutProof(HOST_REALM, account.idUser(), NEW_PASSWORD, NEW_PASSWORD));
        assertTrue(Auth.isAuthenticated(HOST_REALM, unlisted), "Outside the list: not closed on the spot");

        assertEquals(Set.of(HOST_REALM), SessionRules.closeBlockedRealms(unlisted));
        assertFalse(Auth.isAuthenticated(HOST_REALM, unlisted));
        assertEquals(Optional.of(SessionRules.CLOSED_BY_CUT), Auth.consumeConnectionClosed(HOST_REALM, unlisted));

        // A login after the cut is not concerned.
        HttpSession after = login(account, NEW_PASSWORD);
        assertEquals(Set.of(), SessionRules.closeBlockedRealms(after));
        assertTrue(Auth.isAuthenticated(HOST_REALM, after));
    }

    @Test
    @DisplayName("A session the list lost comes back in it at its next request, under the same connection")
    void lostSessionIsListedAgain() {
        Account account = newAccount();
        HttpSession mine = login(account, PASSWORD);
        HttpSession restored = login(account, PASSWORD);
        String before = currentId(restored);
        ConnectionRegistry.sessionEnded(restored);
        assertEquals(1, Connections.list(HOST_REALM, mine).size(), "A finished session leaves the list");

        SessionRules.closeBlockedRealms(restored);

        assertEquals(before, currentId(restored));
        assertEquals(2, Connections.list(HOST_REALM, mine).size());
    }

    @Test
    @DisplayName("The emergency lock lasts one day unless the developer says otherwise, and never 'unblock'")
    void emergencyLockDuration() {
        assertEquals(BlockDuration.ONE_DAY, new AppConfig(T11.class).getEmergencyLock());
        assertEquals(BlockDuration.SEVEN_DAYS,
                new AppConfig(T11.class).withEmergencyLock(BlockDuration.SEVEN_DAYS).withAppName("Autre").getEmergencyLock(),
                "Kept by the other settings");
        assertThrows(IllegalArgumentException.class,
                () -> new AppConfig(T11.class).withEmergencyLock(BlockDuration.UNBLOCK));
    }
}
