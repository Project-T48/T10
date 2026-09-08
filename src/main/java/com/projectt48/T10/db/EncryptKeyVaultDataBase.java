package com.projectt48.T10.db;

import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.executeUpdateQuiet;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * Vault for GlobalEncrypt symmetric keys, kept physically separate from the ciphertext they
 * protect (e.g. confUserRealm.twoFactorSecret), indexed by idTransactionCallEncrypt. Without
 * this separation, a leak of the business table alone would be enough to decrypt everything.
 *
 * Known limitation: no automatic cleanup of orphaned keys (e.g. TOTP secret rewritten — old
 * key stays here indefinitely). Low impact for now, but revisit if volume grows.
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

    /**
     * Deletes an orphaned transaction's key. Not called automatically yet (see class-level
     * known limitation); available for manual/future cleanup.
     */
    public void deleteKey(String idTransaction) {
        String deleteSQL = "DELETE FROM confEncryptKeyVault WHERE idTransaction = ?";
        executeUpdateQuiet(dbManager, deleteSQL,
                "Erreur lors de la suppression de la clé pour la transaction : " + idTransaction,
                idTransaction);
    }
}
