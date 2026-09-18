package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.IdentityLinkRequiredException;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One identity on another realm: never by typing its address into a registration, only at its owner's
 * explicit request, from an account they are logged into and whose password they type again.
 * <p>
 * A registration used to join an existing identity by its email, which nobody verified: whoever typed a
 * person's address shared that person's identity from then on.
 */
class AccountLinkTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String OTHER_PASSWORD = "AutreMotDePasse2024!";

    private String email;
    private String idUser;
    private HttpSession session;

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void accountOnHost() {
        // A fresh account per test: the password check counts failures per email.
        email = "lien-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow();
        session = new FakeHttpSession();
    }

    private void logInOnHost() {
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    private List<String> realms() {
        return AppContext.get().getUserService().realmIds(idUser);
    }

    @Test
    @DisplayName("Registering an address already used on another realm is refused, and joins nothing")
    void registrationDoesNotJoinAnExistingIdentity() {
        assertThrows(IdentityLinkRequiredException.class,
                () -> Accounts.registerAccount(SECOND_HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD));

        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Logged in and confirming its password, the owner links the identity to another realm")
    void ownerLinksTheIdentity() {
        logInOnHost();
        String username = "u-" + UUID.randomUUID();

        assertEquals(idUser, Accounts.linkAccountToRealm(HOST_REALM, PASSWORD, SECOND_HOST_REALM, username,
                OTHER_PASSWORD, session).orElseThrow());

        AuthResult.Success onSecondRealm = assertInstanceOf(AuthResult.Success.class,
                Auth.login(SECOND_HOST_REALM, email, OTHER_PASSWORD, null, null, new FakeHttpSession()));
        assertEquals(idUser, onSecondRealm.idUser(), "La même identité, avec le mot de passe propre au realm rejoint");
        assertEquals(username, Accounts.getUsername(SECOND_HOST_REALM, idUser));
        assertTrue(Roles.hasRole(SECOND_HOST_REALM, idUser, Role.USER));
        assertFalse(Auth.isAuthenticated(SECOND_HOST_REALM, session), "Rattacher ne connecte pas au realm rejoint");
    }

    @Test
    @DisplayName("A wrong password proves nothing, and links nothing")
    void wrongPasswordLinksNothing() {
        logInOnHost();

        assertThrows(IdentityProofRefusedException.class, () -> Accounts.linkAccountToRealm(HOST_REALM,
                "MauvaisMotDePasse1!", SECOND_HOST_REALM, "u-" + UUID.randomUUID(), OTHER_PASSWORD, session));

        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("Without a login on the account's realm, nothing is linked — the password alone is not enough")
    void passwordWithoutLoginLinksNothing() {
        assertThrows(IllegalArgumentException.class, () -> Accounts.linkAccountToRealm(HOST_REALM, PASSWORD,
                SECOND_HOST_REALM, "u-" + UUID.randomUUID(), OTHER_PASSWORD, session));

        assertEquals(List.of(HOST_REALM), realms());
    }

    @Test
    @DisplayName("A realm the identity already holds is not linked twice")
    void alreadyLinkedRealmIsRefused() {
        logInOnHost();
        Accounts.linkAccountToRealm(HOST_REALM, PASSWORD, SECOND_HOST_REALM, "u-" + UUID.randomUUID(), OTHER_PASSWORD, session)
                .orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> Accounts.linkAccountToRealm(HOST_REALM, PASSWORD,
                SECOND_HOST_REALM, "u-" + UUID.randomUUID(), OTHER_PASSWORD, session));
    }

    @Test
    @DisplayName("A realm closed to sign-ups is not joined")
    void closedRealmIsNotJoined() {
        logInOnHost();

        assertTrue(Accounts.linkAccountToRealm(HOST_REALM, PASSWORD, TECHNICAL_REALM, "u-" + UUID.randomUUID(),
                OTHER_PASSWORD, session).isEmpty());
        assertEquals(List.of(HOST_REALM), realms());
    }
}
