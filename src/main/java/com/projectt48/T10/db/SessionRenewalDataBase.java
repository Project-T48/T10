package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Store of the renewal lineages of REST sessions (userSessionRenewal): one row per login of origin,
 * the hashes of its secrets in the vault, named by reference only.
 */
public class SessionRenewalDataBase {

    private final DbManager dbManager;
    // The vault, where the hash each row names lives
    private final DbManager vault;

    public SessionRenewalDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    /**
     * One lineage.
     *
     * @param secretHash the reference of the current secret's hash, null between a renewal and the
     * session it opens
     * @param previousSecretHash the reference of the secret it replaced, or null
     */
    public record Row(String publicId, @Nullable String secretHash, @Nullable String previousSecretHash,
                      String idUser, String idRealm, @Nullable String client, long originAt, long renewedAt,
                      long lastUsedAt) {
    }

    private static final String COLUMNS =
            "SELECT publicId, secretHash, previousSecretHash, idUser, idRealm, client, originAt, renewedAt, lastUsedAt"
                    + " FROM userSessionRenewal";

    public Optional<Row> find(String publicId) {
        return querySingle(dbManager, COLUMNS + " WHERE publicId = ?", SessionRenewalDataBase::toRow, publicId);
    }

    /** Every lineage of this account on this realm, the most recently renewed first. */
    public List<Row> list(String idUser, String idRealm) {
        return queryList(dbManager, COLUMNS + " WHERE idUser = ? AND idRealm = ? ORDER BY renewedAt DESC",
                SessionRenewalDataBase::toRow, idUser, idRealm);
    }

    public void insert(Row row) {
        executeUpdate(dbManager,
                "INSERT INTO userSessionRenewal (publicId, secretHash, previousSecretHash, idUser, idRealm, client,"
                        + " originAt, renewedAt, lastUsedAt) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Error creating the renewal lineage of idUser: " + row.idUser(),
                row.publicId(), row.secretHash(), row.previousSecretHash(), row.idUser(), row.idRealm(),
                row.client(), row.originAt(), row.renewedAt(), row.lastUsedAt());
    }

    /**
     * Spends the current secret: it becomes the previous one, and none is current until the session
     * it opens is given the next — only if it is still {@code expectedSecretHash}, so of two calls
     * presenting the same token, one alone spends it.
     *
     * @return whether this call spent it
     */
    public boolean spend(String publicId, String expectedSecretHash) {
        Optional<Row> row = find(publicId);
        if (row.isEmpty() || !expectedSecretHash.equals(row.get().secretHash())) {
            return false;
        }
        int spent = executeUpdate(dbManager,
                "UPDATE userSessionRenewal SET previousSecretHash = ?, secretHash = NULL"
                        + " WHERE publicId = ? AND secretHash = ?",
                "Error spending the renewal token: " + publicId, expectedSecretHash, publicId, expectedSecretHash);
        if (spent == 1) {
            dropHash(row.get().previousSecretHash());
        }
        return spent == 1;
    }

    /**
     * Gives the lineage its next secret: the current one, if any, becomes the previous one.
     *
     * @return false when the lineage is gone (revoked meanwhile)
     */
    public boolean renew(String publicId, String newSecretHash, long now) {
        Optional<Row> row = find(publicId);
        if (row.isEmpty()) {
            return false;
        }
        String current = row.get().secretHash();
        String previous = current != null ? current : row.get().previousSecretHash();
        int updated = executeUpdate(dbManager,
                "UPDATE userSessionRenewal SET secretHash = ?, previousSecretHash = ?, renewedAt = ?, lastUsedAt = ?"
                        + " WHERE publicId = ?",
                "Error renewing the lineage: " + publicId, newSecretHash, previous, now, now, publicId);
        if (updated == 1 && current != null) {
            dropHash(row.get().previousSecretHash());
        }
        return updated == 1;
    }

    /** Notes a use of the lineage: the session it holds served. */
    public void touch(String publicId, long now) {
        executeUpdateQuiet(dbManager, "UPDATE userSessionRenewal SET lastUsedAt = ? WHERE publicId = ?",
                "Error noting the use of the lineage: " + publicId, now, publicId);
    }

    /** Deletes one lineage, its hashes with it. */
    public boolean delete(String publicId) {
        Optional<Row> row = find(publicId);
        row.ifPresent(this::deleteRow);
        return row.isPresent();
    }

    /**
     * Deletes every lineage of this account on this realm but {@code keep}'s, hashes included.
     *
     * @return how many went
     */
    public int deleteAll(String idUser, String idRealm, @Nullable String keep) {
        int deleted = 0;
        for (Row row : list(idUser, idRealm)) {
            if (!row.publicId().equals(keep)) {
                deleteRow(row);
                deleted++;
            }
        }
        return deleted;
    }

    /**
     * Every lineage of this realm, hashes included — its renewal switched off.
     *
     * @return how many went
     */
    public int deleteRealm(String idRealm) {
        List<Row> rows = queryList(dbManager, COLUMNS + " WHERE idRealm = ?", SessionRenewalDataBase::toRow, idRealm);
        rows.forEach(this::deleteRow);
        return rows.size();
    }

    /** Every lineage these accounts hold on this realm, hashes included. */
    public void deleteAccounts(Collection<String> idUsers, String idRealm) {
        Set<String> cut = Set.copyOf(idUsers);
        queryList(dbManager, COLUMNS + " WHERE idRealm = ?", SessionRenewalDataBase::toRow, idRealm).stream()
                .filter(row -> cut.contains(row.idUser()))
                .forEach(this::deleteRow);
    }

    /** Every lineage of this account, on every realm. */
    public void deleteAll(String idUser) {
        List<Row> rows = queryList(dbManager, COLUMNS + " WHERE idUser = ?", SessionRenewalDataBase::toRow, idUser);
        rows.forEach(this::deleteRow);
    }

    private void deleteRow(Row row) {
        executeUpdate(dbManager, "DELETE FROM userSessionRenewal WHERE publicId = ?",
                "Error deleting the renewal lineage: " + row.publicId(), row.publicId());
        dropHash(row.secretHash());
        dropHash(row.previousSecretHash());
    }

    private void dropHash(@Nullable String reference) {
        if (reference != null) {
            new HashVaultDataBase(vault).delete(reference);
        }
    }

    private static Row toRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Row(rs.getString("publicId"), rs.getString("secretHash"), rs.getString("previousSecretHash"),
                rs.getString("idUser"), rs.getString("idRealm"), rs.getString("client"),
                rs.getLong("originAt"), rs.getLong("renewedAt"), rs.getLong("lastUsedAt"));
    }
}
