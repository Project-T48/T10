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
 * Vault for GlobalEncrypt password/secret hashes (hashOutput), split across two tables so a leak
 * of either one alone is insufficient: confHashValueVault holds only (idHash, hashData) — the
 * actual derived bytes — confHashParameterVault holds everything else needed to reproduce the
 * derivation (salt, level, typeHash, algorithm-specific params — see HashParameters, serialized
 * as JSON via ModelUnify, same discipline as GlobalEncryptCipher's blob) plus a
 * verification counter used to periodically rehash (see PasswordHasher#verify). Callers
 * (UserDataBase, KeyDataBase, DeviceTokenDataBase) never see a hashOutput or these tables
 * directly, only the opaque idHash.
 */
public class HashVaultDataBase {

    private final AccountDbManager dbManager;

    public HashVaultDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Initial storage — idHash is expected to be freshly generated (see
     * globalEncrypt#generateHashDataModel). Use update() to overwrite an existing entry in place.
     */
    public void store(hashOutput output) {
        executeUpdate(dbManager, "INSERT INTO confHashValueVault (idHash, hashData) VALUES (?, ?)",
                "Erreur lors de l'enregistrement du hash : " + output.idHash(),
                output.idHash(), output.hashData());
        executeUpdate(dbManager,
                "INSERT INTO confHashParameterVault (idHash, parametersJson, verifyCount) VALUES (?, ?, 0)",
                "Erreur lors de l'enregistrement des paramètres de hash : " + output.idHash(),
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
     * Used for periodic rehashing (see PasswordHasher#verify), never for initial storage.
     */
    public void update(hashOutput output) {
        executeUpdate(dbManager, "UPDATE confHashValueVault SET hashData = ? WHERE idHash = ?",
                "Erreur lors de la mise à jour du hash : " + output.idHash(),
                output.hashData(), output.idHash());
        executeUpdate(dbManager,
                "UPDATE confHashParameterVault SET parametersJson = ? WHERE idHash = ?",
                "Erreur lors de la mise à jour des paramètres de hash : " + output.idHash(),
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
     * Increments and returns the new verification count for idHash — used to trigger a periodic
     * rehash every N successful verifications (see PasswordHasher). Read-then-write, not atomic:
     * under concurrent verifications of the SAME idHash the count could be off by one, which only
     * shifts the rehash trigger by a verification or two — not a correctness concern for this
     * bookkeeping. Kept as a plain column rather than folded into parametersJson so an increment
     * never requires deserializing/reserializing the whole JSON blob.
     */
    public long incrementVerifyCount(String idHash) {
        long current = querySingle(dbManager, "SELECT verifyCount FROM confHashParameterVault WHERE idHash = ?",
                rs -> rs.getLong("verifyCount"), idHash).orElse(0L);
        long updated = current + 1;
        executeUpdateQuiet(dbManager, "UPDATE confHashParameterVault SET verifyCount = ? WHERE idHash = ?",
                "Erreur lors de la mise à jour du compteur de vérification : " + idHash,
                updated, idHash);
        return updated;
    }

    /**
     * Resets the verification counter to 0 — called after a periodic rehash (see
     * PasswordHasher#verify) so verifyCount always reads as "verifications since the last
     * rehash," not a lifetime total.
     */
    public void resetVerifyCount(String idHash) {
        executeUpdateQuiet(dbManager, "UPDATE confHashParameterVault SET verifyCount = 0 WHERE idHash = ?",
                "Erreur lors de la réinitialisation du compteur de vérification : " + idHash,
                idHash);
    }

    /**
     * Deletes a hash. Callers hold the only reference to it — the idHash in their own row — so they
     * call this once that row is gone: nothing else could ever find the hash again.
     */
    public void delete(String idHash) {
        if (idHash == null || idHash.isBlank()) {
            return;
        }
        executeUpdate(dbManager, "DELETE FROM confHashValueVault WHERE idHash = ?",
                "Erreur lors de la suppression du hash : " + idHash, idHash);
        executeUpdate(dbManager, "DELETE FROM confHashParameterVault WHERE idHash = ?",
                "Erreur lors de la suppression des paramètres de hash : " + idHash, idHash);
    }
}
