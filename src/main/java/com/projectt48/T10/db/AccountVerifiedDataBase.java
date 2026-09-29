package com.projectt48.T10.db;

import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.records.StoredAccountRequest;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * confAccountBlobVerif — the account creations waiting for their validation, and the trace of those
 * already settled (see AccountVerifiedService, which owns the rules; this layer only reads and
 * writes rows).
 */
public class AccountVerifiedDataBase {

    private static final String FIELDS_NO_BLOB =
            "idRequest, realmId, email, statusRequest, usernameRequested, browserContext,"
                    + " passwordHashRef, secretVaultRef, createdAt, lastModif";

    private static final String COLUMNS_NO_BLOB = "SELECT " + FIELDS_NO_BLOB + " FROM confAccountBlobVerif";

    private static final String COLUMNS_WITH_BLOB =
            "SELECT " + FIELDS_NO_BLOB + ", blobAccount FROM confAccountBlobVerif";

    private final AccountDbManager dbManager;

    public AccountVerifiedDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    private static StoredAccountRequest toInfoNoBlob(ResultSet rs) throws SQLException {
        return toInfo(rs, null);
    }

    private static StoredAccountRequest toInfoWithBlob(ResultSet rs) throws SQLException {
        return toInfo(rs, rs.getString("blobAccount"));
    }

    private static StoredAccountRequest toInfo(ResultSet rs, String blob) throws SQLException {
        long lastModif = rs.getLong("lastModif");
        // Read right after the column it belongs to: wasNull() answers about the LAST column read,
        // so asking it once the other fields have been read would answer about one of those.
        Long lastModification = rs.wasNull() ? null : lastModif;
        return new StoredAccountRequest(
                rs.getString("idRequest"),
                rs.getString("realmId"),
                rs.getString("email"),
                blob,
                status(rs.getString("statusRequest")),
                rs.getString("usernameRequested"),
                rs.getString("browserContext"),
                rs.getString("passwordHashRef"),
                rs.getString("secretVaultRef"),
                rs.getLong("createdAt"),
                lastModification);
    }

    /**
     * A status written by a version that knew a name this one does not reads as
     * {@link StatusAccountInVerify#rejected}: a request nobody here can interpret must not stay
     * validatable, and the row is kept as every settled request is.
     */
    private static StatusAccountInVerify status(String stored) {
        try {
            return StatusAccountInVerify.valueOf(stored);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            return StatusAccountInVerify.rejected;
        }
    }

    public void insert(StoredAccountRequest record) {
        executeUpdate(dbManager,
                "INSERT INTO confAccountBlobVerif (idRequest, realmId, email, statusRequest, blobAccount,"
                        + " usernameRequested, browserContext, passwordHashRef, secretVaultRef, createdAt, lastModif)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Erreur lors de l'enregistrement de la demande de création de compte pour l'email : " + record.email(),
                record.idRequest(),
                record.realmId(),
                record.email(),
                record.statusRequest().name(),
                record.blobAccount(),
                record.usernameRequested(),
                record.browserContext(),
                record.passwordHashRef(),
                record.secretVaultRef(),
                record.createdAt(),
                record.lastModif());
    }

    public Optional<StoredAccountRequest> findRecordNoBlob(String email, String idRequest) {
        return querySingle(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? AND idRequest = ?",
                AccountVerifiedDataBase::toInfoNoBlob, email, idRequest);
    }

