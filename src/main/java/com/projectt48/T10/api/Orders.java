package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Proof by reconnection: an order is placed while connected and carried out at the next connection
 * to the same realm.
 */
public final class Orders {

    private Orders() {
    }

    /**
     * Places any order — what a toggle turning on does.
     *
     * @return false when refused because an erasure is waiting
     */
    public static boolean ask(String realmId, PendingOrderType type, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Ordre " + type);
        return AppContext.get().getPendingOrderService().place(realmId, idUser, type);
    }

    /**
     * Withdraws a waiting order, before or after the reconnection that would carry it out.
     *
     * @return false when that order was not waiting
     */
    public static boolean withdraw(String realmId, PendingOrderType type, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Withdrawal of order " + type);
        ApiSupport.forgetOrderReady(session, realmId, type);
        return AppContext.get().getPendingOrderService().withdraw(realmId, idUser, type);
    }

    /** What waits for this account on this realm, whether or not this session may carry it out. */
    public static Set<PendingOrderType> waiting(String realmId, HttpSession session) {
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        if (idUser == null) {
            return Set.of();
        }
        Set<PendingOrderType> waiting = EnumSet.noneOf(PendingOrderType.class);
        AppContext.get().getPendingOrderService().waitingFor(realmId, idUser).forEach(order -> waiting.add(order.type()));
        return waiting;
    }

    /**
     * Whether the orders ready at this connection are still to be shown: true once per connection
     * that found some, so the first page shows them and the next ones do not again.
     */
    public static boolean takeOffer(String realmId, HttpSession session) {
        return ApiSupport.takeOrdersToOffer(session, realmId);
    }

    /**
     * Whether this session may carry out an order of this type on this realm. Never while its password or
     * its second factor has still to be replaced: whoever holds only what has to go would otherwise take
     * the account's data, or its new rescue keys.
     */
    public static boolean isReady(String realmId, PendingOrderType type, HttpSession session) {
        // Marked at login, and still waiting now: it may have been replaced, erased or expired
        // since.
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return idUser != null && !ApiSupport.isPasswordExpired(session, realmId)
                && !ApiSupport.isSecondFactorDue(session, realmId) && ApiSupport.ordersReady(session, realmId).contains(type)
                && AppContext.get().getPendingOrderService().isWaiting(realmId, idUser, type);
    }

    /** Whether the export or erasure this connection found ready is still to be offered once. */
    public static boolean hasOffer(String realmId, HttpSession session) {
        return ApiSupport.hasOrdersToOffer(session, realmId);
    }

    /**
     * The keys the key order this session may collect hands over, in clear — none valid yet: they
     * become the account's keys only once {@link #keysNoted} says so, and until then the old ones
     * still work. The same keys at every call, and at every connection until noted (the order keeps
     * them in its sealed document); empty when no key order is ready.
     */
    public static List<String> keysToNote(String realmId, HttpSession session) {
        try {
            return keysToNoteNow(realmId, session);
        } catch (RuntimeException failure) {
            // The order stays: the next login offers them again. Said here, once.
            LogAPI.warnFor("T10", "Orders", "[T10] Rescue keys not prepared on " + realmId + ": " + failure.getMessage());
            throw failure;
        }
    }

    private static List<String> keysToNoteNow(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Handover of rescue keys");
        Optional<PendingOrderType> order = readyKeyOrder(realmId, session);
        if (order.isEmpty()) {
            return List.of();
        }
        List<String> keys = AppContext.get().getPendingOrderService().prepareKeys(realmId, idUser, order.get());
        if (keys.isEmpty()) {
            // A set already full: nothing to note, the order is simply done.
            AppContext.get().getPendingOrderService().commitKeys(realmId, idUser, order.get(), List.of());
            ApiSupport.forgetOrderReady(session, realmId, order.get());
            return List.of();
        }
        ApiSupport.rememberKeysShown(session, realmId, keys);
        return keys;
    }

    /**
     * Its holder has noted the keys {@link #keysToNote} showed: they are stored, the order goes.
     *
     * @return false when they could not be — the order then stays, and the next connection offers
     * a new set
     */
    public static boolean keysNoted(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireArrivingAccount(realmId, session, "Rescue keys noted");
        Optional<PendingOrderType> order = readyKeyOrder(realmId, session);
        // Those the order keeps, provided they are the ones this session showed.
        List<String> keys = order.map(type -> AppContext.get().getPendingOrderService()
                .keysShown(realmId, idUser, type)).orElse(List.of());
        boolean shownHere = ApiSupport.wereKeysShown(session, realmId, keys);
        ApiSupport.rememberKeysShown(session, realmId, List.of());
        if (keys.isEmpty() || !shownHere) {
            return false;
        }
        ApiSupport.forgetOrderReady(session, realmId, order.get());
        return AppContext.get().getPendingOrderService().commitKeys(realmId, idUser, order.get(), keys);
    }

    /** The key order this session may collect — replacing the set before topping it up. */
    private static Optional<PendingOrderType> readyKeyOrder(String realmId, HttpSession session) {
        return Stream.of(PendingOrderType.resetKey, PendingOrderType.addKey)
                .filter(type -> isReady(realmId, type, session))
                .findFirst();
    }
}
