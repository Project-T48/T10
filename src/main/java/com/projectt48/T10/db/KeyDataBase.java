package com.projectt48.T10.db;

import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.projectt48.T10.db.JdbcSupport.*;

/** Rescue keys. */
public class KeyDataBase {

    /** Upper bound on concurrent rescue-key comparisons. */
    private static final int MAX_PARALLEL_VERIFICATIONS = 8;

    private final AccountDbManager dbManager;
    // The coffre: the hashes and encryption keys this table's rows name by opaque id
    private final AccountDbManager vault;

    public KeyDataBase(AccountDbManager dbManager, AccountDbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    public int countKeysByUser(String idUser, String idRealm) {
        String countSQL = "SELECT COUNT(*) AS count FROM userKey WHERE idUser = ? AND idRealm = ?";
        return querySingle(dbManager, countSQL, rs -> rs.getInt("count"), idUser, idRealm).orElse(0);
    }

    /** Inserts a new backup key. */
    public void generateKey(String idUser, String idRealm, String valueKey, enumLevel level, enumTypeHash typeHash) {
        String insertSQL = "INSERT INTO userKey (idUser, idRealm, idKey, valueKey) VALUES (?, ?, ?, ?)";
        String valueKeyIdHash = PasswordHasher.hash(vault, valueKey, level, typeHash);
        executeUpdate(dbManager, insertSQL, "Erreur lors de la génération d'une clé de secours pour l'idUser : " + idUser,
                idUser, idRealm, RandomText.generate(Length.idShort), valueKeyIdHash);
    }

    private record KeyCandidate(String idKey, String valueKey) {
    }

    /** Verifies a backup key against those stored for (idUser, idRealm). */
    public String verifyKeyByUser(String idUser, String idRealm, String valueKey) {
        String selectSQL = "SELECT idKey, valueKey FROM userKey WHERE idUser = ? AND idRealm = ?";
        List<KeyCandidate> candidates = queryList(dbManager, selectSQL,
                rs -> new KeyCandidate(rs.getString("idKey"), rs.getString("valueKey")),
                idUser, idRealm);

        return firstMatch(candidates, valueKey);
    }

    /** Tries the submitted value against every stored key, several at a time. */
    private String firstMatch(List<KeyCandidate> candidates, String valueKey) {
        if (candidates.isEmpty()) {
            // Still one derivation.
            PasswordHasher.verifyDummy(valueKey);
            return null;
        }
        int parallelism = Math.min(Math.max(Runtime.getRuntime().availableProcessors(), 1), MAX_PARALLEL_VERIFICATIONS);
        if (candidates.size() == 1 || parallelism == 1) {
            for (KeyCandidate candidate : candidates) {
                if (PasswordHasher.verify(vault, valueKey, candidate.valueKey())) {
                    return candidate.idKey();
                }
            }
            return null;
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(parallelism)) {
            List<Future<Boolean>> matches = new ArrayList<>(candidates.size());
            for (KeyCandidate candidate : candidates) {
                matches.add(pool.submit(() -> PasswordHasher.verify(vault, valueKey, candidate.valueKey())));
            }
            for (int i = 0; i < matches.size(); i++) {
                try {
                    if (Boolean.TRUE.equals(matches.get(i).get())) {
                        return candidates.get(i).idKey();
                    }
                } catch (ExecutionException e) {
                    // One candidate that blew up must not be reported as "no match": that would
                    // silently reject a key the user typed correctly.
                    throw new IllegalStateException("[T10] Échec de la vérification d'une clé de secours", e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
        return null;
    }

    /** Deletes one key — a key used up, typically — and its hash. */
    public void deleteKey(String idUser, String idRealm, String idKey) {
        String selectSQL = "SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ? AND idKey = ?";
        Optional<String> hash = querySingle(dbManager, selectSQL, rs -> rs.getString("valueKey"), idUser, idRealm, idKey);
        String deleteSQL = "DELETE FROM userKey WHERE idUser = ? AND idRealm = ? AND idKey = ?";
        executeUpdate(dbManager, deleteSQL, "Erreur lors de la suppression de la clé de secours : " + idKey,
                idUser, idRealm, idKey);
        hash.ifPresent(new HashVaultDataBase(vault)::delete);
    }

    /**
     * Deletes every key of (idUser, idRealm) — a regeneration, or the account's deletion — and
     * their hashes.
     */
    public void deleteAllKey(String idUser, String idRealm) {
        String selectSQL = "SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ?";
        List<String> hashes = queryList(dbManager, selectSQL, rs -> rs.getString("valueKey"), idUser, idRealm);
        String deleteSQL = "DELETE FROM userKey WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, deleteSQL, "Erreur lors de la suppression des clés de secours pour l'idUser : " + idUser,
                idUser, idRealm);
        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        hashes.forEach(hashVault::delete);
    }
}