    /** Every request filed for this address, newest first — whatever became of them. */
    public List<StoredAccountRequest> findListRecordNoBlob(String email) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? ORDER BY createdAt DESC",
                AccountVerifiedDataBase::toInfoNoBlob, email);
    }

    /** The requests of this address still waiting, newest first. */
    public List<StoredAccountRequest> findPendingForEmail(String email) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? AND statusRequest = ? ORDER BY createdAt DESC",
                AccountVerifiedDataBase::toInfoNoBlob, email, StatusAccountInVerify.noVerified.name());
    }

    /** The requests still waiting on one realm, oldest first — the administrator's list. */
    public List<StoredAccountRequest> findPendingForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND statusRequest = ? ORDER BY createdAt",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, StatusAccountInVerify.noVerified.name());
    }

    /**
     * The refusals still holding an address out of one realm, most recent first — what its
     * administrator may lift.
     */
    public List<StoredAccountRequest> findRefusedForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND statusRequest = ? ORDER BY createdAt DESC",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, StatusAccountInVerify.rejected.name());
    }

    /**
     * The last request this address filed on this realm, whatever became of it — what decides
     * whether it may file another one (see AccountVerifiedService#submit).
     */
    public Optional<StoredAccountRequest> findLatestForRealmAndEmail(String realmId, String email) {
        return querySingle(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND email = ? ORDER BY createdAt DESC",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, email);
    }

    /** The full row, document included — see the class javadoc for who may call this. */
    public Optional<StoredAccountRequest> findWithBlob(String idRequest, String email) {
        return querySingle(dbManager, COLUMNS_WITH_BLOB + " WHERE idRequest = ? AND email = ?",
                AccountVerifiedDataBase::toInfoWithBlob, idRequest, email);
    }

    /**
     * Requests of one realm still waiting and filed before {@code createdBefore}, documents
     * included so the caller can take their vault entries with them (see AccountRequestPurge).
     */
    public List<StoredAccountRequest> findExpiredPending(String realmId, long createdBefore) {
        return queryList(dbManager,
                COLUMNS_WITH_BLOB + " WHERE realmId = ? AND statusRequest = ? AND createdAt < ? ORDER BY createdAt",
                AccountVerifiedDataBase::toInfoWithBlob, realmId, StatusAccountInVerify.noVerified.name(),
                createdBefore);
    }

    /**
     * Settled requests of one realm that still name vault material, last touched before
     * {@code changedBefore} — an owner who opened a request's detail and never came back to choose.
     */
    public List<StoredAccountRequest> findAbandonedVaultMaterial(String realmId, long changedBefore) {
        return queryList(dbManager,
                COLUMNS_NO_BLOB + " WHERE realmId = ? AND statusRequest <> ?"
                        + " AND (passwordHashRef IS NOT NULL OR secretVaultRef IS NOT NULL)"
                        + " AND COALESCE(lastModif, createdAt) < ?",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, StatusAccountInVerify.noVerified.name(),
                changedBefore);
    }

    /** Every realm a request was filed for — so the sweep covers realms no longer registered. */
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
     * Reads the document and empties the column in one step — a document leaves this table once,
     * whether it goes on to become an account or into the screen that shows its detail.
     */
    public Optional<String> selectAndDeleteBlob(String idRequest, String email) {
        return takeBlob(idRequest, email, null);
    }

    /** The same, settling the request to {@code settledAs} in the same statement. */
    public Optional<String> selectAndSettleBlob(String idRequest, String email, StatusAccountInVerify settledAs) {
        return takeBlob(idRequest, email, settledAs);
    }

    private Optional<String> takeBlob(String idRequest, String email, StatusAccountInVerify settledAs) {
        Optional<String> blob = querySingle(dbManager,
                "SELECT blobAccount FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                rs -> rs.getString("blobAccount"), idRequest, email);
        if (blob.isEmpty()) {
            return Optional.empty();
        }
        String failure = "Erreur lors de la suppression du document de la demande : " + email + " - " + idRequest;
        int cleared = (settledAs == null)
                ? executeUpdate(dbManager,
                        "UPDATE confAccountBlobVerif SET blobAccount = NULL, lastModif = ?"
                                + " WHERE idRequest = ? AND email = ? AND blobAccount IS NOT NULL",
                        failure, System.currentTimeMillis(), idRequest, email)
                : executeUpdate(dbManager,
                        "UPDATE confAccountBlobVerif SET blobAccount = NULL, statusRequest = ?, lastModif = ?"
                                + " WHERE idRequest = ? AND email = ? AND blobAccount IS NOT NULL",
                        failure, settledAs.name(), System.currentTimeMillis(), idRequest, email);
        // Lost the race against another reader of the same request: that one has the document.
        return cleared == 1 ? blob : Optional.empty();
    }

    /**
     * Forgets the vault material this request named — called once that material has been taken over
     * by the account that was created, or deleted from the vaults.
     */
    public void clearVaultRefs(String idRequest, String email) {
        executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET passwordHashRef = NULL, secretVaultRef = NULL"
                        + " WHERE idRequest = ? AND email = ?",
                "Erreur lors de la libération des références de coffre : " + email + " - " + idRequest,
                idRequest, email);
    }

    public void deleteOneEntry(String idRequest, String email) {
        executeUpdate(dbManager, "DELETE FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                "Erreur lors de la suppression de la demande : " + email + " - " + idRequest, idRequest, email);
    }

    /** Every request filed for this address, documents included — for the caller to clean up. */
    public List<StoredAccountRequest> findAllWithBlobForEmail(String email) {
        return queryList(dbManager, COLUMNS_WITH_BLOB + " WHERE email = ?",
                AccountVerifiedDataBase::toInfoWithBlob, email);
    }
}
