package com.projectt48.T10.db;

import com.projectt48.T10.records.HashParameters;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;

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
        return loadForVerify(idHash).map(Loaded::hash);
    }

    /** A hash with the verifications counted since its last rehash. */
    public record Loaded(hashOutput hash, long verifyCount) {
    }

    /** The hash, its parameters and its count, in one query — empty when either half is missing. */
    public Optional<Loaded> loadForVerify(String idHash) {
        return querySingle(dbManager,
                "SELECT v.hashData, p.parametersJson, p.verifyCount FROM confHashValueVault v "
                        + "JOIN confHashParameterVault p ON p.idHash = v.idHash WHERE v.idHash = ?",
                rs -> {
                    HashParameters params = GlobalModel.importData(
                            ParameterImport.builder(rs.getString("parametersJson"), HashParameters.class).build());
                    if (params == null) {
                        return null;
                    }
                    return new Loaded(new hashOutput(idHash, rs.getString("hashData"), params.salt(),
                            params.allParameterAlgorithm(), params.level(), params.typeHash()), rs.getLong("verifyCount"));
                }, idHash);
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
        return GlobalModel.exportModel(ParameterExport.builder(params)
                .format(ExportFormat.JSON)
                .includeXmlDeclaration(true)
                .build());
    }

    /**
     * Counts one more verification, in the database itself (never lost to a concurrent one).
     *
     * @param counted the count {@link #loadForVerify} read
     * @return that count plus this one — what the rehash trigger reads
     */
    public long incrementVerifyCount(String idHash, long counted) {
        executeUpdateQuiet(dbManager, "UPDATE confHashParameterVault SET verifyCount = verifyCount + 1 WHERE idHash = ?",
                "Error updating the verification counter: " + idHash, idHash);
        return counted + 1;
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
