package com.projectt48.T10.db;

import com.projectt48.T10.exceptions.SecretUnavailableException;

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

    /**
     * Stores a key — sealed when a key server protects the vault (VaultProtection).
     *
     * @throws SecretUnavailableException if it does, and the key that seals is not open
     */
    public void storeKey(String idTransaction, String keySymmetric) {
        String insertSQL = "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, ?)";
        dbManager.vaultProtection().storing(idTransaction, keySymmetric, stored -> executeUpdate(dbManager, insertSQL,
                "Error saving the key for the transaction: " + idTransaction,
                idTransaction, stored, System.currentTimeMillis()));
    }

    /**
     * The key of a transaction — empty when the vault does not have it, or no longer reads it.
     *
     * @throws SecretUnavailableException if it is sealed, and the key that seals is not open
     */
    public Optional<String> getKey(String idTransaction) {
        String selectSQL = "SELECT keySymmetric FROM confEncryptKeyVault WHERE idTransaction = ?";
        return querySingle(dbManager, selectSQL, rs -> rs.getString("keySymmetric"), idTransaction)
                .flatMap(stored -> dbManager.vaultProtection().read(idTransaction, stored));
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
