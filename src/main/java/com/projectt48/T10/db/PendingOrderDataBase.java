package com.projectt48.T10.db;

import com.projectt48.T10.enums.PendingOrderType;
import com.projectt48.T10.enums.SecretState;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.records.PendingOrder;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * userPendingOrder — what an account asked to have done at its next connection (see the migration).
 */
public class PendingOrderDataBase {

    /** Between the keys of a prepared set, once decrypted: never part of a key. */
    private static final String KEY_SEPARATOR = "\n";

    private final DbManager dbManager;
    // The vault: the key of each prepared set (preparedKeys) is there, never next to the set
    private final DbManager vault;

    public PendingOrderDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    /** Every order waiting for this account on this realm, oldest first. */
    public List<PendingOrder> findFor(String realmId, String idUser) {
        return queryList(dbManager,
                "SELECT idUser, realmId, orderType, createdAt FROM userPendingOrder "
                        + "WHERE realmId = ? AND idUser = ? ORDER BY createdAt",
                PendingOrderDataBase::toOrder, realmId, idUser);
    }

    private static PendingOrder toOrder(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new PendingOrder(rs.getString("idUser"), rs.getString("realmId"),
                PendingOrderType.valueOf(rs.getString("orderType")), rs.getLong("createdAt"));
    }

    /** Places an order. */
    public void place(String realmId, String idUser, PendingOrderType type, long createdAt) {
        if (findFor(realmId, idUser).stream().anyMatch(order -> order.type() == type)) {
            return;
        }
        executeUpdate(dbManager,
                "INSERT INTO userPendingOrder (idUser, realmId, orderType, createdAt) VALUES (?, ?, ?, ?)",
                "Error saving the order " + type + " for idUser: " + idUser,
                idUser, realmId, type.name(), createdAt);
    }

    /**
     * The keys this key order prepared and showed, not noted yet — empty when it showed none, and
     * when the vault lost them (a new set is then prepared: the old keys still work).
     */
    public List<String> preparedKeys(String realmId, String idUser, PendingOrderType type) {
        Optional<String> sealed = querySingle(dbManager,
                "SELECT preparedKeys FROM userPendingOrder WHERE realmId = ? AND idUser = ? AND orderType = ?",
                rs -> rs.getString("preparedKeys"), realmId, idUser, type.name());
        GlobalEncryptCipher.Read read = GlobalEncryptCipher.read(vault, sealed.orElse(null));
        if (read.state() != SecretState.PRESENT || read.value() == null || read.value().isEmpty()) {
            return List.of();
        }
        return Arrays.asList(read.value().split(KEY_SEPARATOR));
    }

    /**
     * Keeps the keys this key order shows until they are noted, encrypted — replacing the set kept
     * before, whose vault entry goes once the row no longer names it.
     */
    public void keepPreparedKeys(String realmId, String idUser, PendingOrderType type, List<String> keys) {
        Optional<String> previous = querySingle(dbManager,
                "SELECT preparedKeys FROM userPendingOrder WHERE realmId = ? AND idUser = ? AND orderType = ?",
                rs -> rs.getString("preparedKeys"), realmId, idUser, type.name());
        String sealed = GlobalEncryptCipher.encrypt(vault, String.join(KEY_SEPARATOR, keys),
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO);
        int kept = executeUpdate(dbManager,
                "UPDATE userPendingOrder SET preparedKeys = ? WHERE realmId = ? AND idUser = ? AND orderType = ?",
                "Error keeping the prepared keys of the order " + type + " for idUser: " + idUser,
                sealed, realmId, idUser, type.name());
        // Vault written first, emptied last: a failure in between only leaves an orphan the sweep
        // takes (VaultOrphanSweep).
        if (kept == 0) {
            // The order went meanwhile: nothing names the new entry.
            GlobalEncryptCipher.deleteVaultKey(vault, GlobalEncryptCipher.vaultRefOrNull(sealed));
            return;
        }
        previous.ifPresent(old -> GlobalEncryptCipher.deleteVaultKey(vault, GlobalEncryptCipher.vaultRefOrNull(old)));
    }

    /** Takes one order away — called when it has been carried out, and by nothing else. */
    public void consume(String realmId, String idUser, PendingOrderType type) {
        deleteWhere("realmId = ? AND idUser = ? AND orderType = ?",
                "Error consuming the order " + type + " for idUser: " + idUser,
                realmId, idUser, type.name());
    }

    /** Orders of one kind filed before {@code createdBefore} on this realm — past its delay. */
    public void deleteExpired(String realmId, PendingOrderType type, long createdBefore) {
        deleteWhere("realmId = ? AND orderType = ? AND createdAt < ?",
                "Error deleting the expired orders of the realm: " + realmId,
                realmId, type.name(), createdBefore);
    }

    /** What this account had asked for on one realm — part of erasing its data there (see Rgpd). */
    public void deleteForAccount(String realmId, String idUser) {
        deleteWhere("realmId = ? AND idUser = ?",
                "Error deleting the orders for idUser: " + idUser,
                realmId, idUser);
    }

    /** Every realm's orders for this identity — what a global erasure takes away. */
    public void deleteForIdentity(String idUser) {
        deleteWhere("idUser = ?",
                "Error deleting the orders for idUser: " + idUser,
                idUser);
    }

    /** Every realm an order is waiting on — what the sweep walks. */
    public List<String> findAllRealmIds() {
        return queryList(dbManager, "SELECT DISTINCT realmId FROM userPendingOrder",
                rs -> rs.getString("realmId"));
    }

    /** Deletes the orders {@code where} selects, then the vault entries of the keys they kept. */
    private void deleteWhere(String where, String errorMessage, Object... params) {
        List<String> sealed = queryList(dbManager,
                "SELECT preparedKeys FROM userPendingOrder WHERE " + where + " AND preparedKeys IS NOT NULL",
                rs -> rs.getString("preparedKeys"), params);
        executeUpdate(dbManager, "DELETE FROM userPendingOrder WHERE " + where, errorMessage, params);
        sealed.forEach(value -> GlobalEncryptCipher.deleteVaultKey(vault, GlobalEncryptCipher.vaultRefOrNull(value)));
    }
}
