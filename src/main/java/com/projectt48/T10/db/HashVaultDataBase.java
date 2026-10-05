package com.projectt48.T10.db;

import com.projectt48.T10.records.HashParameters;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.modelUnify.api.ModelUnify;
import com.projectt48.modelUnify.enums.ExportFormat;
import com.projectt48.modelUnify.models.ParameterExport;
import com.projectt48.modelUnify.models.ParameterImport;

import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Callers (UserDataBase, KeyDataBase, DeviceTokenDataBase) never see a hashOutput or these tables
 * directly, only the opaque idHash.
 */
public class HashVaultDataBase {

    private final DbManager dbManager;

    public HashVaultDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Initial storage — idHash is expected to be freshly generated (see
     * globalEncrypt#generateHashDataModel).
     */
    public void store(hashOutput output) {
        executeUpdate(dbManager, "INSERT INTO confHashValueVault (idHash, hashData, createdAt) VALUES (?, ?, ?)",
                "Error saving the hash: " + output.idHash(),
                output.idHash(), output.hashData(), System.currentTimeMillis());
        executeUpdate(dbManager,
                "INSERT INTO confHashParameterVault (idHash, parametersJson, verifyCount) VALUES (?, ?, 0)",
                "Error saving the hash parameters: " + output.idHash(),
                output.idHash(), toParametersJson(output));
    }

    public Optional<hashOutput> load(String idHash) {
        Optional<String> hashData = querySingle(dbManager,
                "SELECT hashData FROM confHashValueVault WHERE idHash = ?",
                rs -> rs.getString("hashData"), idHash);
        if (hashData.isEmpty()) {
            return Optional.empty();
        }
        return querySingle(dbManager,
                "SELECT parametersJson FROM confHashParameterVault WHERE idHash = ?",
                rs -> rs.getString("parametersJson"), idHash)
                .map(json -> ModelUnify.importData(ParameterImport.builder(json, HashParameters.class).build()))
                .map(params -> new hashOutput(idHash, hashData.get(), params.salt(),
                        params.allParameterAlgorithm(), params.level(), params.typeHash()));
    }

    /**
     * Overwrites an existing entry's hash/params in place — same idHash, fresh hashData/salt/
     * params (see globalEncrypt#rehashData, always called with the existing idHash preserved).
     */
    public void update(hashOutput output) {
        executeUpdate(dbManager, "UPDATE confHashValueVault SET hashData = ? WHERE idHash = ?",
                "Error updating the hash: " + output.idHash(),
                output.hashData(), output.idHash());
        executeUpdate(dbManager,
                "UPDATE confHashParameterVault SET parametersJson = ? WHERE idHash = ?",
                "Error updating the hash parameters: " + output.idHash(),
                toParametersJson(output), output.idHash());
    }

    private static String toParametersJson(hashOutput output) {
        HashParameters params = new HashParameters(output.salt(), output.allParameterAlgorithm(),
                output.level(), output.typeHash());
        return ModelUnify.exportModel(ParameterExport.builder(params)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /**
     * Read-then-write, not atomic: under concurrent verifications of the SAME idHash the count
     * could be off by one, which only shifts the rehash trigger by a verification or two — not a
     * correctness concern for this bookkeeping.
     */
    public long incrementVerifyCount(String idHash) {
        long current = querySingle(dbManager, "SELECT verifyCount FROM confHashParameterVault WHERE idHash = ?",
                rs -> rs.getLong("verifyCount"), idHash).orElse(0L);
        long updated = current + 1;
        executeUpdateQuiet(dbManager, "UPDATE confHashParameterVault SET verifyCount = ? WHERE idHash = ?",
                "Error updating the verification counter: " + idHash,
                updated, idHash);
        return updated;
    }

    /**
     * Resets the verification counter to 0 — called after a periodic rehash (see
     * PasswordHasher#verify) so verifyCount always reads as "verifications since the last rehash,"
     * not a lifetime total.
     */
    public void resetVerifyCount(String idHash) {
        executeUpdateQuiet(dbManager, "UPDATE confHashParameterVault SET verifyCount = 0 WHERE idHash = ?",
                "Error resetting the verification counter: " + idHash,
                idHash);
    }

    /** Deletes a hash. */
    public void delete(String idHash) {
        if (idHash == null || idHash.isBlank()) {
            return;
        }
        executeUpdate(dbManager, "DELETE FROM confHashValueVault WHERE idHash = ?",
                "Error deleting the hash: " + idHash, idHash);
        executeUpdate(dbManager, "DELETE FROM confHashParameterVault WHERE idHash = ?",
                "Error deleting the hash parameters: " + idHash, idHash);
    }
}
