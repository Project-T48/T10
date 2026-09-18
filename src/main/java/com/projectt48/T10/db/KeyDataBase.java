package com.projectt48.T10.db;

import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.IdUtil;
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

/**
 * Rescue keys. A key's hash lives in the vault (HashVaultDataBase) and is reachable only through its
 * row: every deletion here takes the hash with it.
 */
public class KeyDataBase {

    /**
     * Upper bound on concurrent rescue-key comparisons. Bounded by the connection pool rather
     * than the CPU: {@link PasswordHasher#verify} reads the hash vault, so each task holds a
     * connection while it runs. Mirrors Service.Key#MAX_PARALLEL_HASHES.
     */
    private static final int MAX_PARALLEL_VERIFICATIONS = 8;

    private final AccountDbManager dbManager;

    public KeyDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public int countKeysByUser(String idUser, String idRealm) {
        String countSQL = "SELECT COUNT(*) AS count FROM userKey WHERE idUser = ? AND idRealm = ?";
        return querySingle(dbManager, countSQL, rs -> rs.getInt("count"), idUser, idRealm).orElse(0);
    }

    /**
     * Inserts a new backup key. Uses executeUpdate, not executeUpdateQuiet: the caller
     * (Service.Key#setKeys) appends the plaintext value to the list returned to the user
     * without checking a return value, so a silent failure would report success for a key
     * never persisted. valueKey stores an idHash (see PasswordHasher/HashVaultDataBase).
     */
    public void generateKey(String idUser, String idRealm, String valueKey, enumLevel level, enumTypeHash typeHash) {
        String insertSQL = "INSERT INTO userKey (idUser, idRealm, idKey, valueKey) VALUES (?, ?, ?, ?)";
        String valueKeyIdHash = PasswordHasher.hash(dbManager, valueKey, level, typeHash);
        executeUpdate(dbManager, insertSQL, "Erreur lors de la génération d'une clé de secours pour l'idUser : " + idUser,
                idUser, idRealm, IdUtil.generate(Length.idShort), valueKeyIdHash);
    }

    private record KeyCandidate(String idKey, String valueKey) {
    }

    /**
     * Verifies a backup key against those stored for (idUser, idRealm). Keys are hashed, so
     * comparison can't be done in SQL: candidates are fetched and each verified app-side via the
     * hash vault (see PasswordHasher/HashVaultDataBase — level/typeHash no longer travel with
     * the row, they're resolved from the vault by idHash).
     */
    public String verifyKeyByUser(String idUser, String idRealm, String valueKey) {
        String selectSQL = "SELECT idKey, valueKey FROM userKey WHERE idUser = ? AND idRealm = ?";
        List<KeyCandidate> candidates = queryList(dbManager, selectSQL,
                rs -> new KeyCandidate(rs.getString("idKey"), rs.getString("valueKey")),
                idUser, idRealm);

        return firstMatch(candidates, valueKey);
    }

    /**
     * Tries the submitted value against every stored key, several at a time.
     * <p>
     * A rescue key is stored hashed, so there is nothing SQL can match on: the only way to find
     * the right row is to run the hash comparison against each candidate. That is one PBKDF2
     * derivation per stored key — fifteen of them, in a row, for a user who mistyped, and about
     * eight on average for one who did not. On a machine where a derivation costs a couple of
     * seconds, entering a rescue key meant waiting tens of seconds.
     * <p>
     * Running the candidates together brings the wall clock down to roughly one derivation: the
     * work is unchanged, the cores are simply used. Same reasoning, and same bound, as
     * Service.Key#generateInParallel — {@link PasswordHasher#verify} also reads the hash vault, so
     * each task holds a connection.
     * <p>
     * Every candidate is evaluated even once one matches: cancelling would not stop a derivation
     * already running (it has no interruption point), and the order of the result is taken from
     * the candidate list rather than from whichever thread finished first, so the answer does not
     * depend on scheduling.
     */
    private String firstMatch(List<KeyCandidate> candidates, String valueKey) {
        if (candidates.isEmpty()) {
            // Still one derivation. RescuePartOne gives an unknown address a made-up idUser precisely so
            // that it behaves like a real account — and the real account then spent a hash where the
            // made-up one answered at once, which told who had an account.
            PasswordHasher.verifyDummy(valueKey);
            return null;
        }
        int parallelism = Math.min(Math.max(Runtime.getRuntime().availableProcessors(), 1), MAX_PARALLEL_VERIFICATIONS);
        if (candidates.size() == 1 || parallelism == 1) {
            for (KeyCandidate candidate : candidates) {
                if (PasswordHasher.verify(dbManager, valueKey, candidate.valueKey())) {
                    return candidate.idKey();
                }
            }
            return null;
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(parallelism)) {
            List<Future<Boolean>> matches = new ArrayList<>(candidates.size());
            for (KeyCandidate candidate : candidates) {
                matches.add(pool.submit(() -> PasswordHasher.verify(dbManager, valueKey, candidate.valueKey())));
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
        hash.ifPresent(new HashVaultDataBase(dbManager)::delete);
    }

    /**
     * Deletes every key of (idUser, idRealm) — a regeneration, or the account's deletion — and their
     * hashes. The rows first: a hash deleted before a row that then stayed would turn a key its owner
     * still holds into one that no longer works.
     */
    public void deleteAllKey(String idUser, String idRealm) {
        String selectSQL = "SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ?";
        List<String> hashes = queryList(dbManager, selectSQL, rs -> rs.getString("valueKey"), idUser, idRealm);
        String deleteSQL = "DELETE FROM userKey WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, deleteSQL, "Erreur lors de la suppression des clés de secours pour l'idUser : " + idUser,
                idUser, idRealm);
        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        hashes.forEach(vault::delete);
    }
}
