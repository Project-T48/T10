package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Proof by reconnection: an order is placed while connected and carried out at the next connection
 * to the same realm.
 */
public final class Orders {

    private Orders() {
    }

    /** Asks for rescue keys. */
    public static boolean askForKeys(String realmId, boolean reset, HttpSession session) {
        return place(realmId, reset ? PendingOrderType.resetKey : PendingOrderType.addKey, session);
    }

    public static boolean askForKeys(String realmId, boolean reset, VaadinSession session) {
        return askForKeys(realmId, reset, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean askForDataExport(String realmId, HttpSession session) {
        return place(realmId, PendingOrderType.exportData, session);
    }

    public static boolean askForDataExport(String realmId, VaadinSession session) {
        return askForDataExport(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Erasure of this realm's account. */
    public static boolean askForErasure(String realmId, HttpSession session) {
        return place(realmId, PendingOrderType.eraseAccount, session);
    }

    public static boolean askForErasure(String realmId, VaadinSession session) {
        return askForErasure(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Erasure of the whole identity, anchored on {@code realmId}: only that realm carries it out.
     */
    public static boolean askForIdentityErasure(String realmId, HttpSession session) {
        return place(realmId, PendingOrderType.eraseIdentity, session);
    }

    public static boolean askForIdentityErasure(String realmId, VaadinSession session) {
        return askForIdentityErasure(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Places any order — what a toggle turning on does.
     *
     * @return false when refused because an erasure is waiting
     */
    public static boolean ask(String realmId, PendingOrderType type, HttpSession session) {
        return place(realmId, type, session);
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
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Retrait de l'ordre " + type);
        ApiSupport.forgetOrderReady(session, realmId, type);
        return AppContext.get().getPendingOrders().withdraw(realmId, idUser, type);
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
        AppContext.get().getPendingOrders().waitingFor(realmId, idUser).forEach(order -> waiting.add(order.type()));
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
                && AppContext.get().getPendingOrders().isWaiting(realmId, idUser, type);
    }

    public static boolean isReady(String realmId, PendingOrderType type, VaadinSession session) {
        return isReady(realmId, type, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean hasKeysWaiting(String realmId, VaadinSession session) {
        return isReady(realmId, PendingOrderType.resetKey, session) || isReady(realmId, PendingOrderType.addKey, session);
    }

    /** Carries out the key orders this session may collect and returns the keys, in clear, once. */
    public static List<String> collectKeys(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Remise des clés de secours");
        List<String> handed = new ArrayList<>();
        for (PendingOrderType type : ApiSupport.ordersReady(session, realmId)) {
            if (type.needsTheHost()) {
                continue;
            }
            handed.addAll(AppContext.get().getPendingOrders().carryOut(realmId, idUser, type));
            ApiSupport.forgetOrderReady(session, realmId, type);
        }
        return List.copyOf(handed);
    }

    public static List<String> collectKeys(String realmId, VaadinSession session) {
        return collectKeys(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * @return false when refused because an erasure is waiting
     */
    private static boolean place(String realmId, PendingOrderType type, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Ordre " + type);
        return AppContext.get().getPendingOrders().place(realmId, idUser, type);
    }
}
