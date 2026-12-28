package com.projectt48.T10.db;

import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.internal.StoredAccountRequest;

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
            "idRequest, realmId, email, requestApprovalUser, requestApprovalAdmin,"
                    + " CASE WHEN blobAccount IS NULL THEN 0 ELSE 1 END AS documentHeld,"
                    + " usernameRequested, browserContext, passwordHashRef, secretVaultRef, createdAt, lastModif";

    private static final String COLUMNS_NO_BLOB = "SELECT " + FIELDS_NO_BLOB + " FROM confAccountBlobVerif";

    private static final String COLUMNS_WITH_BLOB =
            "SELECT " + FIELDS_NO_BLOB + ", blobAccount FROM confAccountBlobVerif";

    /** Still waiting: it holds its document. */
    private static final String WAITING = "blobAccount IS NOT NULL";

    private static final String USER_COLUMN = "requestApprovalUser";
    private static final String ADMIN_COLUMN = "requestApprovalAdmin";

    /** Agreed to by both: once its document is gone, it is an account. */
    private static final String BECAME_ACCOUNT = USER_COLUMN + " = '" + StatusAccountInVerify.verified.name() + "' AND "
            + ADMIN_COLUMN + " = '" + StatusAccountInVerify.verified.name() + "'";

    private final DbManager dbManager;
    public AccountVerifiedDataBase(DbManager dbManager) {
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
                approval(rs.getString(USER_COLUMN)),
                approval(rs.getString(ADMIN_COLUMN)),
                rs.getInt("documentHeld") == 1,
                rs.getString("usernameRequested"),
                rs.getString("browserContext"),
                rs.getString("passwordHashRef"),
                rs.getString("secretVaultRef"),
                rs.getLong("createdAt"),
                lastModification);
    }

    /**
     * An agreement written by a version that knew a name this one does not reads as
     * {@link StatusAccountInVerify#rejected}: a request nobody here can interpret must not become
     * an account, and the row is kept as every settled request is.
     */
    private static StatusAccountInVerify approval(String stored) {
        try {
            return StatusAccountInVerify.valueOf(stored);
        } catch (IllegalArgumentException | NullPointerException unknown) {
            return StatusAccountInVerify.rejected;
        }
    }

    public void insert(StoredAccountRequest record) {
        executeUpdate(dbManager,
                "INSERT INTO confAccountBlobVerif (idRequest, realmId, email, requestApprovalUser, requestApprovalAdmin,"
                        + " blobAccount, usernameRequested, browserContext, passwordHashRef, secretVaultRef, createdAt,"
                        + " lastModif) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Error saving the account creation request " + record.idRequest(),
                record.idRequest(),
                record.realmId(),
                record.email(),
                record.requestApprovalUser().name(),
                record.requestApprovalAdmin().name(),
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

    /** The requests on this address waiting for its owner's agreement, newest first. */
    public List<StoredAccountRequest> findAwaitingUserForEmail(String email) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE email = ? AND " + WAITING + " AND " + USER_COLUMN
                        + " = ? ORDER BY createdAt DESC",
                AccountVerifiedDataBase::toInfoNoBlob, email, StatusAccountInVerify.noVerified.name());
    }

    /** The requests still waiting on one realm, for whoever they wait, oldest first. */
    public List<StoredAccountRequest> findPendingForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND " + WAITING + " ORDER BY createdAt",
                AccountVerifiedDataBase::toInfoNoBlob, realmId);
    }

    /** The requests of one realm waiting for an administrator's agreement, oldest first. */
    public List<StoredAccountRequest> findAwaitingAdminForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND " + WAITING + " AND " + ADMIN_COLUMN
                        + " = ? ORDER BY createdAt",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, StatusAccountInVerify.noVerified.name());
    }

    /**
     * The refusals an administrator of one realm wrote and has not taken back, most recent first —
     * the ones an administrator may lift.
     */
    public List<StoredAccountRequest> findRefusedByAdminForRealm(String realmId) {
        return queryList(dbManager, COLUMNS_NO_BLOB + " WHERE realmId = ? AND " + ADMIN_COLUMN
                        + " = ? ORDER BY createdAt DESC",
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
    /** Replaces the document of a request still holding one. */
    public void updateDocument(String idRequest, String email, String blob) {
        executeUpdate(dbManager, "UPDATE confAccountBlobVerif SET blobAccount = ? WHERE idRequest = ? AND email = ? AND "
                + WAITING, "Error updating the document of a request", blob, idRequest, email);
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
                COLUMNS_WITH_BLOB + " WHERE realmId = ? AND " + WAITING + " AND createdAt < ? ORDER BY createdAt",
                AccountVerifiedDataBase::toInfoWithBlob, realmId, createdBefore);
    }

    /**
     * Settled requests of one realm that still name vault material, last touched before
     * {@code changedBefore} — an owner who opened a request's detail and never came back to choose.
     * Never one that became an account: whatever its row still names is that account's.
     */
    public List<StoredAccountRequest> findAbandonedVaultMaterial(String realmId, long changedBefore) {
        return queryList(dbManager,
                COLUMNS_NO_BLOB + " WHERE realmId = ? AND blobAccount IS NULL"
                        + " AND (passwordHashRef IS NOT NULL OR secretVaultRef IS NOT NULL)"
                        + " AND NOT (" + BECAME_ACCOUNT + ")"
                        + " AND COALESCE(lastModif, createdAt) < ?",
                AccountVerifiedDataBase::toInfoNoBlob, realmId, changedBefore);
    }

    /** Every realm a request was filed for — so the sweep covers realms no longer registered. */
    public List<String> findAllRealmIds() {
        return queryList(dbManager, "SELECT DISTINCT realmId FROM confAccountBlobVerif",
                rs -> rs.getString("realmId"));
    }

    /** The owner of the address decided: {@code requestApprovalUser} takes {@code decision}. */
    public void updateApprovalUser(String idRequest, String email, StatusAccountInVerify decision) {
        updateApproval(USER_COLUMN, idRequest, email, decision);
    }

    /**
     * An administrator of the realm decided: {@code requestApprovalAdmin} takes {@code decision}.
     */
    public void updateApprovalAdmin(String idRequest, String email, StatusAccountInVerify decision) {
        updateApproval(ADMIN_COLUMN, idRequest, email, decision);
    }

    private void updateApproval(String column, String idRequest, String email, StatusAccountInVerify decision) {
        executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET " + column + " = ?, lastModif = ? WHERE idRequest = ? AND email = ?",
                "Error saving a decision on the request: " + idRequest,
                decision.name(), System.currentTimeMillis(), idRequest, email);
    }

    /**
     * One of the two agreements given to a request still waiting for it.
     *
     * @return whether it was: not, once somebody settled the request meanwhile
     */
    public boolean agree(String idRequest, String email, boolean byUser) {
        String column = byUser ? USER_COLUMN : ADMIN_COLUMN;
        return executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET " + column + " = ?, lastModif = ? WHERE idRequest = ? AND email = ? AND "
                        + WAITING + " AND " + column + " = ?",
                "Error saving an agreement on the request: " + idRequest,
                StatusAccountInVerify.verified.name(), System.currentTimeMillis(), idRequest, email,
                StatusAccountInVerify.noVerified.name()) == 1;
    }

    /**
     * Reads the document and empties the column in one step — a document leaves this table once,
     * whether it goes on to become an account or into the screen that shows its detail.
     */
    public Optional<String> selectAndDeleteBlob(String idRequest, String email) {
        return takeBlob(idRequest, email, null);
    }

    /**
     * The same, writing the owner's refusal in the same statement — what reading a request's detail
     * does (see AccountVerifiedService#consumeDetails).
     */
    public Optional<String> selectAndRefuseByUser(String idRequest, String email) {
        return takeBlob(idRequest, email, USER_COLUMN);
    }

    private Optional<String> takeBlob(String idRequest, String email, String refusingColumn) {
        Optional<String> blob = querySingle(dbManager,
                "SELECT blobAccount FROM confAccountBlobVerif WHERE idRequest = ? AND email = ?",
                rs -> rs.getString("blobAccount"), idRequest, email);
        if (blob.isEmpty()) {
            return Optional.empty();
        }
        String failure = "Error deleting the request document: " + idRequest;
        int cleared = (refusingColumn == null)
                ? executeUpdate(dbManager,
                        "UPDATE confAccountBlobVerif SET blobAccount = NULL, lastModif = ?"
                                + " WHERE idRequest = ? AND email = ? AND blobAccount IS NOT NULL",
                        failure, System.currentTimeMillis(), idRequest, email)
                : executeUpdate(dbManager,
                        "UPDATE confAccountBlobVerif SET blobAccount = NULL, " + refusingColumn + " = ?, lastModif = ?"
                                + " WHERE idRequest = ? AND email = ? AND blobAccount IS NOT NULL",
                        failure, StatusAccountInVerify.rejected.name(), System.currentTimeMillis(), idRequest, email);
        // Lost the race against another reader of the same request: that one has the document.
        return cleared == 1 ? blob : Optional.empty();
    }

    /**
     * Puts the document back, with the owner's agreement — for a request whose detail its owner
     * read (which refused it) and then approved, while an administrator of the realm has still to
     * agree.
     *
     * @return whether it was put back: once only, and never after its vault material went
     */
    public boolean restoreApprovedByUser(String idRequest, String email, String blob, String passwordHashRef) {
        return executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET blobAccount = ?, " + USER_COLUMN + " = ?, lastModif = ?"
                        + REFUSED_BY_READING,
                "Error putting the request back on hold: " + idRequest,
                blob, StatusAccountInVerify.verified.name(), System.currentTimeMillis(),
                idRequest, email, StatusAccountInVerify.rejected.name(), passwordHashRef) == 1;
    }

    /** The one row an owner's reading refused, while it still names what its document needs. */
    private static final String REFUSED_BY_READING = " WHERE idRequest = ? AND email = ? AND blobAccount IS NULL AND "
            + USER_COLUMN + " = ? AND passwordHashRef = ?";

    /** The owner agrees after reading: the refusal that reading wrote becomes an agreement — once. */
    public boolean agreeAfterReading(String idRequest, String email, String passwordHashRef) {
        return executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET " + USER_COLUMN + " = ?, lastModif = ?" + REFUSED_BY_READING,
                "Error saving an agreement on the request: " + idRequest,
                StatusAccountInVerify.verified.name(), System.currentTimeMillis(),
                idRequest, email, StatusAccountInVerify.rejected.name(), passwordHashRef) == 1;
    }

    /**
     * Takes from a refused request the vault entries it names, to delete them.
     *
     * @return whether they are the caller's to delete: not when an account took them, nor when somebody
     * else did this first
     */
    public boolean takeVaultRefsOfRefused(String idRequest, String email, String passwordHashRef) {
        return executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET passwordHashRef = NULL, secretVaultRef = NULL"
                        + " WHERE idRequest = ? AND email = ? AND blobAccount IS NULL AND passwordHashRef = ?"
                        + " AND NOT (" + BECAME_ACCOUNT + ")",
                "Error releasing the vault references: " + idRequest, idRequest, email, passwordHashRef) == 1;
    }
    /**
     * Forgets the vault material this request named — in the transaction that gives it to the account, or
     * before it is deleted from the vault: never a row naming what is no longer its own.
     */
    public void clearVaultRefs(String idRequest, String email) {
        executeUpdate(dbManager,
                "UPDATE confAccountBlobVerif SET passwordHashRef = NULL, secretVaultRef = NULL"
                        + " WHERE idRequest = ? AND email = ?",
                "Error releasing the vault references: " + idRequest,
                idRequest, email);
    }

    /**
     * Deletes a row, provided it is still as it was read.
     *
     * @return whether it was: what it names in the vault is then the caller's to delete
     */
    public boolean deleteAsRead(StoredAccountRequest read) {
        String unchanged = "DELETE FROM confAccountBlobVerif WHERE idRequest = ? AND email = ? AND blobAccount IS "
                + (read.documentHeld() ? "NOT NULL" : "NULL") + " AND passwordHashRef ";
        String failure = "Error deleting the request: " + read.idRequest();
        return (read.passwordHashRef() == null
                ? executeUpdate(dbManager, unchanged + "IS NULL", failure, read.idRequest(), read.email())
                : executeUpdate(dbManager, unchanged + "= ?", failure, read.idRequest(), read.email(),
                        read.passwordHashRef())) == 1;
    }
    /** Every request filed for this address, documents included — for the caller to clean up. */
    public List<StoredAccountRequest> findAllWithBlobForEmail(String email) {
        return queryList(dbManager, COLUMNS_WITH_BLOB + " WHERE email = ?",
                AccountVerifiedDataBase::toInfoWithBlob, email);
    }
}
