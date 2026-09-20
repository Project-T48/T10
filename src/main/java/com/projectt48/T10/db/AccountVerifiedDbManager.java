package com.projectt48.T10.db;

import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.records.AccountCheckVerif;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * confAccountBlobVerif — the account creations waiting for their validation (see
 * AccountVerifiedService, which owns the rules; this layer only reads and writes rows).
 * <p>
 * Two ways to read a request, and the difference matters: {@code …NoBlob} reads leave
 * blobAccount out and are what screens, the API and the logs get, while {@link #findWithBlob}
 * is called at the two points that need the document itself — creating the account, and purging
 * a request whose vault entries must go with it.
 */
public class AccountVerifiedDbManager {

    private static final String COLUMNS_NO_BLOB =
            "SELECT idRequest, realmId, email, statusRequest, createdAt, lastModif FROM confAccountBlobVerif";

    private final AccountDbManager dbManager;

    public AccountVerifiedDbManager(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    private static AccountCheckVerif toInfoNoBlob(ResultSet rs) throws SQLException {
        return toInfo(rs, null);
    }

    private static AccountCheckVerif toInfoWithBlob(ResultSet rs) throws SQLException {
        return toInfo(rs, rs.getString("blobAccount"));
    }

    private static AccountCheckVerif toInfo(ResultSet rs, String blob) throws SQLException {
        long lastModif = rs.getLong("lastModif");
        // Read right after the column it belongs to: wasNull() answers about the LAST column read,
        // so asking it once the other fields have been read would answer about one of those.
        Long lastModification = rs.wasNull() ? null : lastModif;
        return new AccountCheckVerif(
                rs.getString("idRequest"),
                rs.getString("realmId"),
                rs.getString("email"),
                blob,
                status(rs.getString("statusRequest")),
                rs.getLong("createdAt"),
                lastModification);
    }

    /**
     * A status written by a version that knew a name this one does not reads as
     * {@link StatusAccountInVerify#rejected}: a request nobody here can interpret must not stay
     * validatable, and the row is still purged on its realm's retention.
     */
    private static StatusAccountInVerify status(String stored) {
        try {
            return StatusAccountInVerify.valueOf(stored);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            return StatusAccountInVerify.rejected;
        }
    }

    public void insert(AccountCheckVerif record) {
        executeUpdate(dbManager,
                "INSERT INTO confAccountBlobVerif (idRequest, realmId, email, statusRequest, blobAccount, createdAt, lastModif)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                "Erreur lors de l'enregistrement de la demande de création de compte pour l'email : " + record.email(),
                record.idRequest(),
                record.realmId(),
                record.email(),
                record.statusRequest().name(),
                record.blobAccount(),
                record.createdAt(),
                record.lastModif());
    }

    public Optional<StatusAccountInVerify> findStatus(String email, String idRequest) {
        return querySingle(dbManager, "SELECT statusRequest FROM confAccountBlobVerif WHERE email = ? AND idRequest = ?",
                rs -> status(rs.getString("statusRequest")), email, idRequest);
    }

    public Optional<AccountCheckVerif> findRecordNoBlob(String email, String idRequest) {
        return querySingle(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? AND idRequest = ?",
                AccountVerifiedDbManager::toInfoNoBlob, email, idRequest);
    }

    /** Every request filed for this address, newest first — whatever their status. */
    public List<AccountCheckVerif> findListRecordNoBlob(String email) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? ORDER BY createdAt DESC",
                AccountVerifiedDbManager::toInfoNoBlob, email);
    }

    /** The requests of this address still waiting, newest first. */
    public List<AccountCheckVerif> findPendingForEmail(String email) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? AND statusRequest = ? ORDER BY createdAt DESC",
                AccountVerifiedDbManager::toInfoNoBlob, email, StatusAccountInVerify.noVerified.name());
    }

    /** The requests still waiting on one realm, oldest first — the administrator's list. */
    public List<AccountCheckVerif> findPendingForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND statusRequest = ? ORDER BY createdAt",
                AccountVerifiedDbManager::toInfoNoBlob, realmId, StatusAccountInVerify.noVerified.name());
    }

    /**
     * The request this address filed on this realm, whatever became of it — one registration is all
     * an address gets there until that request is deleted (see AccountVerifiedService#submit).
     * Newest first, so a row left by a version that allowed several answers for the current one.
     */
    public Optional<AccountCheckVerif> findLatestForRealmAndEmail(String realmId, String email) {
        return querySingle(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND email = ? ORDER BY createdAt DESC",
                AccountVerifiedDbManager::toInfoNoBlob, realmId, email);
    }

    /** The full row, document included — see the class javadoc for who may call this. */
    public Optional<AccountCheckVerif> findWithBlob(String idRequest, String email) {
        return querySingle(dbManager,
                "SELECT idRequest, realmId, email, statusRequest, blobAccount, createdAt, lastModif"
                        + " FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                AccountVerifiedDbManager::toInfoWithBlob, idRequest, email);
    }

    /**
     * Requests of one realm filed before {@code createdBefore}, documents included so the caller
     * can take their vault entries with them (see AccountRequestPurge).
     */
    public List<AccountCheckVerif> findExpired(String realmId, long createdBefore) {
        return queryList(dbManager,
                "SELECT idRequest, realmId, email, statusRequest, blobAccount, createdAt, lastModif"
                        + " FROM confAccountBlobVerif WHERE realmId = ? AND createdAt < ? ORDER BY createdAt",
                AccountVerifiedDbManager::toInfoWithBlob, realmId, createdBefore);
    }

    /** Every realm a request was filed for — so the purge covers realms no longer registered. */
    public List<String> findAllRealmIds() {
        return queryList(dbManager, "SELECT DISTINCT realmId FROM confAccountBlobVerif",
                rs -> rs.getString("realmId"));
    }

    public void updateStatut(String idRequest, String email, StatusAccountInVerify statusAccountInVerify) {
        executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET statusRequest = ?, lastModif = ? WHERE idRequest = ? AND email = ?",
                "Erreur lors de la mise à jour de l'état de la demande : " + email + " - " + idRequest,
                statusAccountInVerify.name(), System.currentTimeMillis(), idRequest, email);
    }

    /**
     * Reads the document and empties the column in one step — a request is turned into an account
     * exactly once, and what is left behind is a trace, not something a second call could replay.
     * Empty if there is no such request, or if its document is already gone.
     */
    public Optional<String> selectAndDeleteBlob(String idRequest, String email) {
        Optional<String> blob = querySingle(dbManager,
                "SELECT blobAccount FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                rs -> rs.getString("blobAccount"), idRequest, email);
        if (blob.isEmpty()) {
            return Optional.empty();
        }
        int cleared = executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET blobAccount = NULL, lastModif = ?"
                        + " WHERE idRequest = ? AND email = ? AND blobAccount IS NOT NULL",
                "Erreur lors de la suppression du document de la demande : " + email + " - " + idRequest,
                System.currentTimeMillis(), idRequest, email);
        // Lost the race against another validation of the same request: that one has the document.
        return cleared == 1 ? blob : Optional.empty();
    }

    public void deleteOneEntry(String idRequest, String email) {
        executeUpdate(dbManager, "DELETE FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                "Erreur lors de la suppression de la demande : " + email + " - " + idRequest, idRequest, email);
    }

    /** Every request filed for this address, documents included — for the caller to clean up. */
    public List<AccountCheckVerif> findAllWithBlobForEmail(String email) {
        return queryList(dbManager,
                "SELECT idRequest, realmId, email, statusRequest, blobAccount, createdAt, lastModif"
                        + " FROM confAccountBlobVerif WHERE email = ?",
                AccountVerifiedDbManager::toInfoWithBlob, email);
    }
}
