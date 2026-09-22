package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.interfaces.TooManyAttemptsException;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;
import com.projectt48.T10.interfaces.CaptchaRequiredException;
import com.projectt48.T10.security.CaptchaGuard;

import java.util.List;

// =====================================================================
public final class RescueKeys {
    private RescueKeys() {
        // groupe statique, non instanciable
    }

    /**
     * A fresh set of rescue keys, asking nothing of whoever calls.
     * <p>
     * For code that has just created the account, or for host code acting on its own authority. A
     * <b>screen</b> must not offer this: rescue keys are what the account's own decisions are gated
     * on, so a session able to mint and read a new set is a session able to do everything those keys
     * were meant to protect. A screen calls {@link #regenerateRescueKeys(String, String, String,
     * boolean, jakarta.servlet.http.HttpSession)}, which asks the account to prove itself again.
     */
    public static List<String> regenerateRescueKeys(String realmId, String idUser) {
        return regenerateRescueKeys(realmId, idUser, true);
    }


    /** See {@link #regenerateRescueKeys(String, String)} — same rule about who may call it. */
    public static List<String> regenerateRescueKeys(String realmId, String idUser, boolean removeOldKeys) {
        return AppContext.get().getKeyService().setKeys(idUser, realmId, removeOldKeys);
    }

    /**
     * Asks for a fresh set of keys, to be handed over at this account's <b>next connection</b>.
     * <p>
     * This replaces asking for the password and the one-time code on the spot, and the reason is not
     * comfort. An account created by an identity provider has a password T10 generated and nobody
     * has ever seen: it could prove nothing, so it could obtain no key — and it could not set a
     * password either, because that costs a key. It was shut out of every key-guarded action for
     * good. The proof was never the password; it is the authentication, in whatever form the account
     * has one, and a reconnection is exactly that.
     * <p>
     * <b>The old keys keep working until the new set is handed over.</b> Asking is not revoking:
     * killing them now would leave anybody who then fails to reconnect with nothing at all.
     *
     * @param reset {@code true} to throw the current keys away and start a whole new set,
     *              {@code false} to keep them and top the set back up
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static void askForKeysAtNextConnection(String realmId, boolean reset, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Demande de clés de secours");
        AppContext.get().getPendingOrders().place(realmId, idUser,
                reset ? PendingOrderType.resetKey : PendingOrderType.addKey);
    }

    public static void askForKeysAtNextConnection(String realmId, boolean reset, VaadinSession session) {
        askForKeysAtNextConnection(realmId, reset, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Hands over the keys an order was placed for, if this session may collect any — empty
     * otherwise, which is the ordinary case.
     * <p>
     * Only what was already waiting when this session opened is collectable: an order placed a
     * minute ago, in this same session, is not (see Auth#noteWaitingOrders). That is what makes the
     * reconnection the price rather than a formality.
     * <p>
     * The order is given up here, once the keys exist and are on their way to being shown. A screen
     * that asks must show what it gets: nothing else will offer it again.
     */
    public static List<String> collectKeysOrderedEarlier(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Remise des clés de secours");
        List<String> handed = new java.util.ArrayList<>();
        for (PendingOrderType type : ApiSupport.ordersReady(session, realmId)) {
            handed.addAll(AppContext.get().getPendingOrders().carryOut(realmId, idUser, type));
            ApiSupport.forgetOrderReady(session, realmId, type);
        }
        return List.copyOf(handed);
    }

    public static List<String> collectKeysOrderedEarlier(String realmId, VaadinSession session) {
        return collectKeysOrderedEarlier(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Whether this session has keys waiting to be collected — what a screen asks before offering. */
    public static boolean hasKeysWaiting(String realmId, VaadinSession session) {
        return !ApiSupport.ordersReady(VaadinSessionBridge.toHttpSession(session), realmId).isEmpty();
    }



    public static int countRemainingRescueKeys(String realmId, String idUser) {
        return AppContext.get().getKeyService().getCountKey(idUser, realmId);
    }


    public static int getRescueKeyLength() {
        return AppContext.get().getKeyService().getEnumLength().getValue();
    }


    public static boolean verifyRescueKey(String realmId, String idUser, String key, boolean removeKey) {
        if (CaptchaGuard.isRequiredForRecovery(realmId)) {
            throw new CaptchaRequiredException(realmId);
        }
        return AppContext.get().getKeyService().verifyRescueKey(idUser, realmId, key, removeKey);
    }
}
