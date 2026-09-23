package com.projectt48.T10.api;

import com.projectt48.T10.Service.User;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.RgpdCategory;
import com.projectt48.T10.interfaces.T10Callbacks;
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
                HOST_REALM, owner));

        session = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, session));
    }

    /** Asks from the current session, then opens the next one — the order is ready only there. */
    private HttpSession nextSessionAfterAsking(PendingOrderType type) {
        switch (type) {
            case exportData -> Orders.askForDataExport(HOST_REALM, session);
            case eraseAccount -> Orders.askForErasure(HOST_REALM, session);
            case eraseIdentity -> Orders.askForIdentityErasure(HOST_REALM, session);
            default -> throw new IllegalArgumentException(type.name());
        }
        HttpSession next = new FakeHttpSession();
        assertInstanceOf(AuthResult.Success.class, Auth.login(HOST_REALM, email, PASSWORD, null, null, next));
        return next;
    }

    @Test
    @DisplayName("Nothing is exported or erased from the session that asked")
    void theAskingSessionGetsNothing() {
        Orders.askForDataExport(HOST_REALM, session);
        Orders.askForErasure(HOST_REALM, session);

        assertTrue(Rgpd.export(ExportFormat.JSON, HOST_REALM, RgpdCategory.all(), session).isEmpty());
        assertFalse(Rgpd.eraseAccount(HOST_REALM, session));
        assertTrue(AppContext.get().getUserService().realmIds(idUser).contains(HOST_REALM));
    }

    @Test
    @DisplayName("An export covers the realms the session is logged into as that account")
    void exportStopsAtTheSessionsOwnLogins() {
        HttpSession next = nextSessionAfterAsking(PendingOrderType.exportData);

        String export = Rgpd.export(ExportFormat.JSON, HOST_REALM, RgpdCategory.all(), next).orElseThrow();

        assertTrue(export.contains(HOST_REALM));
        assertFalse(export.contains(SECOND_HOST_REALM));
        assertTrue(Rgpd.export(ExportFormat.JSON, HOST_REALM, RgpdCategory.all(), next).isEmpty(),
                "L'ordre est consommé : un second export demande une nouvelle reconnexion");
    }

    @Test
    @DisplayName("Logged into the second realm as the same account, the export covers it too")
    void exportCoversAnotherRealmLoggedIntoAsTheSameAccount() {
        HttpSession next = nextSessionAfterAsking(PendingOrderType.exportData);
        assertInstanceOf(AuthResult.Success.class, Auth.login(SECOND_HOST_REALM, email, PASSWORD, null, null, next));

        String export = Rgpd.export(ExportFormat.JSON, HOST_REALM, RgpdCategory.all(), next).orElseThrow();

        assertTrue(export.contains(HOST_REALM));
        assertTrue(export.contains(SECOND_HOST_REALM));
    }

    @Test
    @DisplayName("Erasing everything leaves alone a realm the session did not log into, and the identity with it")
    void erasureStopsAtTheSessionsOwnLogins() {
        HttpSession next = nextSessionAfterAsking(PendingOrderType.eraseIdentity);

        assertTrue(Rgpd.eraseIdentity(HOST_REALM, next));

        User users = AppContext.get().getUserService();
        assertEquals(List.of(SECOND_HOST_REALM), users.realmIds(idUser));
        assertTrue(users.email(idUser).equalsIgnoreCase(email), "L'identité reste, tant qu'un realm y est lié");
        assertFalse(Auth.isAuthenticated(HOST_REALM, next));
    }

    @Test
    @DisplayName("An application that refuses an erasure stops it: nothing erased, order kept")
    void aRefusingApplicationStopsTheErasure() {
        T10Callbacks.AccountErasureRequestedListener refusing = (realmId, user) -> {
            throw new IllegalStateException("pas prête");
        };
        ApiSupport.ACCOUNT_ERASURE_LISTENERS.add(refusing);
        try {
            HttpSession next = nextSessionAfterAsking(PendingOrderType.eraseAccount);

            assertFalse(Rgpd.eraseAccount(HOST_REALM, next));

            assertTrue(AppContext.get().getUserService().realmIds(idUser).contains(HOST_REALM),
                    "L'application passe la première : si elle refuse, T10 n'efface rien");
            assertTrue(AppContext.get().getPendingOrders().waitingFor(HOST_REALM, idUser).stream()
                    .anyMatch(order -> order.type() == PendingOrderType.eraseAccount));
        } finally {
            ApiSupport.ACCOUNT_ERASURE_LISTENERS.remove(refusing);
        }
    }
}
