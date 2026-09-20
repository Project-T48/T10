package com.projectt48.T10.api;

import com.projectt48.T10.Service.User;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.testing.AppContextTestBase;
import com.projectt48.T10.testing.FakeHttpSession;
import com.projectt48.modelUnify.enums.ExportFormat;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which realms a person's export, and their erasure, cover.
 * <p>
 * One identity can hold accounts on several realms. Export and erasure used to reach every realm of the
 * identity — and a registration used to join an identity by an address nobody verified, so whoever
 * registered someone else's address on one realm could read that person's data on every other realm, and
 * delete their accounts there. Registrations no longer join (identities are linked at their owner's
 * request, see AccountLinkTest), and export and erasure cover the realm of the rescue key and the other
 * realms the session is logged into as the same account.
 */
class RgpdScopeTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private String email;
    private String idUser;
    private HttpSession session;

    @BeforeAll
    static void secondRealm() {
        registerSecondHostRealm();
    }

    @BeforeEach
    void oneIdentityOnTwoRealms() {
        email = "rgpd-portee-" + UUID.randomUUID() + "@example.com";
        idUser = Accounts.registerAccount(HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();

        // The same identity on the second realm, at its owner's request: a registration of the address
        // there files a request, which its owner approves. It logs nothing in on the second realm.
        HttpSession owner = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, owner));
        assertEquals(idUser, joinRealmAsOwner(SECOND_HOST_REALM, email, "u-" + UUID.randomUUID(), PASSWORD,
                HOST_REALM, PASSWORD, owner));

        session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    private String rescueKey() {
        return RescueKeys.regenerateRescueKeys(HOST_REALM, idUser).getFirst();
    }

    @Test
    @DisplayName("An export covers the realms the session is logged into as that account, not every realm of the identity")
    void exportStopsAtTheSessionsOwnLogins() {
        String export = Rgpd.getDataRGPJ(ExportFormat.JSON, HOST_REALM, idUser, rescueKey(), RgpdCategory.all(), session);

        assertTrue(export.contains(HOST_REALM), "Le realm de la clé de secours doit figurer dans l'export");
        assertFalse(export.contains(SECOND_HOST_REALM),
                "Un realm où la session ne s'est pas connectée avec ce compte ne doit pas être exporté");
    }

    @Test
    @DisplayName("Logged into the second realm as the same account, the export covers it too")
    void exportCoversAnotherRealmLoggedIntoAsTheSameAccount() {
        assertInstanceOf(AuthResult.Success.class, Auth.login(SECOND_HOST_REALM, email, PASSWORD, null, null, session));

        String export = Rgpd.getDataRGPJ(ExportFormat.JSON, HOST_REALM, idUser, rescueKey(), RgpdCategory.all(), session);

        assertTrue(export.contains(HOST_REALM));
        assertTrue(export.contains(SECOND_HOST_REALM));
    }

    @Test
    @DisplayName("Without a session, the export is the realm of the rescue key alone")
    void sessionlessExportIsOneRealm() {
        String export = Rgpd.getDataRGPJ(ExportFormat.JSON, HOST_REALM, idUser, rescueKey());

        assertTrue(export.contains(HOST_REALM));
        assertFalse(export.contains(SECOND_HOST_REALM));
    }

    @Test
    @DisplayName("Erasing everything leaves alone a realm the session did not log into, and the identity with it")
    void erasureStopsAtTheSessionsOwnLogins() {
        Rgpd.deleteAllRealmData(HOST_REALM, idUser, rescueKey(), session);

        User users = AppContext.get().getUserService();
        assertEquals(List.of(SECOND_HOST_REALM), users.realmIds(idUser),
                "Le compte du second realm doit survivre : la session ne s'y était pas connectée");
        assertTrue(users.email(idUser).equalsIgnoreCase(email), "L'identité reste, tant qu'un realm y est lié");
        assertFalse(Auth.isAuthenticated(HOST_REALM, session), "La session est déconnectée du realm effacé");
    }
}
