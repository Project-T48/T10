package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.functions.PeriodicTask;
import com.projectt48.logFacility.LogAPI;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/**
 * Removes from the coffre the entries no other database names any more (T10Databases
 * #VAULT_REFERENCES): what a write failing between its two databases leaves behind — the coffre is
 * written first and emptied last, so a failure only ever leaves an orphan there, never a row naming
 * an entry that is gone.
 * <p>
 * An entry is removed only when it is older than {@link #GRACE_MS} and was already found with no
 * reference at the previous pass: one written a moment ago, or a reference moving from a request to
 * the account it becomes between two reads, is never mistaken for an orphan.
 */
public final class VaultOrphanSweep {

    /** Below this age, an entry may be the first half of a write still under way. */
    static final long GRACE_MS = TimeUnit.HOURS.toMillis(1);
    private static final long INTERVAL_MINUTES = 60;

    /** What the previous pass found unreferenced: removed if this one finds them so again. */
    private Set<String> suspectHashes = Set.of();
    private Set<String> suspectKeys = Set.of();

    /** The entries one pass removed. */
    public record Result(int hashes, int keys, int strayParameters) {
        public int total() {
            return hashes + keys + strayParameters;
        }
    }

    /**
     * Starts the sweep once per JVM — once the host's databases are known
     * (AppLifecycleObserver#databasesKnown).
     */
    public static void start(Supplier<T10Databases> databases) {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        PeriodicTask.every("t10-vault-orphan-sweep", INTERVAL_MINUTES, INTERVAL_MINUTES, TimeUnit.MINUTES,
                () -> {
                    Result result = sweep.pass(databases.get(), System.currentTimeMillis());
                    if (result.total() > 0) {
                        LogAPI.info("VaultOrphanSweep", "[T10] Coffre : " + result.hashes() + " empreinte(s), "
                                + result.keys() + " clé(s) et " + result.strayParameters()
                                + " paramètre(s) orphelins supprimés.");
                    }
                });
    }

    /** One pass, at {@code now}. */
    synchronized Result pass(T10Databases databases, long now) {
        DbManager coffre = databases.coffre();
        // The candidates before the references: an entry created after this read is not judged.
        Set<String> oldHashes = new HashSet<>(queryList(coffre,
                "SELECT idHash FROM confHashValueVault WHERE createdAt < ?", rs -> rs.getString(1), now - GRACE_MS));
        Set<String> oldKeys = new HashSet<>(queryList(coffre,
                "SELECT idTransaction FROM confEncryptKeyVault WHERE createdAt < ?", rs -> rs.getString(1), now - GRACE_MS));

        Set<String> referencedHashes = new HashSet<>();
        Set<String> referencedKeys = new HashSet<>();
        boolean keysUncertain = false;
        for (VaultReference reference : T10Databases.VAULT_REFERENCES) {
            List<String> values = queryList(databases.get(reference.store()),
                    "SELECT " + reference.column() + " FROM " + reference.table()
                            + " WHERE " + reference.column() + " IS NOT NULL",
                    rs -> rs.getString(1));
            for (String value : values) {
                switch (reference.kind()) {
                    case HASH -> referencedHashes.add(value);
                    case KEY -> referencedKeys.add(value);
                    case ENCRYPTED -> {
                        String key = keyOf(value, reference);
                        if (key != null) {
                            referencedKeys.add(key);
                        } else {
                            keysUncertain = true;
                        }
                    }
                }
            }
        }

        oldHashes.removeAll(referencedHashes);
        oldKeys.removeAll(referencedKeys);

        HashVaultDataBase hashVault = new HashVaultDataBase(coffre);
        EncryptKeyVaultDataBase keyVault = new EncryptKeyVaultDataBase(coffre);
        int hashes = 0;
        for (String idHash : oldHashes) {
            if (suspectHashes.contains(idHash)) {
                hashVault.delete(idHash);
                hashes++;
            }
        }
        int keys = 0;
        if (keysUncertain) {
            // A value that no longer reads may still be its key's only owner: no key is judged
            // until it reads again.
            oldKeys.clear();
        }
        for (String idTransaction : oldKeys) {
            if (suspectKeys.contains(idTransaction)) {
                keyVault.deleteKey(idTransaction);
                keys++;
            }
        }
        // Parameters whose hash is gone: a deletion stopped between its two statements. Never a
        // write under way — a hash is stored before its parameters.
        int strayParameters = executeUpdate(coffre,
                "DELETE FROM confHashParameterVault WHERE idHash NOT IN (SELECT idHash FROM confHashValueVault)",
                "Erreur lors du ramassage des paramètres d'empreinte orphelins");

        suspectHashes = Set.copyOf(oldHashes);
        suspectKeys = Set.copyOf(oldKeys);
        return new Result(hashes, keys, strayParameters);
    }

    /** The key an encrypted value names — null, and said, when the value no longer reads as one. */
    private static String keyOf(String encrypted, VaultReference reference) {
        try {
            String key = GlobalEncryptCipher.vaultRefOf(encrypted);
            if (key == null) {
                throw new IllegalStateException("aucune clé nommée");
            }
            return key;
        } catch (RuntimeException unreadable) {
            LogAPI.warn("VaultOrphanSweep", "[T10] Valeur chiffrée illisible dans " + reference.table() + "."
                    + reference.column() + " : aucune clé du coffre n'est supprimée tant qu'elle ne se relit pas.");
            return null;
        }
    }
}
