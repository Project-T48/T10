package com.projectt48.T10.db;

import com.projectt48.T10.internal.RgpdPasskey;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * WebAuthn (Passkey) credential storage — one row per credential, an idUser can have several (one
 * per device/authenticator).
 */
public class WebAuthnCredentialDataBase {

    private final DbManager dbManager;

    public WebAuthnCredentialDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** @param revokedAt when T10 stopped trusting it, or null for a passkey in use */
    public record StoredCredential(String idUser, String idRealm, String credentialIdBase64, String label,
                                   String credentialJson, Long revokedAt) {
        public boolean isRevoked() {
            return revokedAt != null;
        }
    }

    private static final String COLUMNS = "SELECT idUser, idRealm, credentialId, label, credentialJson, revokedAt FROM userWebAuthnCredential";

    private static StoredCredential toCredential(java.sql.ResultSet rs) throws java.sql.SQLException {
        // wasNull speaks of the last column read: ask it straight after revokedAt.
        long revokedAtRead = rs.getLong("revokedAt");
        Long revokedAt = rs.wasNull() ? null : revokedAtRead;
        return new StoredCredential(rs.getString("idUser"), rs.getString("idRealm"), rs.getString("credentialId"),
                rs.getString("label"), rs.getString("credentialJson"), revokedAt);
    }

    public void save(String idUser, String idRealm, String credentialIdBase64, String label, String credentialJson) {
        String insertSQL = "INSERT INTO userWebAuthnCredential (idUser, idRealm, credentialId, label, credentialJson, createdAtEpochMs) VALUES (?, ?, ?, ?, ?, ?)";
        executeUpdate(dbManager, insertSQL, "Error while saving the WebAuthn credential for idUser: " + idUser,
                idUser, idRealm, credentialIdBase64, label, credentialJson, System.currentTimeMillis());
    }

    /** Every passkey of the account here, revoked ones included, as its data tells of them. */
    public List<RgpdPasskey> listForExport(String idRealm, String idUser) {
        return queryList(dbManager, "SELECT label, createdAtEpochMs, revokedAt FROM userWebAuthnCredential"
                + " WHERE idRealm = ? AND idUser = ? ORDER BY createdAtEpochMs", rs -> {
            long revokedAt = rs.getLong("revokedAt");
            boolean inUse = rs.wasNull();
            return new RgpdPasskey(rs.getString("label"), rs.getLong("createdAtEpochMs"), inUse ? null : revokedAt);
        }, idRealm, idUser);
    }

    /** Revoked ones included: the caller must refuse them, and says why. */
    public Optional<StoredCredential> findByCredentialId(String idRealm, String credentialIdBase64) {
        return querySingle(dbManager, COLUMNS + " WHERE idRealm = ? AND credentialId = ?",
                WebAuthnCredentialDataBase::toCredential, idRealm, credentialIdBase64);
    }

    /**
     * The passkeys in use: a revoked one can neither be listed for revocation nor excluded from
     * registration.
     */
    public List<StoredCredential> findByUser(String idRealm, String idUser) {
        return queryList(dbManager, COLUMNS + " WHERE idRealm = ? AND idUser = ? AND revokedAt IS NULL",
                WebAuthnCredentialDataBase::toCredential, idRealm, idUser);
    }

    /** Whether at least one passkey is registered on this realm, whoever it belongs to. */
    public boolean existsForRealm(String idRealm) {
        String countSQL = "SELECT COUNT(*) AS total FROM userWebAuthnCredential WHERE idRealm = ? AND revokedAt IS NULL";
        return querySingle(dbManager, countSQL, rs -> rs.getLong("total"), idRealm).orElse(0L) > 0;
    }

    /** Records the signature counter after a login. */
    public void updateCredentialJson(String idRealm, String credentialIdBase64, String credentialJson) {
        String updateSQL = "UPDATE userWebAuthnCredential SET credentialJson = ? WHERE idRealm = ? AND credentialId = ?";
        executeUpdateQuiet(dbManager, updateSQL, "Error while updating the WebAuthn signature counter: " + credentialIdBase64,
                credentialJson, idRealm, credentialIdBase64);
    }

    /** Stops trusting a passkey. */
    public void revoke(String idRealm, String idUser, String credentialIdBase64, long revokedAt) {
        executeUpdate(dbManager,
                "UPDATE userWebAuthnCredential SET revokedAt = ? WHERE idRealm = ? AND idUser = ? AND credentialId = ? AND revokedAt IS NULL",
                "Error while revoking the WebAuthn credential: " + credentialIdBase64,
                revokedAt, idRealm, idUser, credentialIdBase64);
    }

    /** Deletes every passkey idUser has on this realm, revoked ones included — an erasure. */
    public void deleteAllByUser(String idRealm, String idUser) {
        String deleteSQL = "DELETE FROM userWebAuthnCredential WHERE idRealm = ? AND idUser = ?";
        executeUpdate(dbManager, deleteSQL, "Error while deleting the WebAuthn credentials for idUser: " + idUser,
                idRealm, idUser);
    }
}
