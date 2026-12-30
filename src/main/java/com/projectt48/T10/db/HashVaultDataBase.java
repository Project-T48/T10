package com.projectt48.T10.db;

import com.projectt48.T10.internal.Length;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.HashParameters;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.globalModel.api.GlobalModel;
import com.projectt48.globalModel.enums.ExportFormat;
import com.projectt48.globalModel.models.ParameterExport;
import com.projectt48.globalModel.models.ParameterImport;

import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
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
        inTransaction(dbManager, () -> storeBoth(output));
    }

    private void storeBoth(hashOutput output) {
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

    /** What precedes the digest of a random secret, where a derived hash is otherwise (storeDigest). */
    private static final String DIGEST = "sha256:";

    /**
     * Stores the digest of a random secret (PasswordHasher#hashToken).
     *
     * @return the idHash it is stored under
     */
    public String storeDigest(String salt, String digest) {
        String idHash = RandomText.generateSecureRescueKey(Length.idLong);
        String parameters = toJson(new HashParameters(salt, null, null, null));
        inTransaction(dbManager, () -> {
            executeUpdate(dbManager, "INSERT INTO confHashValueVault (idHash, hashData, createdAt) VALUES (?, ?, ?)",
                    "Error saving the digest: " + idHash, idHash, DIGEST + digest, System.currentTimeMillis());
            executeUpdate(dbManager,
                    "INSERT INTO confHashParameterVault (idHash, parametersJson, verifyCount) VALUES (?, ?, 0)",
                    "Error saving the digest parameters: " + idHash, idHash, parameters);
        });
        return idHash;
    }

    /**
     * A hash with the verifications counted since its last rehash — or, for a random secret, its digest.
     *
     * @param hash the derived hash, null when it is a digest
     * @param digest the digest, null when it is a derived hash
     * @param salt what the digest was made with
     */
    public record Loaded(@Nullable hashOutput hash, long verifyCount, @Nullable String digest, String salt) {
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
                    String hashData = rs.getString("hashData");
                    if (hashData != null && hashData.startsWith(DIGEST)) {
                        return new Loaded(null, 0L, hashData.substring(DIGEST.length()), params.salt());
                    }
                    return new Loaded(new hashOutput(idHash, rs.getString("hashData"), params.salt(),
                            params.allParameterAlgorithm(), params.level(), params.typeHash()), rs.getLong("verifyCount"),
                            null, params.salt());
                }, idHash);
    }

    /** The work of {@link #loadForVerify} on a random secret's digest, for one that is not there. */
    public void loadNothing() {
        loadForVerify("none");
        GlobalModel.importData(ParameterImport.builder(NOTHING, HashParameters.class).build());
    }

    private static final String NOTHING = toJson(new HashParameters("AAAAAAAAAAAAAAAAAAAAAA==", null, null, null));

    /**
     * Replaces a hash by the same value hashed anew — its two halves together, and only while it is still
     * the one {@code replaced} was read as: of two verifications rehashing at once, one alone writes, and
     * a hash is never left with the other's salt. Best effort: a failure keeps the hash as it is.
     */
    public void rehash(Loaded replaced, hashOutput output) {
        try {
            inTransaction(dbManager, () -> {
                int updated = executeUpdate(dbManager,
                        "UPDATE confHashValueVault SET hashData = ? WHERE idHash = ? AND hashData = ?",
                        "Error updating the hash: " + output.idHash(),
                        output.hashData(), output.idHash(), replaced.hash().hashData());
                if (updated == 1) {
                    executeUpdate(dbManager,
                            "UPDATE confHashParameterVault SET parametersJson = ?, verifyCount = 0 WHERE idHash = ?",
                            "Error updating the hash parameters: " + output.idHash(),
                            toParametersJson(output), output.idHash());
                }
            });
        } catch (DatabaseAccessException notRehashed) {
            LogAPI.warnFor("T10", "HashVaultDataBase", "[T10] Hash " + output.idHash() + " kept as it was: "
                    + notRehashed.getMessage());
        }
    }

    private static String toParametersJson(hashOutput output) {
        HashParameters params = new HashParameters(output.salt(), output.allParameterAlgorithm(),
                output.level(), output.typeHash());
        return toJson(params);
    }

    private static String toJson(HashParameters params) {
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

    /** Deletes a hash. */
    public void delete(String idHash) {
        if (idHash == null || idHash.isBlank()) {
            return;
        }
        inTransaction(dbManager, () -> {
            executeUpdate(dbManager, "DELETE FROM confHashValueVault WHERE idHash = ?",
                    "Error deleting the hash: " + idHash, idHash);
            executeUpdate(dbManager, "DELETE FROM confHashParameterVault WHERE idHash = ?",
                    "Error deleting the hash parameters: " + idHash, idHash);
        });
    }
}
