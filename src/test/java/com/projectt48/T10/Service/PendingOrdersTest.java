package com.projectt48.T10.Service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What an account asked to have done at its next connection.
 * <p>
 * The point of the mechanism is that the proof is the <b>authentication</b> and not the password:
 * an account created by an identity provider has a password nobody has ever seen, so it could
 * obtain no rescue key, and could set no password either — that costs a key. These tests hold the
 * bookkeeping that lets a reconnection pay instead.
 */
class PendingOrdersTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private PendingOrders orders;
    private String idUser;

    @BeforeEach
    void account() {
        orders = AppContext.get().getPendingOrders();
        idUser = Accounts.registerAccount(HOST_REALM, "ordre-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
    }

    @Test
    @DisplayName("An order waits until it is carried out, and asking twice is one order")
    void anOrderWaitsAndDoesNotPileUp() {
        assertTrue(orders.waitingFor(HOST_REALM, idUser).isEmpty());

        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        List<PendingOrder> waiting = orders.waitingFor(HOST_REALM, idUser);
        assertEquals(1, waiting.size(), "Demander deux fois la même chose est le même ordre");
        assertEquals(PendingOrderType.addKey, waiting.getFirst().type());
        assertEquals(HOST_REALM, waiting.getFirst().realmId());
    }

    @Test
    @DisplayName("Carrying an order out hands over the keys and takes the order away")
    void carryingOutProducesTheKeysAndClearsTheRow() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        List<String> handed = orders.carryOut(HOST_REALM, idUser, PendingOrderType.addKey);

        assertFalse(handed.isEmpty(), "Un compte sans clé en reçoit un jeu");
        assertTrue(orders.waitingFor(HOST_REALM, idUser).isEmpty(),
                "L'ordre part quand il est exécuté, et pas avant");
    }

    @Test
    @DisplayName("An order is not transitive: only the realm it was asked from carries it out")
    void anOrderIsNotTransitive() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        // Realms do not ask the same thing of the people who sign in to them. If an order could be
        // collected wherever the identity happens to have an account, the realm with the loosest
        // sign-in would pay for the strictest one's demand — and the person who asked would never
        // see it happen.
        assertTrue(orders.waitingFor(SECOND_HOST_REALM, idUser).isEmpty(),
                "Se connecter ailleurs ne récolte rien");
        assertEquals(1, orders.waitingFor(HOST_REALM, idUser).size());
    }

    @Test
    @DisplayName("Placing again does not renew the delay of an order already waiting")
    void askingAgainDoesNotRenewTheDelay() {
        orders.place(HOST_REALM, idUser, PendingOrderType.resetKey);
        long first = orders.waitingFor(HOST_REALM, idUser).getFirst().createdAt();

        orders.place(HOST_REALM, idUser, PendingOrderType.resetKey);

        assertEquals(first, orders.waitingFor(HOST_REALM, idUser).getFirst().createdAt(),
                "Sinon on garde un ordre en vie indéfiniment en le redemandant");
    }

    @Test
    @DisplayName("What a person is owed does not expire; a grant they did not collect does")
    void onlySomeKindsExpire() {
        // Written on the type rather than guessed at the call site: a right is not lost by failing
        // to come back soon enough, and an obligation nobody can outwait is the whole point.
        assertTrue(PendingOrderType.resetKey.expires());
        assertTrue(PendingOrderType.addKey.expires());
        assertFalse(PendingOrderType.exportData.expires());
        assertFalse(PendingOrderType.eraseAccount.expires());

        assertFalse(PendingOrderType.resetKey.needsTheHost());
        assertTrue(PendingOrderType.exportData.needsTheHost());
        assertTrue(PendingOrderType.eraseAccount.needsTheHost());
    }

    @Test
    @DisplayName("An application that refuses leaves the order, and leaves the account whole")
    void aRefusingHostStopsEverything() {
        orders.setHostAgreement((realmId, user, type) -> false);
        try {
            orders.place(HOST_REALM, idUser, PendingOrderType.eraseAccount);

            orders.carryOut(HOST_REALM, idUser, PendingOrderType.eraseAccount);

            // Nothing erased on either side, and the order still there for the next connection.
            // T10 going first would leave the application holding data keyed on an identity that
            // no longer exists — unreachable, and unerasable.
            assertEquals(1, orders.waitingFor(HOST_REALM, idUser).size(),
                    "Un hôte qui refuse ne perd pas l'ordre");
            assertTrue(AppContext.get().getUserService().realmIds(idUser).contains(HOST_REALM),
                    "Et le compte n'est pas effacé");
        } finally {
            orders.setHostAgreement(null);
        }
    }

    @Test
    @DisplayName("Erasing an account forgets what it had asked for")
    void erasureForgetsTheOrders() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);
        orders.place(HOST_REALM, idUser, PendingOrderType.resetKey);
        assertEquals(2, orders.waitingFor(HOST_REALM, idUser).size());

        orders.forget(HOST_REALM, idUser);

        assertTrue(orders.waitingFor(HOST_REALM, idUser).isEmpty(),
                "Effacer les données d'un compte sur un realm emporte ce qu'il y avait demandé");
    }
}
