package com.projectt48.T10.db;

import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * Vault for GlobalEncrypt symmetric keys, kept physically separate from the ciphertext they
 * protect (e.g. confUserRealm.twoFactorSecret), indexed by idTransactionCallEncrypt. Without
 * this separation, a leak of the business table alone would be enough to decrypt everything.
 * <p>
 * A key leaves with its ciphertext: an account's TOTP secret when the realm link is deleted and when
 * the secret is replaced or removed (UserDataBase), a captcha or OIDC secret when its row is deleted.
 */
public class EncryptKeyVaultDataBase {

    private final AccountDbManager dbManager;

    public EncryptKeyVaultDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public void storeKey(String idTransaction, String keySymmetric) {
        String insertSQL = "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric) VALUES (?, ?)";
        executeUpdate(dbManager, insertSQL,
                "Erreur lors de l'enregistrement de la clé pour la transaction : " + idTransaction,
                idTransaction, keySymmetric);
    }

    public Optional<String> getKey(String idTransaction) {
        String selectSQL = "SELECT keySymmetric FROM confEncryptKeyVault WHERE idTransaction = ?";
        return querySingle(dbManager, selectSQL, rs -> rs.getString("keySymmetric"), idTransaction);
    }

    /** Deletes a transaction's key — see GlobalEncryptCipher#deleteVaultEntry, the way callers reach it. */
    public void deleteKey(String idTransaction) {
        String deleteSQL = "DELETE FROM confEncryptKeyVault WHERE idTransaction = ?";
        executeUpdate(dbManager, deleteSQL,
                "Erreur lors de la suppression de la clé pour la transaction : " + idTransaction,
                idTransaction);
    }
}
