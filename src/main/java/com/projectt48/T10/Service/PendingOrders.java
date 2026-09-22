package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.PendingOrderDataBase;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.logFacility.LogAPI;

import java.util.List;

/**
 * Orders an account asked for, carried out at its next connection.
 * <p>
 * <b>Why a connection and not a button.</b> Handing over rescue keys is a privileged act, so it has
 * to be paid for with a proof. T10 used to charge the password for it, which quietly excluded every
 * account that does not have one it knows: an account created by an identity provider was given a
 * generated password nobody has ever seen, so it could not prove itself, could not get keys, and
 * could not set a password either — that costs a key. It was locked out of every key-guarded action
 * for good.
 * <p>
 * The proof was never the password. It is the <b>authentication</b>, in whatever form the account
 * has one: a password, a provider, a passkey. So the order is placed while connected and collected
 * on the way back in, through {@code SecurityContext#login} — the funnel every way in ends at,
 * which is why a provider return and the session a registration opens serve just as well.
 * <p>
 * <b>Placing an order grants nothing.</b> It is a request; the reconnection is what pays. Somebody
 * holding a live session can place one and is no further forward than they already were.
 * <p>
 * <b>Carried out, then forgotten.</b> A row is deleted when its order is done, and only then — an
 * order collected at a login that never reached a screen would otherwise be lost, and the person
 * who asked would reconnect to nothing. Kept rows expire on the realm's own retention for a
 * registration document ({@code AutomaticDeleteVerifiedAccount}), a delay the host already chose
 * for how long something half-done may wait.
 */
public class PendingOrders {

    private final PendingOrderDataBase repository;

    public PendingOrders(AccountDbManager dbManager) {
        this.repository = new PendingOrderDataBase(dbManager);
    }

    /**
     * Asks for something to be done at this account's next connection.
     * <p>
     * Idempotent, and deliberately not renewing: asking again keeps the first {@code createdAt}, so
     * nobody keeps an order alive indefinitely by asking for it over and over.
     */
    public void place(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null) {
            return;
        }
        repository.place(realmId, idUser, type, System.currentTimeMillis());
        LogAPI.config("PendingOrders", "[T10] Ordre " + type + " déposé sur " + realmId
                + " pour l'identité " + idUser + " : il sera exécuté à la prochaine connexion.");
    }

    /**
     * What is waiting for this account on this realm, expired ones left out.
     * <p>
     * Read, not consumed: an order is taken away when it has actually been carried out, which is a
     * screen's business and not a login's.
     */
    public List<PendingOrder> waitingFor(String realmId, String idUser) {
        if (realmId == null || idUser == null) {
            return List.of();
        }
        // This realm's orders and no others: an order is not transitive, and signing in elsewhere
        // does nothing to it (see the migration). The realm it was asked from is the realm whose
        // reconnection pays for it.
        long now = System.currentTimeMillis();
        return repository.findFor(realmId, idUser).stream()
                .filter(order -> !order.type().expires() || order.createdAt() >= now - keepMillis(realmId))
                .toList();
    }

    /**
     * Carries an order out and takes it away, returning what it produced.
     * <p>
     * For the key orders that is the new set, in clear, this once — {@code resetKey} throwing the
     * old ones away first, {@code addKey} keeping them and topping up. An order that produced
     * nothing to show answers empty, and is taken away all the same.
     */
    public List<String> carryOut(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null) {
            return List.of();
        }
        // The application goes FIRST on the orders that concern it, and its agreement is what makes
        // them done. An erasure T10 performed before asking would leave a host holding personal data
        // keyed on an identity that no longer exists — unreachable, and unerasable.
        if (type.needsTheHost() && !hostAgreed(realmId, idUser, type)) {
            return List.of();
        }
        List<String> produced = switch (type) {
            case resetKey -> AppContext.get().getKeyService().setKeys(idUser, realmId, true);
            case addKey -> AppContext.get().getKeyService().setKeys(idUser, realmId, false);
            // Nothing for the screen to show: what the person asked for has been done, and for an
            // erasure the row this order lives in goes with the rest of the account.
            case exportData -> List.of();
            case eraseAccount -> {
                com.projectt48.T10.Service.Rgpd.deleteRealm(realmId, idUser);
                yield List.of();
            }
        };
        repository.consume(realmId, idUser, type);
        LogAPI.config("PendingOrders", "[T10] Ordre " + type + " exécuté sur " + realmId
                + " pour l'identité " + idUser + ".");
        return produced;
    }

    /** Hook the api package fills in — the service must not reach into the callback registry. */
    private boolean hostAgreed(String realmId, String idUser, PendingOrderType type) {
        return hostAgreement == null || hostAgreement.agrees(realmId, idUser, type);
    }

    /** What asks the application, and waits for its answer — see ApiSupport#fireAndAwait. */
    public interface HostAgreement {
        boolean agrees(String realmId, String idUser, PendingOrderType type);
    }

    private HostAgreement hostAgreement;

    public void setHostAgreement(HostAgreement hostAgreement) {
        this.hostAgreement = hostAgreement;
    }

    /**
     * Deletes the orders of every realm past the delay it allows — called by the sweep.
     * <p>
     * Only the kinds that expire. An erasure or an export waits as long as it has to: a right is not
     * lost by not coming back soon enough (see {@link PendingOrderType#expires()}).
     */
    public void deleteExpired() {
        long now = System.currentTimeMillis();
        for (PendingOrderType type : PendingOrderType.values()) {
            if (!type.expires()) {
                continue;
            }
            for (String realmId : repository.findAllRealmIds()) {
                repository.deleteExpired(realmId, type, now - keepMillis(realmId));
            }
        }
    }

    /** Forgets what this account had asked for on one realm — see Rgpd. */
    public void forget(String realmId, String idUser) {
        repository.deleteForAccount(realmId, idUser);
    }

    /** Forgets it on every realm — a global erasure. */
    public void forgetEverywhere(String idUser) {
        repository.deleteForIdentity(idUser);
    }

    private long keepMillis(String realmId) {
        return AppContext.get().getConfig(realmId).getAccountRequestMaxKeep().getMillis();
    }
}
