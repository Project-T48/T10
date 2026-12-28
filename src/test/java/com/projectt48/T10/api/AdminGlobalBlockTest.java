package com.projectt48.T10.api;

import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.exceptions.StrongerAccountException;
import com.projectt48.T10.functions.AdminAuditLogger;
import com.projectt48.T10.security.BruteForceGuard;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Who may block an account from a screen: on a realm, an administrator of that realm; on every
 * realm, an administrator of every realm the account is linked to.
 */
@Tag("administration")
@Tag("slow")
class AdminGlobalBlockTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private record Account(String email, String idUser) {
    }

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    private static Account register(String realmId) {
        String email = "blocage-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
        return new Account(email, idUser);
    }

    private static Account administrator(String realmId) {
        Account account = register(realmId);
        Roles.addRole(realmId, account.idUser(), Role.ADMIN);
        return account;
    }

    private static void logIn(HttpSession session, String realmId, Account account) {
        signedIn(Auth.login(realmId, account.email(), PASSWORD, null, null, session), realmId, session);
    }

    /** An account on the host realm, given the second realm too by its owner. */
    private static String accountOnBothRealms() {
        Account account = register(HOST_REALM);
        HttpSession own = new FakeHttpSession();
        logIn(own, HOST_REALM, account);
        joinRealmAsOwner(SECOND_HOST_REALM, account.email(), "u-" + UUID.randomUUID(), PASSWORD,
                HOST_REALM, own);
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
                () -> Admin.blockAccount(null, target, BlockDuration.ONE_HOUR, session));
        assertTrue(Admin.getActiveBlock(SECOND_HOST_REALM, target).isEmpty(), "A refusal must not write anything");

        // Its own realm, it administers.
        Admin.blockAccount(HOST_REALM, target, BlockDuration.ONE_HOUR, session);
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
        Admin.blockAccount(null, target, BlockDuration.ONE_HOUR, session);
        try {
            assertNull(Admin.getActiveBlock(SECOND_HOST_REALM, target).orElseThrow().idRealm(), "A global block");
        } finally {
            Admin.unblockAccount(null, target, session);
        }
        assertTrue(Admin.getActiveBlock(HOST_REALM, target).isEmpty());
    }

    @Test
    @DisplayName("Whoever manages accounts does not act on an account holding more of T10 than they do")
    void aStrongerAccountIsLeftAlone() {
        Account strong = register(HOST_REALM);
        Roles.addRole(HOST_REALM, strong.idUser(), Role.ADMIN);
        Roles.addRole(HOST_REALM, strong.idUser(), Role.DEV);
        Account administrator = administrator(HOST_REALM);
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, administrator);

        assertThrows(StrongerAccountException.class,
                () -> Admin.blockAccount(HOST_REALM, strong.idUser(), BlockDuration.ONE_HOUR, session));
        assertThrows(StrongerAccountException.class,
                () -> Admin.demandPasswordRotation(HOST_REALM, strong.idUser(), session));
        assertThrows(StrongerAccountException.class,
                () -> Admin.demandSecondFactorRenewal(HOST_REALM, strong.idUser(), session));
        assertTrue(Admin.getActiveBlock(HOST_REALM, strong.idUser()).isEmpty());

        // As strong as they are: theirs to block.
        Account equal = administrator(HOST_REALM);
        Admin.blockAccount(HOST_REALM, equal.idUser(), BlockDuration.ONE_HOUR, session);
        Admin.unblockAccount(HOST_REALM, equal.idUser(), session);
    }

    @Test
    @DisplayName("A lockout is lifted by an administrator of its own realm only")
    void aLockoutIsLiftedOnItsRealm() {
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, administrator(HOST_REALM));
        String key = "login:" + SECOND_HOST_REALM + ":somebody@example.com";
        BruteForceGuard.recordFailure(key);

        assertThrows(IllegalArgumentException.class, () -> Admin.unlockLockout(HOST_REALM, key, session));
        assertFalse(BruteForceGuard.listActiveLockouts(SECOND_HOST_REALM).isEmpty());

        String own = "login:" + HOST_REALM + ":somebody@example.com";
        BruteForceGuard.recordFailure(own);
        Admin.unlockLockout(HOST_REALM, own, session);
        assertTrue(BruteForceGuard.listActiveLockouts(HOST_REALM).stream().noneMatch(l -> l.key().equals(own)));
        BruteForceGuard.recordSuccess(key);
    }

    @Test
    @DisplayName("Blocking on a realm takes ADMIN on that realm")
    void realmBlockNeedsThatRealm() {
        String target = accountOnBothRealms();
        Account hostAdministrator = administrator(HOST_REALM);
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, hostAdministrator);

        assertThrows(IllegalArgumentException.class,
                () -> Admin.blockAccount(SECOND_HOST_REALM, target, BlockDuration.ONE_HOUR, session));
        assertThrows(IllegalArgumentException.class, () -> Admin.unblockAccount(SECOND_HOST_REALM, target, session));
    }

    @Test
    @DisplayName("The author of a block is the session's account on that realm, whichever realm is displayed")
    void theAuthorIsTheOneOfTheRealm() {
        String target = register(HOST_REALM).idUser();
        Account here = administrator(HOST_REALM);
        HttpSession session = new FakeHttpSession();
        logIn(session, HOST_REALM, here);
        logIn(session, SECOND_HOST_REALM, administrator(SECOND_HOST_REALM));

        assertEquals(here.idUser(), AdminAuditLogger.actorOf(session, HOST_REALM));
        Admin.blockAccount(HOST_REALM, target, BlockDuration.PERMANENT, session);
        try {
            assertEquals(here.idUser(), Admin.getActiveBlock(HOST_REALM, target).orElseThrow().idUserOrderBlock());
        } finally {
            Admin.unblockAccount(HOST_REALM, target, session);
        }
        assertThrows(IllegalArgumentException.class,
                () -> Admin.blockAccount(HOST_REALM, target, BlockDuration.UNBLOCK, session));
        assertThrows(IllegalArgumentException.class,
                () -> Admin.blockAccount(HOST_REALM, here.idUser(), BlockDuration.ONE_DAY, session), "Oneself");
    }
}
