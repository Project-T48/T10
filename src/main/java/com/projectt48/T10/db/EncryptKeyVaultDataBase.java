package com.projectt48.T10.db;

import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * Vault for GlobalEncrypt symmetric keys, kept physically separate from the ciphertext they protect
 * (e.g. confUserRealm.twoFactorSecret), indexed by idTransactionCallEncrypt.
 */
public class EncryptKeyVaultDataBase {

    private final DbManager dbManager;

    public EncryptKeyVaultDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    public void storeKey(String idTransaction, String keySymmetric) {
        String insertSQL = "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, ?)";
        executeUpdate(dbManager, insertSQL,
                "Error saving the key for the transaction: " + idTransaction,
                idTransaction, keySymmetric, System.currentTimeMillis());
    }

    public Optional<String> getKey(String idTransaction) {
        String selectSQL = "SELECT keySymmetric FROM confEncryptKeyVault WHERE idTransaction = ?";
        return querySingle(dbManager, selectSQL, rs -> rs.getString("keySymmetric"), idTransaction);
    }

    /**
     * Deletes a transaction's key — see GlobalEncryptCipher#deleteVaultEntry, the way callers reach
     * it.
     */
    public void deleteKey(String idTransaction) {
        String deleteSQL = "DELETE FROM confEncryptKeyVault WHERE idTransaction = ?";
        executeUpdate(dbManager, deleteSQL,
                "Error deleting the key for the transaction: " + idTransaction,
                idTransaction);
    }
}
