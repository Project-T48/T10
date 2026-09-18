package com.projectt48.T10.api;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One session, two realms, two accounts: a role is asked of the account logged into each realm, never
 * of whichever account logged in last, never of the realm the session merely happens to be on.
 * <p>
 * The administration panel acted on the session's realm as soon as the account held the panel's role
 * on SOME realm: an administrator of one realm, logged into another as an ordinary account,
 * administered that other realm. The filter guarding anyRealm views asked every realm about the
 * account of the LAST login. Both now go through Roles#authenticatedRealmsWithRole, and so does the
 * rule granting DEV.
 */
class RolesAcrossRealmsTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private HttpSession session;

    private record Account(String email, String idUser) {
    }

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void freshSession() {
        session = new FakeHttpSession();
    }

    private static Account register(String realmId) {
        String email = "roles-" + UUID.randomUUID() + "@example.com";
        String idUser = Accounts.registerAccount(realmId, email, "u-" + UUID.randomUUID(), PASSWORD)
                .orElseThrow(() -> new AssertionError("La création du compte de test a échoué"));
        return new Account(email, idUser);
    }

    private void logIn(String realmId, Account account) {
        assertInstanceOf(AuthResult.Success.class,
                Auth.login(realmId, account.email(), PASSWORD, null, null, session));
    }

    @Test
    @DisplayName("A role counts only on the realm where the account logged into it holds it")
    void roleIsAskedOfEachRealmsOwnAccount() {
        Account ordinary = register(HOST_REALM);
        Account administrator = register(SECOND_HOST_REALM);
        Roles.addRole(SECOND_HOST_REALM, administrator.idUser(), Role.ADMIN);

        logIn(HOST_REALM, ordinary);
        logIn(SECOND_HOST_REALM, administrator);

        assertEquals(List.of(SECOND_HOST_REALM), Roles.authenticatedRealmsWithRole(session, Role.ADMIN),
                "Seul le second realm est administrable : sur le realm hôte, la session tient un compte ordinaire");
        assertTrue(Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.ADMIN));
    }

    @Test
    @DisplayName("The account of the last login lends no role to a realm logged into as another account")
    void lastLoginLendsNoRoleToOtherRealms() {
        Account ordinary = register(HOST_REALM);
        Account other = register(SECOND_HOST_REALM);
        // The same identity as `other`, administrator on the host realm — but the session is logged into
        // the host realm as `ordinary`, not as this account. Linked at its owner's request, from its login.
        logIn(SECOND_HOST_REALM, other);
        Accounts.linkAccountToRealm(SECOND_HOST_REALM, PASSWORD, HOST_REALM, "u-" + UUID.randomUUID(), PASSWORD, session)
                .orElseThrow();
        Roles.addRole(HOST_REALM, other.idUser(), Role.ADMIN);

        logIn(HOST_REALM, ordinary);
        logIn(SECOND_HOST_REALM, other);

        assertTrue(Roles.authenticatedRealmsWithRole(session, Role.ADMIN).isEmpty());
        assertFalse(Roles.hasRoleOnAnyAuthenticatedRealm(session, Role.ADMIN),
                "Le rôle du compte de la dernière connexion ne vaut pas sur un realm ouvert avec un autre compte");
    }

    @Test
    @DisplayName("DEV is granted on a realm only by a developer of that realm")
    void devIsGrantedPerRealm() {
        Account administrator = register(HOST_REALM);
        Roles.addRole(HOST_REALM, administrator.idUser(), Role.ADMIN);
        Account developer = register(SECOND_HOST_REALM);
        Roles.addRole(SECOND_HOST_REALM, developer.idUser(), Role.DEV);
        Account target = register(HOST_REALM);

        logIn(HOST_REALM, administrator);
        logIn(SECOND_HOST_REALM, developer);

        assertTrue(Admin.canGrantDevRole(SECOND_HOST_REALM, session));
        assertFalse(Admin.canGrantDevRole(HOST_REALM, session),
                "Développeur d'un realm, administrateur d'un autre : il n'y accorde pas DEV");
        assertThrows(IllegalArgumentException.class,
                () -> Admin.updateRoles(HOST_REALM, target.idUser(), Set.of(Role.USER, Role.DEV), session));
        assertFalse(Roles.hasRole(HOST_REALM, target.idUser(), Role.DEV), "Un refus ne doit rien écrire");
    }
}
