package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.PendingOrderDataBase;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.records.PendingOrder;
import com.projectt48.logFacility.LogAPI;

import java.util.List;

/** Bookkeeping of the orders carried out at an account's next connection (see api.Orders). */
public class PendingOrderService {

    private final PendingOrderDataBase repository;

    public PendingOrderService(AccountDbManager dbManager) {
        this.repository = new PendingOrderDataBase(dbManager);
    }

    /**
     * Places an order, applying the rules that keep an account's orders consistent — at most one
     * key order and one export, or a single erasure.
     *
     * @return false when refused because an erasure is waiting
     */
    public boolean place(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null) {
            return false;
        }
        List<PendingOrderType> current = repository.findFor(realmId, idUser).stream().map(PendingOrder::type).toList();
        if (type.isErasure()) {
            repository.deleteForAccount(realmId, idUser);
        } else if (current.stream().anyMatch(PendingOrderType::isErasure)) {
            LogAPI.config("PendingOrderService", "[T10] Ordre " + type + " refusé sur " + realmId + " pour " + idUser
                    + " : une suppression est en attente.");
            return false;
        } else if (type == PendingOrderType.resetKey) {
            repository.consume(realmId, idUser, PendingOrderType.addKey);
        } else if (type == PendingOrderType.addKey && current.contains(PendingOrderType.resetKey)) {
            return true;
        }
        repository.place(realmId, idUser, type, System.currentTimeMillis());
        LogAPI.config("PendingOrderService", "[T10] Ordre " + type + " déposé sur " + realmId + " pour " + idUser + ".");
        return true;
    }

    /**
     * Whether this order still waits — what a session marked at login must check before acting on
     * it.
     */
    public boolean isWaiting(String realmId, String idUser, PendingOrderType type) {
        return waitingFor(realmId, idUser).stream().anyMatch(order -> order.type() == type);
    }

    /**
     * Withdraws a waiting order.
     *
     * @return false when that order was not waiting
     */
    public boolean withdraw(String realmId, String idUser, PendingOrderType type) {
        if (!isWaiting(realmId, idUser, type)) {
            return false;
        }
        repository.consume(realmId, idUser, type);
        LogAPI.config("PendingOrderService", "[T10] Ordre " + type + " retiré sur " + realmId + " pour " + idUser + ".");
        return true;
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

    /** Carries out a key order and returns the keys in clear, once. */
    public List<String> carryOut(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || type == null || type.needsTheHost()) {
            return List.of();
        }
        // Marked ready at login is not enough: since then it may have been replaced, erased or
        // expired.
        if (!isWaiting(realmId, idUser, type)) {
            return List.of();
        }
        List<String> keys = AppContext.get().getKeyService().setKeys(idUser, realmId, type == PendingOrderType.resetKey);
        consume(realmId, idUser, type);
        return keys;
    }

    public void consume(String realmId, String idUser, PendingOrderType type) {
        repository.consume(realmId, idUser, type);
        LogAPI.config("PendingOrderService", "[T10] Ordre " + type + " exécuté sur " + realmId + " pour " + idUser + ".");
    }

    /** Called by the sweep. */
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
