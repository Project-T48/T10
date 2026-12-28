package com.projectt48.T10.db;

import com.projectt48.T10.internal.Length;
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
    /** How many keys an account has when it used none (KeyService#getEnumLength). */
    private static final int FULL_SET = Length.idMedium.getValue();

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public KeyDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    public int countKeysByUser(String idUser, String idRealm) {
        String countSQL = "SELECT COUNT(*) AS count FROM userKey WHERE idUser = ? AND idRealm = ?";
        return querySingle(dbManager, countSQL, rs -> rs.getInt("count"), idUser, idRealm).orElse(0);
    }

    /** Puts a key's hash in the vault, for {@link #storeKeys} — an orphan there (VaultOrphanSweep) until then. */
    public String hash(String valueKey, enumLevel level, enumTypeHash typeHash) {
        return PasswordHasher.hash(vault, valueKey, level, typeHash);
    }

    /**
     * Gives the account these keys, in one transaction — and takes those it had when {@code replacing}: it is
     * never seen, nor left, between the two.
     */
    public void storeKeys(String idUser, String idRealm, List<String> hashes, boolean replacing) {
        List<String> replaced = inTransaction(dbManager, () -> {
            List<String> before = replacing ? removeRows(idUser, idRealm) : List.of();
            for (String hash : hashes) {
                executeUpdate(dbManager, "INSERT INTO userKey (idUser, idRealm, idKey, valueKey) VALUES (?, ?, ?, ?)",
                        "Error generating a rescue key for idUser: " + idUser,
                        idUser, idRealm, RandomText.generate(Length.idShort), hash);
            }
            return before;
        });
        deleteHashes(replaced);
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

    /**
     * Tries the submitted value against every stored key, several at a time — as many derivations for an
     * account without keys, or for none at all, as for a full set: the time taken tells neither.
     */
    private String firstMatch(List<KeyCandidate> candidates, String valueKey) {
        int derivations = Math.max(FULL_SET, candidates.size());
        int parallelism = Math.min(Math.max(Runtime.getRuntime().availableProcessors(), 1), MAX_PARALLEL_VERIFICATIONS);
        // Closed once every one of them is done, whichever matched.
        try (ExecutorService pool = Executors.newFixedThreadPool(parallelism)) {
            List<Future<Boolean>> matches = new ArrayList<>(candidates.size());
            for (KeyCandidate candidate : candidates) {
                matches.add(pool.submit(() -> PasswordHasher.verify(vault, valueKey, candidate.valueKey())));
            }
            for (int missing = candidates.size(); missing < derivations; missing++) {
                pool.submit(() -> PasswordHasher.verifyDummy(valueKey));
            }
            for (int i = 0; i < matches.size(); i++) {
                try {
                    if (Boolean.TRUE.equals(matches.get(i).get())) {
                        return candidates.get(i).idKey();
                    }
                } catch (ExecutionException e) {
                    // One candidate that blew up must not be reported as "no match": that would
                    // silently reject a key the user typed correctly.
                    throw new IllegalStateException("[T10] Failed to verify a rescue key", e.getCause());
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
        executeUpdate(dbManager, deleteSQL, "Error deleting the rescue key: " + idKey,
                idUser, idRealm, idKey);
        hash.ifPresent(new HashVaultDataBase(vault)::delete);
    }

    /**
     * Deletes every key of (idUser, idRealm) — a regeneration, or the account's deletion — and
     * their hashes.
     */
    public void deleteAllKey(String idUser, String idRealm) {
        deleteHashes(removeRows(idUser, idRealm));
    }

    /** @return the hashes the rows named, to delete once they are gone for good */
    private List<String> removeRows(String idUser, String idRealm) {
        List<String> hashes = queryList(dbManager, "SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ?",
                rs -> rs.getString("valueKey"), idUser, idRealm);
        executeUpdate(dbManager, "DELETE FROM userKey WHERE idUser = ? AND idRealm = ?",
                "Error deleting the rescue keys for idUser: " + idUser, idUser, idRealm);
        return hashes;
    }

    private void deleteHashes(List<String> hashes) {
        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        hashes.forEach(hashVault::delete);
    }
}
