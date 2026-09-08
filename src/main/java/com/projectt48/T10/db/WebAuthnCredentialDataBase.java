package com.projectt48.T10.db;

import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * WebAuthn (Passkey) credential storage — one row per credential, an idUser can have several
 * (one per device/authenticator). Credential content (attestation, COSE public key, signature
 * counter...) is stored as opaque JSON (serialized by webauthn4j via ObjectConverter in
 * Service/WebAuthnService), avoiding a hand-rolled CredentialRecord reconstruction.
 */
public class WebAuthnCredentialDataBase {

    private final AccountDbManager dbManager;

    public WebAuthnCredentialDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public record StoredCredential(String idUser, String idRealm, String credentialIdBase64, String label, String credentialJson) {
    }

    public void save(String idUser, String idRealm, String credentialIdBase64, String label, String credentialJson) {
        String insertSQL = "INSERT INTO userWebAuthnCredential (idUser, idRealm, credentialId, label, credentialJson, createdAtEpochMs) VALUES (?, ?, ?, ?, ?, ?)";
        executeUpdate(dbManager, insertSQL, "Erreur lors de l'enregistrement du credential WebAuthn pour l'idUser : " + idUser,
                idUser, idRealm, credentialIdBase64, label, credentialJson, System.currentTimeMillis());
    }

    public Optional<StoredCredential> findByCredentialId(String idRealm, String credentialIdBase64) {
        String selectSQL = "SELECT idUser, idRealm, credentialId, label, credentialJson FROM userWebAuthnCredential WHERE idRealm = ? AND credentialId = ?";
        return querySingle(dbManager, selectSQL, rs -> new StoredCredential(
                rs.getString("idUser"), rs.getString("idRealm"), rs.getString("credentialId"),
                rs.getString("label"), rs.getString("credentialJson")
        ), idRealm, credentialIdBase64);
    }

    public List<StoredCredential> findByUser(String idRealm, String idUser) {
        String selectSQL = "SELECT idUser, idRealm, credentialId, label, credentialJson FROM userWebAuthnCredential WHERE idRealm = ? AND idUser = ?";
        return queryList(dbManager, selectSQL, rs -> new StoredCredential(
                rs.getString("idUser"), rs.getString("idRealm"), rs.getString("credentialId"),
                rs.getString("label"), rs.getString("credentialJson")
        ), idRealm, idUser);
    }

    public void updateCredentialJson(String idRealm, String credentialIdBase64, String credentialJson) {
        String updateSQL = "UPDATE userWebAuthnCredential SET credentialJson = ? WHERE idRealm = ? AND credentialId = ?";
        executeUpdateQuiet(dbManager, updateSQL, "Erreur lors de la mise à jour du compteur de signature WebAuthn : " + credentialIdBase64,
                credentialJson, idRealm, credentialIdBase64);
    }

    public void delete(String idRealm, String idUser, String credentialIdBase64) {
        String deleteSQL = "DELETE FROM userWebAuthnCredential WHERE idRealm = ? AND idUser = ? AND credentialId = ?";
        executeUpdateQuiet(dbManager, deleteSQL, "Erreur lors de la suppression du credential WebAuthn : " + credentialIdBase64,
                idRealm, idUser, credentialIdBase64);
    }

    /**
     * Deletes every passkey idUser has on this realm. No vault involvement (unlike
     * confUserRealm.twoFactorSecret): credentialJson is opaque webauthn4j storage, not a
     * GlobalEncryptCipher blob — see class Javadoc.
     */
    public void deleteAllByUser(String idRealm, String idUser) {
        String deleteSQL = "DELETE FROM userWebAuthnCredential WHERE idRealm = ? AND idUser = ?";
        executeUpdateQuiet(dbManager, deleteSQL, "Erreur lors de la suppression des credentials WebAuthn pour l'idUser : " + idUser,
                idRealm, idUser);
    }
}
