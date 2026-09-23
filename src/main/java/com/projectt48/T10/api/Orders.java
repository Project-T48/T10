package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;

/**
 * Proof by reconnection: an order is placed while connected and carried out at the next connection
 * to the same realm. See {@link RescueKeys} for the other proof, a one-time key spent now.
 * <p>
 * Only orders already waiting when the session opened are collectable, so a live session alone can
 * obtain nothing. An order is not transitive: only the realm it was placed on carries it out.
 */
public final class Orders {

    private Orders() {
    }

    /** Asks for rescue keys. {@code reset} replaces the whole set, otherwise it is topped up. */
    public static void askForKeys(String realmId, boolean reset, HttpSession session) {
        place(realmId, reset ? PendingOrderType.resetKey : PendingOrderType.addKey, session);
    }

    public static void askForKeys(String realmId, boolean reset, VaadinSession session) {
        askForKeys(realmId, reset, VaadinSessionBridge.toHttpSession(session));
    }

    public static void askForDataExport(String realmId, HttpSession session) {
        place(realmId, PendingOrderType.exportData, session);
    }

    public static void askForDataExport(String realmId, VaadinSession session) {
        askForDataExport(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Erasure of this realm's account. */
    public static void askForErasure(String realmId, HttpSession session) {
        place(realmId, PendingOrderType.eraseAccount, session);
    }

    public static void askForErasure(String realmId, VaadinSession session) {
        askForErasure(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Erasure of the whole identity, anchored on {@code realmId}: only that realm carries it out. */
    public static void askForIdentityErasure(String realmId, HttpSession session) {
        place(realmId, PendingOrderType.eraseIdentity, session);
    }

    public static void askForIdentityErasure(String realmId, VaadinSession session) {
        askForIdentityErasure(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Whether this session may carry out an order of this type on this realm. */
    public static boolean isReady(String realmId, PendingOrderType type, HttpSession session) {
        return ApiSupport.ordersReady(session, realmId).contains(type);
    }

    public static boolean isReady(String realmId, PendingOrderType type, VaadinSession session) {
        return isReady(realmId, type, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean hasKeysWaiting(String realmId, VaadinSession session) {
        return ApiSupport.ordersReady(VaadinSessionBridge.toHttpSession(session), realmId).stream()
                .anyMatch(type -> !type.needsTheHost());
    }

    /**
     * Carries out the key orders this session may collect and returns the keys, in clear, once.
     * The caller must show them: nothing will offer them again.
     */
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

    private static void place(String realmId, PendingOrderType type, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Ordre " + type);
        AppContext.get().getPendingOrders().place(realmId, idUser, type);
    }
}
