package com.projectt48.T10.Service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.PendingOrderDataBase;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.logFacility.LogAPI;

import java.util.List;

/**
 * Bookkeeping of the orders carried out at an account's next connection (see api.Orders).
 * A row is deleted once its order is done, never marked done.
 */
public class PendingOrders {

    private final PendingOrderDataBase repository;

    public PendingOrders(AccountDbManager dbManager) {
        this.repository = new PendingOrderDataBase(dbManager);
    }

    /** Idempotent, and keeps the first {@code createdAt}: asking again does not renew the delay. */
    public void place(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null) {
            return;
        }
        repository.place(realmId, idUser, type, System.currentTimeMillis());
        LogAPI.config("PendingOrders", "[T10] Ordre " + type + " déposé sur " + realmId + " pour " + idUser + ".");
    }

    /** This realm's orders only (orders are not transitive), expired ones left out. */
    public List<PendingOrder> waitingFor(String realmId, String idUser) {
        if (realmId == null || idUser == null) {
            return List.of();
        }
        long oldestKept = System.currentTimeMillis() - keepMillis(realmId);
        return repository.findFor(realmId, idUser).stream()
                .filter(order -> !order.type().expires() || order.createdAt() >= oldestKept)
                .toList();
    }

    /**
     * Carries out a key order and returns the keys in clear, once. The orders that need the host are
     * carried out by api.Rgpd, which asks the application first.
     */
    public List<String> carryOut(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null || type.needsTheHost()) {
            return List.of();
        }
        List<String> keys = AppContext.get().getKeyService().setKeys(idUser, realmId, type == PendingOrderType.resetKey);
        consume(realmId, idUser, type);
        return keys;
    }

    public void consume(String realmId, String idUser, PendingOrderType type) {
        repository.consume(realmId, idUser, type);
        LogAPI.config("PendingOrders", "[T10] Ordre " + type + " exécuté sur " + realmId + " pour " + idUser + ".");
    }

    /** Called by the sweep. Only the kinds that expire. */
    public void deleteExpired() {
        long now = System.currentTimeMillis();
        for (String realmId : repository.findAllRealmIds()) {
            for (PendingOrderType type : PendingOrderType.values()) {
                if (type.expires()) {
                    repository.deleteExpired(realmId, type, now - keepMillis(realmId));
                }
            }
        }
    }

    public void forget(String realmId, String idUser) {
        repository.deleteForAccount(realmId, idUser);
    }

    public void forgetEverywhere(String idUser) {
        repository.deleteForIdentity(idUser);
    }

    private long keepMillis(String realmId) {
        return AppContext.get().getConfig(realmId).getAccountRequestMaxKeep().getMillis();
    }
}
