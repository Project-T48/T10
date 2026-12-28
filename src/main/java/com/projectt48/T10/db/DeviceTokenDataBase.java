package com.projectt48.T10.db;

import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.internal.RgpdActivity;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Device-recognition token store, mirroring KeyDataBase's hash-then-verify-app-side pattern (hashes
 * can't be compared in SQL).
 */
public class DeviceTokenDataBase {

    /**
     * Ceiling on concurrent verifications, so a burst cannot take the whole connection pool: each
     * one holds a connection while it runs.
     */
    private static final int MAX_PARALLEL_VERIFICATIONS = 8;

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public DeviceTokenDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    private record TokenCandidate(long id, String tokenHash) {
    }

    /**
     * Verifies presentedToken against every stored candidate for (idUser, idRealm), returning the
     * matched row's internal id if any — read-only, does not delete/rotate.
     */
    public Optional<Long> findMatchingId(String idUser, String idRealm, String presentedToken) {
        return firstMatch(rows(idUser, idRealm), presentedToken);
    }

    /** The devices of (idUser, idRealm), as the account's data tells of them. */
    public List<RgpdActivity.Device> list(String idUser, String idRealm) {
        return queryList(dbManager, "SELECT createdAt, lastUsedAt FROM userDeviceToken WHERE idUser = ? AND idRealm = ?"
                        + " ORDER BY createdAt",
                rs -> new RgpdActivity.Device(rs.getLong("createdAt"), rs.getLong("lastUsedAt")), idUser, idRealm);
    }

    /** Every token row of (idUser, idRealm), newest first. */
    private List<TokenCandidate> rows(String idUser, String idRealm) {
        String sql = "SELECT id, tokenHash FROM userDeviceToken WHERE idUser = ? AND idRealm = ? ORDER BY createdAt DESC, id DESC";
        return queryList(dbManager, sql,
                rs -> new TokenCandidate(rs.getLong("id"), rs.getString("tokenHash")),
                idUser, idRealm);
    }

    /** The matching row — a digest each, but for those stored derived before 0.0.192. */
    private Optional<Long> firstMatch(List<TokenCandidate> candidates, String presentedToken) {
        return candidates.stream()
                .filter(candidate -> PasswordHasher.verify(vault, presentedToken, candidate.tokenHash()))
                .map(TokenCandidate::id)
                .findFirst();
    }

    /** Inserts a new device token row. */
    public void insert(String idUser, String idRealm, String rawToken) {
        String sql = "INSERT INTO userDeviceToken (idUser, idRealm, tokenHash, createdAt, lastUsedAt) VALUES (?, ?, ?, ?, ?)";
        String tokenIdHash = PasswordHasher.hashToken(vault, rawToken);
        long now = System.currentTimeMillis();
        executeUpdate(dbManager, sql, "Error saving the device token for idUser: " + idUser,
                idUser, idRealm, tokenIdHash, now, now);
    }

    public void delete(String idUser, String idRealm, long id) {
        String sql = "SELECT id, tokenHash FROM userDeviceToken WHERE idUser = ? AND idRealm = ? AND id = ?";
        querySingle(dbManager, sql, rs -> new TokenCandidate(rs.getLong("id"), rs.getString("tokenHash")),
                idUser, idRealm, id)
                .ifPresent(row -> deleteRow(idUser, idRealm, row));
    }

    /**
     * Keeps the {@code keep} newest tokens of (idUser, idRealm) and deletes the others, hashes
     * included — see DeviceTokenService#MAX_DEVICES.
     */
    public void keepNewest(String idUser, String idRealm, int keep) {
        List<TokenCandidate> rows = rows(idUser, idRealm);
        for (TokenCandidate stale : rows.subList(Math.min(Math.max(keep, 0), rows.size()), rows.size())) {
            deleteRow(idUser, idRealm, stale);
        }
    }

    /** For GDPR account/realm deletion — see RgpdService#deleteRealm. */
    public void deleteAll(String idUser, String idRealm) {
        for (TokenCandidate row : rows(idUser, idRealm)) {
            deleteRow(idUser, idRealm, row);
        }
        // Whatever the listing above could not see (a row inserted meanwhile) still goes.
        String sql = "DELETE FROM userDeviceToken WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, sql, "Error deleting the device tokens for idUser: " + idUser,
                idUser, idRealm);
    }

    /** One row, then its hash. */
    private void deleteRow(String idUser, String idRealm, TokenCandidate row) {
        executeUpdate(dbManager, "DELETE FROM userDeviceToken WHERE idUser = ? AND idRealm = ? AND id = ?",
                "Error deleting the device token: " + row.id(), idUser, idRealm, row.id());
        new HashVaultDataBase(vault).delete(row.tokenHash());
    }
}
