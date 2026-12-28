package com.projectt48.T10.service;

import com.projectt48.T10.api.Accounts;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.internal.PendingOrder;
import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What an account asked to have done at its next connection. */
@Tag("registration")
@Tag("slow")
class PendingOrderServiceTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private PendingOrderService orders;
    private String idUser;

    @BeforeEach
    void account() {
        orders = AppContext.get().getPendingOrderService();
        idUser = Accounts.registerAccount(HOST_REALM, "ordre-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD).orElseThrow().idUser();
    }

    @Test
    @DisplayName("A new account starts with an order for its first keys, and asking twice is one order")
    void aNewAccountIsOwedItsFirstKeys() {
        // However it was created
        assertEquals(List.of(PendingOrderType.addKey),
                orders.waitingFor(HOST_REALM, idUser).stream().map(PendingOrder::type).toList());

        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        List<PendingOrder> waiting = orders.waitingFor(HOST_REALM, idUser);
        assertEquals(1, waiting.size(), "Asking twice for the same thing is the same order");
        assertEquals(PendingOrderType.addKey, waiting.getFirst().type());
        assertEquals(HOST_REALM, waiting.getFirst().realmId());
    }

    @Test
    @DisplayName("Carrying an order out hands over the keys and takes the order away")
    void carryingOutProducesTheKeysAndClearsTheRow() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        List<String> handed = orders.carryOut(HOST_REALM, idUser, PendingOrderType.addKey);

        assertFalse(handed.isEmpty(), "An account without keys receives a set");
        assertTrue(orders.waitingFor(HOST_REALM, idUser).isEmpty(),
                "The order goes when it is executed, and not before");
    }

    @Test
    @DisplayName("An order is not transitive: only the realm it was asked from carries it out")
    void anOrderIsNotTransitive() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);

        // Realms do not ask the same thing of the people who sign in to them.
        assertTrue(orders.waitingFor(SECOND_HOST_REALM, idUser).isEmpty(),
                "Signing in elsewhere collects nothing");
        assertEquals(1, orders.waitingFor(HOST_REALM, idUser).size());
    }

    @Test
    @DisplayName("Placing again does not renew the delay of an order already waiting")
    void askingAgainDoesNotRenewTheDelay() {
        orders.place(HOST_REALM, idUser, PendingOrderType.resetKey);
        long first = orders.waitingFor(HOST_REALM, idUser).getFirst().createdAt();

        orders.place(HOST_REALM, idUser, PendingOrderType.resetKey);

        assertEquals(first, orders.waitingFor(HOST_REALM, idUser).getFirst().createdAt(),
                "Otherwise an order is kept alive indefinitely by asking for it again");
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
        assertTrue(PendingOrderType.eraseIdentity.needsTheHost());
        assertFalse(PendingOrderType.eraseIdentity.expires());
    }

    @Test
    @DisplayName("A reset replaces a waiting top-up, and a top-up beside a reset adds nothing")
    void resetAndAddAreExclusive() {
        // The account starts with the addKey its creation ordered.
        assertTrue(orders.place(HOST_REALM, idUser, PendingOrderType.resetKey));
        assertEquals(List.of(PendingOrderType.resetKey), types());

        assertTrue(orders.place(HOST_REALM, idUser, PendingOrderType.addKey));
        assertEquals(List.of(PendingOrderType.resetKey), types(), "A reset already gives a complete set");
    }

    @Test
    @DisplayName("An erasure replaces every other order, and refuses new ones while it waits")
    void anErasureStandsAlone() {
        orders.place(HOST_REALM, idUser, PendingOrderType.exportData);
        assertEquals(2, types().size());

        assertTrue(orders.place(HOST_REALM, idUser, PendingOrderType.eraseAccount));
        assertEquals(List.of(PendingOrderType.eraseAccount), types());

        assertFalse(orders.place(HOST_REALM, idUser, PendingOrderType.resetKey));
        assertFalse(orders.place(HOST_REALM, idUser, PendingOrderType.exportData));
        assertEquals(List.of(PendingOrderType.eraseAccount), types());

        // The latest erasure asked is the one that stands.
        assertTrue(orders.place(HOST_REALM, idUser, PendingOrderType.eraseIdentity));
        assertEquals(List.of(PendingOrderType.eraseIdentity), types());
    }

    @Test
    @DisplayName("A superseded order carries out nothing, even if a session had marked it ready")
    void aSupersededOrderDoesNothing() {
        orders.place(HOST_REALM, idUser, PendingOrderType.eraseAccount);

        // The creation's addKey is gone: collecting it now must mint nothing.
        assertTrue(orders.carryOut(HOST_REALM, idUser, PendingOrderType.addKey).isEmpty());
    }

    @Test
    @DisplayName("Any waiting order can be withdrawn; an erasure withdrawn lets new orders in again")
    void anOrderCanBeWithdrawn() {
        assertTrue(orders.withdraw(HOST_REALM, idUser, PendingOrderType.addKey));
        assertFalse(orders.withdraw(HOST_REALM, idUser, PendingOrderType.addKey), "Nothing to withdraw");
        orders.place(HOST_REALM, idUser, PendingOrderType.exportData);
        orders.place(HOST_REALM, idUser, PendingOrderType.eraseAccount);

        assertTrue(orders.withdraw(HOST_REALM, idUser, PendingOrderType.eraseAccount));

        // What the erasure replaced does not come back.
        assertTrue(types().isEmpty());
        assertTrue(orders.place(HOST_REALM, idUser, PendingOrderType.exportData));
        assertEquals(List.of(PendingOrderType.exportData), types());
    }

    private List<PendingOrderType> types() {
        return orders.waitingFor(HOST_REALM, idUser).stream().map(PendingOrder::type).toList();
    }

    @Test
    @DisplayName("Erasing an account forgets what it had asked for")
    void erasureForgetsTheOrders() {
        orders.place(HOST_REALM, idUser, PendingOrderType.addKey);
        orders.place(HOST_REALM, idUser, PendingOrderType.exportData);
        assertEquals(2, orders.waitingFor(HOST_REALM, idUser).size());

        orders.forget(HOST_REALM, idUser);

        assertTrue(orders.waitingFor(HOST_REALM, idUser).isEmpty(),
                "Erasing an account's data on a realm takes away what had been asked there");
    }
}
