package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.PendingOrderDataBase;
import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.internal.PendingOrder;
import com.projectt48.T10.records.PendingOrderBlob;
import com.projectt48.logFacility.LogAPI;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;

import java.util.List;

/** Bookkeeping of the orders carried out at an account's next connection (see api.Orders). */
public class PendingOrderService {

    private final PendingOrderDataBase repository;

    public PendingOrderService(DbManager dbManager) {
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
            LogAPI.configFor("T10", "PendingOrderService", "[T10] Order " + type + " refused on " + realmId + " for " + idUser
                    + ": a deletion is pending.");
            return false;
        } else if (type == PendingOrderType.resetKey) {
            repository.consume(realmId, idUser, PendingOrderType.addKey);
        } else if (type == PendingOrderType.addKey && current.contains(PendingOrderType.resetKey)) {
            return true;
        }
        repository.place(realmId, idUser, type, System.currentTimeMillis());
        LogAPI.configFor("T10", "PendingOrderService", "[T10] Order " + type + " placed on " + realmId + " for " + idUser + ".");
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
        LogAPI.configFor("T10", "PendingOrderService", "[T10] Order " + type + " withdrawn on " + realmId + " for " + idUser + ".");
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

    /**
     * The keys a waiting key order hands over, in clear, none of them valid yet: shown to be noted,
     * then stored by {@link #commitKeys}. Until then the order keeps them in its sealed document,
     * and every connection shows the same ones — a copy or a download made before leaving stays
     * right. Empty when no key order waits.
     */
    public List<String> prepareKeys(String realmId, String idUser, PendingOrderType type) {
        if (realmId == null || idUser == null || !isKeyOrder(type) || !isWaiting(realmId, idUser, type)) {
            return List.of();
        }
        PendingOrderBlob kept = blobOf(realmId, idUser, type);
        List<String> keys = AppContext.get().getKeyService()
                .prepareKeys(idUser, realmId, type == PendingOrderType.resetKey, kept.keysShown());
        if (!keys.isEmpty() && !keys.equals(kept.keysShown())) {
            repository.storeBlob(realmId, idUser, type, seal(kept.withKeysShown(keys)));
        }
        return keys;
    }

    /** The keys {@link #prepareKeys} last prepared for this order — empty when none, or no such order. */
    public List<String> keysShown(String realmId, String idUser, PendingOrderType type) {
        return isKeyOrder(type) ? blobOf(realmId, idUser, type).keysShown() : List.of();
    }

    /**
     * What this order keeps between connections — empty when nothing yet, and when its document no
     * longer reads (the master key changed): what it kept is then prepared anew.
     */
    PendingOrderBlob blobOf(String realmId, String idUser, PendingOrderType type) {
        return repository.findBlob(realmId, idUser, type).map(sealed -> {
            try {
                PendingOrderBlob blob = GlobalModel.importData(
                        ParameterImport.builder(SecretCipher.unseal(sealed), PendingOrderBlob.class).build());
                return blob == null ? PendingOrderBlob.EMPTY : blob;
            } catch (RuntimeException unreadable) {
                LogAPI.warnFor("T10", "PendingOrderService", "[T10] Document of the order " + type + " unreadable on " + realmId
                        + " for " + idUser + " (" + unreadable.getMessage() + "): kept as empty.");
                return PendingOrderBlob.EMPTY;
            }
        }).orElse(PendingOrderBlob.EMPTY);
    }

    private static String seal(PendingOrderBlob blob) {
        return SecretCipher.seal(GlobalModel.exportModel(ParameterExport.builder(blob)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build()));
    }

    /**
     * Stores keys prepared by {@link #prepareKeys} and takes the order away — once their holder has
     * said they are noted. False, nothing changed, when the order no longer waits or the keys no
     * longer fit: the order is then offered again at the next connection.
     */
    public boolean commitKeys(String realmId, String idUser, PendingOrderType type, List<String> keys) {
        if (realmId == null || idUser == null || !isKeyOrder(type) || !isWaiting(realmId, idUser, type)) {
            return false;
        }
        if (!AppContext.get().getKeyService().storeKeys(idUser, realmId, keys, type == PendingOrderType.resetKey)) {
            return false;
        }
        consume(realmId, idUser, type);
        return true;
    }

    private static boolean isKeyOrder(PendingOrderType type) {
        return type == PendingOrderType.addKey || type == PendingOrderType.resetKey;
    }

    public void consume(String realmId, String idUser, PendingOrderType type) {
        repository.consume(realmId, idUser, type);
        LogAPI.configFor("T10", "PendingOrderService", "[T10] Order " + type + " executed on " + realmId + " for " + idUser + ".");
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
        return AppContext.get().getConfigOfRows(realmId).getAccountRequestMaxKeep().getMillis();
    }
}
