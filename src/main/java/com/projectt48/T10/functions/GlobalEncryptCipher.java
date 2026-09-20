package com.projectt48.T10.functions;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.EncryptKeyVaultDataBase;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.exception.globalEncryptException;
import com.projectt48.globalEncryptCore.model.encryptOutput;
import com.projectt48.globalEncryptCore.model.parameterEncrypt;
import com.projectt48.globalEncryptVector.api.globalEncrypt;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;

public final class GlobalEncryptCipher {

    // Previous fixed defaults, kept as the values callers use unless they choose otherwise.
    public static final enumLevel DEFAULT_LEVEL = enumLevel.critical;
    public static final enumAlgoSymmetric DEFAULT_ALGO = enumAlgoSymmetric.AES;

    private GlobalEncryptCipher() {
        // utility class
    }

    /**
     * Encrypts a plaintext value with the given level/algo (stored alongside the blob's own
     * self-describing copy — see callers, e.g. UserDataBase — for SQL-queryable auditing).
     * Returns {@code null} if the input is {@code null}. The symmetric key is extracted and
     * stored in the dedicated vault (dbManager required); the returned blob never contains the
     * key needed to decrypt itself.
     */
    public static String encrypt(AccountDbManager dbManager, String plainValue, enumLevel level, enumAlgoSymmetric algo) {
        if (plainValue == null) {
            return null;
        }

        parameterEncrypt param = new parameterEncrypt();
        param.setPlainText(plainValue);
        param.setSymmetricOnly(true);
        param.setCompress(true);
        param.setRunInBrutText(true);
        param.setLevel(level);
        param.setAlgoSymmetric(algo);
        param.setExportFormat(ExportFormat.JSON);

        String serializedModel = globalEncrypt.encryptData(param);
        if (serializedModel == null || serializedModel.isBlank()) {
            throw new IllegalStateException("[T10] Échec du chiffrement GlobalEncrypt : résultat vide.");
        }

        encryptOutput output = ModelUnify.importData(ParameterImport.builder(serializedModel, encryptOutput.class).build());
        if (output == null) {
            throw new IllegalStateException("[T10] Échec du chiffrement GlobalEncrypt : réponse non désérialisable.");
        }

        String idTransaction = output.getIdTransactionCallEncrypt();
        String key = output.getSymmetricEncrypt().getKeySymmetricEncrypt();

        new EncryptKeyVaultDataBase(dbManager).storeKey(idTransaction, key);

        // Clear the key from the model BEFORE serializing the blob that gets stored — this is
        // what enforces the physical separation.
        output.getSymmetricEncrypt().setKeySymmetricEncrypt("");
        return ModelUnify.exportModel(ParameterExport.builder(output)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /**
     * Decrypts a value produced by {@link #encrypt(AccountDbManager, String)}. Returns
     * {@code null} if the input is {@code null}.
     *
     * @throws IllegalStateException if the blob is unreadable, the associated key is missing
     *                                from the vault, or GlobalEncrypt rejects the decryption
     *                                (globalEncryptException — invalid auth tag, tampered data).
     */
    public static String decrypt(AccountDbManager dbManager, String storedValue) {
        if (storedValue == null) {
            return null;
        }

        encryptOutput output = ModelUnify.importData(ParameterImport.builder(storedValue, encryptOutput.class).build());
        if (output == null) {
            throw new IllegalStateException("[T10] Échec du déchiffrement GlobalEncrypt : blob non désérialisable.");
        }

        String idTransaction = output.getIdTransactionCallEncrypt();
        String key = new EncryptKeyVaultDataBase(dbManager).getKey(idTransaction)
                .orElseThrow(() -> new IllegalStateException(
                        "[T10] Clé de déchiffrement introuvable dans le coffre pour la transaction : " + idTransaction));

        output.getSymmetricEncrypt().setKeySymmetricEncrypt(key);
        String reassembledModel = ModelUnify.exportModel(ParameterExport.builder(output)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());

        try {
            return globalEncrypt.decryptData(reassembledModel);
        } catch (globalEncryptException e) {
            throw new IllegalStateException("[T10] Échec du déchiffrement GlobalEncrypt : " + e.getMessage(), e);
        }
    }

    /**
     * Deletes the vault entry backing a stored blob (see EncryptKeyVaultDataBase — the physical
     * key/ciphertext separation this class enforces). Callers deleting a row that contains a
     * GlobalEncryptCipher blob (e.g. confUserRealm.twoFactorSecret) MUST call this BEFORE
     * deleting that row: the idTransactionCallEncrypt needed to find the vault entry lives only
     * in the blob itself, not in the vault. No-op if storedValue is null or unreadable.
     */
    public static void deleteVaultEntry(AccountDbManager dbManager, String storedValue) {
        String idTransaction = vaultRefOf(storedValue);
        if (idTransaction == null) {
            return;
        }
        new EncryptKeyVaultDataBase(dbManager).deleteKey(idTransaction);
    }

    /**
     * The vault entry a blob answers to, for a caller that has to remember it elsewhere — a blob
     * about to leave the row that held it (see AccountVerifiedService: a document read into a screen
     * takes its only copy with it, and nothing in the table would name its key any more).
     * {@code null} for a null or unreadable blob.
     */
    public static String vaultRefOf(String storedValue) {
        if (storedValue == null) {
            return null;
        }
        encryptOutput output = ModelUnify.importData(ParameterImport.builder(storedValue, encryptOutput.class).build());
        return (output == null) ? null : output.getIdTransactionCallEncrypt();
    }

    /** Deletes a vault entry by the reference {@link #vaultRefOf} gave. No-op on null. */
    public static void deleteVaultKey(AccountDbManager dbManager, String idTransaction) {
        if (idTransaction == null) {
            return;
        }
        new EncryptKeyVaultDataBase(dbManager).deleteKey(idTransaction);
    }
}
