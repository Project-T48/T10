package com.projectt48.T10.api;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who may block an account from a screen: on a realm, an administrator of that realm; on every realm, an
 * administrator of every realm the account is linked to.
 * <p>
 * An administrator of a single realm used to offer, and set, a global block — cutting an account off from
 * realms that administrator had no say over.
 */
class AdminGlobalBlockTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final long MINUTE = 60_000L;

    private record Account(String email, String idUser) {
    }

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    private static Account register(String realmId) {
        String email = "blocage-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        return new Account(email, idUser);
    }

    private static Account administrator(String realmId) {
        Account account = register(realmId);
        Roles.addRole(realmId, account.idUser(), Role.ADMIN);
        return account;
    }

    private static void logIn(HttpSession session, String realmId, Account account) {
        assertInstanceOf(AuthResult.Success.class, Auth.login(realmId, account.email(), PASSWORD, null, null, session));
    }

    /** An account on the host realm, linked by its owner to the second realm. */
    private static String accountOnBothRealms() {
        Account account = register(HOST_REALM);
        HttpSession own = new FakeHttpSession();
        logIn(own, HOST_REALM, account);
        Accounts.linkAccountToRealm(HOST_REALM, PASSWORD, SECOND_HOST_REALM, "u-" + UUID.randomUUID(), PASSWORD, own)
                .orElseThrow();
        return account.idUser();
    }

    @Test
    @DisplayName("An administrator of one of the account's realms may not block it on every realm")
    void globalBlockNeedsEveryRealm() {
        String target = accountOnBothRealms();
        Account hostAdministrator = administrator(HOST_REALM);
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, hostAdministrator);

        assertFalse(Admin.canBlockGlobally(target, session));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.blockAccount(null, target, hostAdministrator.idUser(), MINUTE, session));
        assertTrue(Admin.getActiveBlock(SECOND_HOST_REALM, target).isEmpty(), "Un refus ne doit rien écrire");

        // Its own realm, it administers.
        Admin.blockAccount(HOST_REALM, target, hostAdministrator.idUser(), MINUTE, session);
        try {
            assertTrue(Admin.getActiveBlock(HOST_REALM, target).isPresent());
            assertTrue(Admin.getActiveBlock(SECOND_HOST_REALM, target).isEmpty());
        } finally {
            Admin.unblockAccount(HOST_REALM, target, session);
        }
    }

    @Test
    @DisplayName("Administrator of every realm of the account, the session blocks it everywhere")
    void globalBlockWithEveryRealm() {
        String target = accountOnBothRealms();
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, administrator(HOST_REALM));
        logIn(session, SECOND_HOST_REALM, administrator(SECOND_HOST_REALM));

        assertTrue(Admin.canBlockGlobally(target, session));
        Admin.blockAccount(null, target, "blocage-global", MINUTE, session);
        try {
            assertNull(Admin.getActiveBlock(SECOND_HOST_REALM, target).orElseThrow().idRealm(), "Un blocage global");
        } finally {
            Admin.unblockAccount(null, target, session);
        }
        assertTrue(Admin.getActiveBlock(HOST_REALM, target).isEmpty());
    }

    @Test
    @DisplayName("Blocking on a realm takes ADMIN on that realm")
    void realmBlockNeedsThatRealm() {
        String target = accountOnBothRealms();
        Account hostAdministrator = administrator(HOST_REALM);
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, hostAdministrator);

        assertThrows(IllegalArgumentException.class,
                () -> Admin.blockAccount(SECOND_HOST_REALM, target, hostAdministrator.idUser(), MINUTE, session));
        assertThrows(IllegalArgumentException.class, () -> Admin.unblockAccount(SECOND_HOST_REALM, target, session));
    }
}
