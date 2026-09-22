package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;

/**
 * The second of T10's two ways of proving that an account means what it asks — <b>proof by
 * reconnection</b>.
 * <p>
 * T10 gates what an account decides about itself in two different ways, and they are not
 * interchangeable:
 * <ul>
 *   <li><b>Proof by rescue key</b> ({@link RescueKeys}, {@link Tokens}, {@link Passkeys},
 *       {@code Accounts}' orders on account requests). A one-time key, spent now, for something
 *       that happens now. It is immediate and it costs something that runs out.</li>
 *   <li><b>Proof by reconnection</b> — here. The account asks, and the answer is handed over at
 *       its <b>next connection</b>. Nothing happens in the session that asks.</li>
 * </ul>
 * <p>
 * <b>Why the second exists.</b> A rescue key is a thing an account has to have been given. An
 * account created by an identity provider never was: T10 generated it a password nobody has ever
 * seen, so it could prove nothing, obtain no key — and it could not set a password either, because
 * that costs a key. It was shut out of every guarded action for good, permanently and silently.
 * <p>
 * The proof was never the password, nor the key. It is the <b>authentication</b>, in whatever form
 * an account has one: a password, a provider, a passkey. Every one of them ends at the same funnel
 * ({@code SecurityContext#login}), so every one of them pays.
 * <p>
 * <b>Asking grants nothing.</b> An order is a request; the reconnection is what pays. Somebody
 * holding a live session can place one and is no further forward than they already were — what a
 * session may collect is read when it opens, and an order placed inside it is not in that list.
 * <p>
 * <b>An order is not transitive.</b> It names the realm it was asked from, and only that realm
 * carries it out. Realms do not demand the same thing of the people who sign in to them; an order
 * collectable wherever the identity happens to hold an account would let the loosest of them pay
 * for the strictest one's demand.
 */
public final class Orders {

    private Orders() {
        // groupe statique, non instanciable
    }

    /**
     * Asks for a set of rescue keys, to be handed over at this account's next connection.
     * <p>
     * <b>The keys it has now keep working until then.</b> Asking is not revoking: killing them at
     * the moment of asking would leave anybody who then fails to reconnect with nothing at all.
     *
     * @param reset {@code true} to throw the current set away and start a new one, {@code false} to
     *              keep it and top it back up — which is what an account with none needs
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static void askForKeys(String realmId, boolean reset, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Demande de clés de secours");
        AppContext.get().getPendingOrders().place(realmId, idUser,
                reset ? PendingOrderType.resetKey : PendingOrderType.addKey);
    }

    public static void askForKeys(String realmId, boolean reset, VaadinSession session) {
        askForKeys(realmId, reset, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Hands over the keys an order was placed for — empty when this session may collect none, which
     * is the ordinary case.
     * <p>
     * Only what was already waiting when this session opened is collectable. The order is given up
     * here, once the keys exist: <b>a screen that asks must show what it gets</b>, because nothing
     * will offer it again.
     */
    public static List<String> collectKeys(String realmId, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Remise des clés de secours");
        List<String> handed = new ArrayList<>();
        for (PendingOrderType type : ApiSupport.ordersReady(session, realmId)) {
            handed.addAll(AppContext.get().getPendingOrders().carryOut(realmId, idUser, type));
            ApiSupport.forgetOrderReady(session, realmId, type);
        }
        return List.copyOf(handed);
    }

    public static List<String> collectKeys(String realmId, VaadinSession session) {
        return collectKeys(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    /** Whether this session has something waiting — what a screen asks before offering to collect. */
    public static boolean hasSomethingWaiting(String realmId, VaadinSession session) {
        return !ApiSupport.ordersReady(VaadinSessionBridge.toHttpSession(session), realmId).isEmpty();
    }

    public static boolean hasSomethingWaiting(String realmId, HttpSession session) {
        return !ApiSupport.ordersReady(session, realmId).isEmpty();
    }
}
