package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.vaadin.flow.server.VaadinSession;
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

    public static boolean ask(String realmId, PendingOrderType type, VaadinSession session) {
        return ask(realmId, type, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Withdraws a waiting order, before or after the reconnection that would carry it out.
     *
     * @return false when that order was not waiting
     */
    public static boolean withdraw(String realmId, PendingOrderType type, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Withdrawal of order " + type);
        ApiSupport.forgetOrderReady(session, realmId, type);
        return AppContext.get().getPendingOrderService().withdraw(realmId, idUser, type);
    }

    public static boolean withdraw(String realmId, PendingOrderType type, VaadinSession session) {
        return withdraw(realmId, type, VaadinSessionBridge.toHttpSession(session));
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

    public static Set<PendingOrderType> waiting(String realmId, VaadinSession session) {
        return waiting(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Whether the orders ready at this connection are still to be shown: true once per connection
     * that found some, so the first page shows them and the next ones do not again.
     */
    public static boolean takeOffer(String realmId, HttpSession session) {
        return ApiSupport.takeOrdersToOffer(session, realmId);
    }

    public static boolean takeOffer(String realmId, VaadinSession session) {
        return takeOffer(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Whether this session may carry out an order of this type on this realm. */
    public static boolean isReady(String realmId, PendingOrderType type, HttpSession session) {
        // Marked at login, and still waiting now: it may have been replaced, erased or expired
        // since.
        String idUser = ApiSupport.securityContext(realmId, session).getUserId();
        return idUser != null && ApiSupport.ordersReady(session, realmId).contains(type)
                && AppContext.get().getPendingOrderService().isWaiting(realmId, idUser, type);
    }

    public static boolean isReady(String realmId, PendingOrderType type, VaadinSession session) {
        return isReady(realmId, type, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean hasKeysWaiting(String realmId, VaadinSession session) {
        return isReady(realmId, PendingOrderType.resetKey, session) || isReady(realmId, PendingOrderType.addKey, session);
    }

    /** Whether the export or erasure this connection found ready is still to be offered once. */
    public static boolean hasOffer(String realmId, HttpSession session) {
        return ApiSupport.hasOrdersToOffer(session, realmId);
    }

    public static boolean hasOffer(String realmId, VaadinSession session) {
        return hasOffer(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * The keys the key order this session may collect hands over, in clear — nothing stored yet:
     * they become the account's keys only once {@link #keysNoted} says so, and until then the old
     * ones still work. The same keys at every call of this session; empty when no key order is
     * ready.
     */
    public static List<String> keysToNote(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Handover of rescue keys");
        List<String> kept = ApiSupport.keysToNote(session, realmId);
        if (!kept.isEmpty()) {
            return kept;
        }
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
        ApiSupport.keepKeysToNote(session, realmId, keys);
        return keys;
    }

    public static List<String> keysToNote(String realmId, VaadinSession session) {
        return keysToNote(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Its holder has noted the keys {@link #keysToNote} showed: they are stored, the order goes.
     *
     * @return false when they could not be — the order then stays, and the next connection offers
     * a new set
     */
    public static boolean keysNoted(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Rescue keys noted");
        List<String> keys = ApiSupport.keysToNote(session, realmId);
        Optional<PendingOrderType> order = readyKeyOrder(realmId, session);
        ApiSupport.keepKeysToNote(session, realmId, List.of());
        if (keys.isEmpty() || order.isEmpty()) {
            return false;
        }
        ApiSupport.forgetOrderReady(session, realmId, order.get());
        return AppContext.get().getPendingOrderService().commitKeys(realmId, idUser, order.get(), keys);
    }

    public static boolean keysNoted(String realmId, VaadinSession session) {
        return keysNoted(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** The key order this session may collect — replacing the set before topping it up. */
    private static Optional<PendingOrderType> readyKeyOrder(String realmId, HttpSession session) {
        return Stream.of(PendingOrderType.resetKey, PendingOrderType.addKey)
                .filter(type -> isReady(realmId, type, session))
                .findFirst();
    }

}
