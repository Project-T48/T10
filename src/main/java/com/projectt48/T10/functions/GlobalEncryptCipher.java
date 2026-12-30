package com.projectt48.T10.functions;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.EncryptKeyVaultDataBase;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.exceptions.SecretUnavailableException;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.exception.globalEncryptException;
import com.projectt48.globalEncryptCore.model.encryptOutput;
import com.projectt48.globalEncryptCore.model.parameterEncrypt;
import com.projectt48.globalEncryptVector.api.globalEncrypt;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.util.Optional;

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
     */
    public static String encrypt(DbManager dbManager, String plainValue, enumLevel level, enumAlgoSymmetric algo) {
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
            throw new IllegalStateException("[T10] GlobalEncrypt encryption failed: empty result.");
        }

        encryptOutput output = GlobalModel.importData(ParameterImport.builder(serializedModel, encryptOutput.class).build());
        if (output == null) {
            throw new IllegalStateException("[T10] GlobalEncrypt encryption failed: response cannot be deserialized.");
        }

        String idTransaction = output.getIdTransactionCallEncrypt();
        String key = output.getSymmetricEncrypt().getKeySymmetricEncrypt();

        new EncryptKeyVaultDataBase(dbManager).storeKey(idTransaction, key);

        // Clear the key from the model BEFORE serializing the blob that gets stored
        output.getSymmetricEncrypt().setKeySymmetricEncrypt("");
        return GlobalModel.exportModel(ParameterExport.builder(output)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /**
     * Decrypts a value produced by {@link #encrypt(DbManager, String)}.
     *
     * @throws IllegalStateException if the secret reads as lost ({@link #read}): the blob is unreadable,
     * its key is missing from the vault, or GlobalEncrypt rejects the decryption
     */
    public static String decrypt(DbManager dbManager, String storedValue) {
        Read read = read(dbManager, storedValue);
        if (read.state() == SecretState.LOST) {
            throw new IllegalStateException("[T10] GlobalEncrypt decryption failed: the secret is lost or unreadable.");
        }
        if (read.state() == SecretState.UNAVAILABLE) {
            throw unavailable("A stored secret");
        }
        return read.value();
    }

    /** The refusal of a secret the vault cannot open for now — said as an outage. */
    public static SecretUnavailableException unavailable(String what) {
        return new SecretUnavailableException("[T10] " + what + " is unavailable for now: the vault is protected and its "
                + "key is not open yet. It is not lost.", null);
    }

    /** A stored secret as read: what it is, and its value when the vault still has it. */
    public record Read(SecretState state, @Nullable String value) {
        static final Read NONE = new Read(SecretState.NONE, null);
        static final Read LOST = new Read(SecretState.LOST, null);
        static final Read UNAVAILABLE = new Read(SecretState.UNAVAILABLE, null);
    }

    /**
     * Reads a value produced by {@link #encrypt}, without failing on a secret the vault lost: the
     * reader gets a refusal to give ({@link SecretState#LOST}), not an exception that takes every
     * other row of its query down with it; the same for one it cannot open for now ({@link SecretState#UNAVAILABLE}). A vault that cannot be reached still throws
     * (DatabaseAccessException): an outage is not a loss.
     */
    public static Read read(DbManager dbManager, @Nullable String storedValue) {
        if (storedValue == null) {
            return Read.NONE;
        }
        if (SecretState.isMarker(storedValue)) {
            return Read.LOST;
        }
        encryptOutput output = importBlob(storedValue);
        if (output == null) {
            LogAPI.warnFor("T10", "GlobalEncryptCipher", "[T10] Encrypted value unreadable: read as a lost secret.");
            return Read.LOST;
        }
        String idTransaction = output.getIdTransactionCallEncrypt();
        Optional<String> key;
        try {
            key = new EncryptKeyVaultDataBase(dbManager).getKey(idTransaction);
        } catch (SecretUnavailableException notOpen) {
            return Read.UNAVAILABLE;
        }
        if (key.isEmpty()) {
            return Read.LOST;
        }
        output.getSymmetricEncrypt().setKeySymmetricEncrypt(key.get());
        String reassembledModel = GlobalModel.exportModel(ParameterExport.builder(output)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
        try {
            return new Read(SecretState.PRESENT, globalEncrypt.decryptData(reassembledModel));
        } catch (globalEncryptException e) {
            LogAPI.warnFor("T10", "GlobalEncryptCipher", "[T10] Decryption failed for transaction " + idTransaction + " ("
                    + e.getMessage() + "): read as a lost secret.");
            return Read.LOST;
        }
    }

    /** The blob, or null when the value does not read as one. */
    private static @Nullable encryptOutput importBlob(String storedValue) {
        try {
            return GlobalModel.importData(ParameterImport.builder(storedValue, encryptOutput.class).build());
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /**
     * Deletes the vault entry backing a stored blob (see EncryptKeyVaultDataBase — the physical
     * key/ciphertext separation this class enforces).
     */
    public static void deleteVaultEntry(DbManager dbManager, String storedValue) {
        deleteVaultKey(dbManager, vaultRefOf(storedValue));
    }

    /**
     * The vault entry a blob answers to, for a caller that has to remember it elsewhere — a blob
     * about to leave the row that held it (see AccountVerifiedService: a document read into a
     * screen takes its only copy with it, and nothing in the table would name its key any more).
     */
    public static String vaultRefOf(String storedValue) {
        // The marker names no entry: there is nothing of it in the vault to remember or delete.
        if (storedValue == null || SecretState.isMarker(storedValue)) {
            return null;
        }
        encryptOutput output = GlobalModel.importData(ParameterImport.builder(storedValue, encryptOutput.class).build());
        return (output == null) ? null : output.getIdTransactionCallEncrypt();
    }

    /**
     * The same, never throwing: null for the marker and for a value that does not read as a blob —
     * for the passes over every stored value (VaultOrphanSweep, LostSecrets).
     */
    public static @Nullable String vaultRefOrNull(@Nullable String storedValue) {
        if (storedValue == null || SecretState.isMarker(storedValue)) {
            return null;
        }
        encryptOutput output = importBlob(storedValue);
        return output == null ? null : output.getIdTransactionCallEncrypt();
    }

    /** Deletes a vault entry by the reference {@link #vaultRefOf} gave. */
    public static void deleteVaultKey(DbManager dbManager, String idTransaction) {
        if (idTransaction == null) {
            return;
        }
        new EncryptKeyVaultDataBase(dbManager).deleteKey(idTransaction);
    }
}
