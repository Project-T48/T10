package com.projectt48.T10.db;

import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.records.PendingOrder;

import java.util.List;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/**
 * userPendingOrder — what an account asked to have done at its next connection (see the migration).
 * <p>
 * Rows are requests, not records of what happened: carrying an order out deletes it. There is no
 * "done" state, because what has been done is written where it belongs — a fresh set of keys is in
 * userKey, and a row saying so would be a second answer to the same question.
 */
public class PendingOrderDataBase {

    private final AccountDbManager dbManager;

    public PendingOrderDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** Every order waiting for this account on this realm, oldest first. */
    public List<PendingOrder> findFor(String realmId, String idUser) {
        return queryList(dbManager,
                "SELECT idUser, realmId, orderType, createdAt FROM userPendingOrder "
                        + "WHERE realmId = ? AND idUser = ? ORDER BY createdAt",
                PendingOrderDataBase::toOrder, realmId, idUser);
    }

    /**
     * The same, plus the identity's own orders — those with no realm, which are owed wherever this
     * person signs in (see the migration on realmId).
     */
    public List<PendingOrder> findForAccountOrIdentity(String realmId, String idUser) {
        return queryList(dbManager,
                "SELECT idUser, realmId, orderType, createdAt FROM userPendingOrder "
                        + "WHERE idUser = ? AND (realmId = ? OR realmId IS NULL) ORDER BY createdAt",
                PendingOrderDataBase::toOrder, idUser, realmId);
    }

    /** Every order of this identity that names no realm. */
    public List<PendingOrder> findGlobal(String idUser) {
        return queryList(dbManager,
                "SELECT idUser, realmId, orderType, createdAt FROM userPendingOrder "
                        + "WHERE idUser = ? AND realmId IS NULL ORDER BY createdAt",
                PendingOrderDataBase::toOrder, idUser);
    }

    private static PendingOrder toOrder(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PendingOrder(rs.getString("idUser"), rs.getString("realmId"),
                PendingOrderType.valueOf(rs.getString("orderType")), rs.getLong("createdAt"));
    }

    /**
     * Places an order. Idempotent: asking twice for the same thing on the same realm is the same
     * order, and the unique constraint is what says so — the first {@code createdAt} is kept, so
     * asking again does not renew a delay that has started running.
     */
    public void place(String realmId, String idUser, PendingOrderType type, long createdAt) {
        List<PendingOrder> already = realmId == null ? findGlobal(idUser) : findFor(realmId, idUser);
        if (already.stream().anyMatch(order -> order.type() == type)) {
            return;
        }
        executeUpdate(dbManager,
                "INSERT INTO userPendingOrder (idUser, realmId, orderType, createdAt) VALUES (?, ?, ?, ?)",
                "Erreur lors de l'enregistrement de l'ordre " + type + " pour l'idUser : " + idUser,
                idUser, realmId, type.name(), createdAt);
    }

    /**
     * Takes one order away — called when it has been carried out, and by nothing else.
     * <p>
     * {@code realmId} null takes the identity's own order of that type: {@code = ?} never matches a
     * NULL, so the two cases need two statements rather than one clever one.
     */
    public void consume(String realmId, String idUser, PendingOrderType type) {
        String failure = "Erreur lors de la consommation de l'ordre " + type + " pour l'idUser : " + idUser;
        if (realmId == null) {
            executeUpdate(dbManager,
                    "DELETE FROM userPendingOrder WHERE realmId IS NULL AND idUser = ? AND orderType = ?",
                    failure, idUser, type.name());
            return;
        }
        executeUpdate(dbManager,
                "DELETE FROM userPendingOrder WHERE realmId = ? AND idUser = ? AND orderType = ?",
                failure, realmId, idUser, type.name());
    }

    /** Orders of one kind filed before {@code createdBefore} on this realm — past its delay. */
    public void deleteExpired(String realmId, PendingOrderType type, long createdBefore) {
        executeUpdate(dbManager,
                "DELETE FROM userPendingOrder WHERE realmId = ? AND orderType = ? AND createdAt < ?",
                "Erreur lors de la suppression des ordres expirés du realm : " + realmId,
                realmId, type.name(), createdBefore);
    }

    /** What this account had asked for on one realm — part of erasing its data there (see Rgpd). */
    public void deleteForAccount(String realmId, String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM userPendingOrder WHERE realmId = ? AND idUser = ?",
                "Erreur lors de la suppression des ordres pour l'idUser : " + idUser,
                realmId, idUser);
    }

    /** Every realm's orders for this identity — what a global erasure takes away. */
    public void deleteForIdentity(String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM userPendingOrder WHERE idUser = ?",
                "Erreur lors de la suppression des ordres pour l'idUser : " + idUser,
                idUser);
    }

    /** Every realm an order is waiting on — what the sweep walks. */
    public List<String> findAllRealmIds() {
        return queryList(dbManager, "SELECT DISTINCT realmId FROM userPendingOrder",
                rs -> rs.getString("realmId"));
    }
}
