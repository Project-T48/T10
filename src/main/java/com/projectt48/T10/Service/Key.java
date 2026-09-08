package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.KeyDataBase;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.IdUtil;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.security.BruteForceGuard;
import org.jspecify.annotations.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class Key {

    /**
     * Upper bound on concurrent rescue-key hashes. Sized against the connection pool (ten by
     * default, see AccountDbConfig#DEFAULT_POOL_MAXIMUM_SIZE) rather than the CPU alone: each task
     * holds one connection while it inserts its row, so a wider burst would starve the pool.
     */
    private static final int MAX_PARALLEL_HASHES = 8;

    private final KeyDataBase keyDataBase;

    public Key(AccountDbManager dbManager) {
        this.keyDataBase = new KeyDataBase(dbManager);
    }

    public synchronized ArrayList<String> setKeys(String idUser, String idRealm, boolean removeAllKey) {
        ArrayList<String> keys = new ArrayList<>();
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty()) return keys;

        if (removeAllKey) {
            keyDataBase.deleteAllKey(idUser, idRealm);
        }
        int countKey = getCountKey(idUser, idRealm);

        int missing = getEnumLength().getValue() - countKey;
        if (missing > 0) {
            keys.addAll(generateInParallel(idUser, idRealm, missing));
        }
        return keys;
    }

    /**
     * Hashes and stores {@code missing} fresh rescue keys, several at a time.
     * <p>
     * Each key costs one PBKDF2 derivation at {@code enumLevel.high} — around a second. Fifteen of
     * them in a row is what made registering a realm take fifteen to twenty seconds, the admin
     * bootstrap being one password hash plus this whole set.
     * <p>
     * <b>Platform threads, not virtual ones.</b> Virtual threads pay off when work blocks on I/O
     * and the carrier can be handed to somebody else; PBKDF2 blocks on nothing, it burns a core
     * from start to finish. Sixteen derivations on sixteen virtual threads take exactly as long as
     * sixteen in a row. What actually shortens the wall clock is using the cores there are, which
     * is what a pool sized to {@code availableProcessors} does.
     * <p>
     * Capped at {@link #MAX_PARALLEL_HASHES} so the burst cannot exhaust the connection pool
     * (ten connections by default): each task takes one to insert its row.
     */
    private List<String> generateInParallel(String idUser, String idRealm, int missing) {
        // Key material is generated up front: it is cheap, and it keeps the parallel section to
        // the one thing that is actually slow.
        List<String> values = new ArrayList<>(missing);
        for (int i = 0; i < missing; i++) {
            values.add(IdUtil.generateSecureRescueKey(getEnumLength()));
        }

        int parallelism = Math.min(Math.max(Runtime.getRuntime().availableProcessors(), 1), MAX_PARALLEL_HASHES);
        if (parallelism == 1 || missing == 1) {
            values.forEach(value -> keyDataBase.generateKey(idUser, idRealm, value,
                    PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH));
            return values;
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(parallelism)) {
            List<Future<?>> pending = new ArrayList<>(missing);
            for (String value : values) {
                pending.add(pool.submit(() -> keyDataBase.generateKey(idUser, idRealm, value,
                        PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH)));
            }
            for (Future<?> task : pending) {
                try {
                    task.get();
                } catch (ExecutionException e) {
                    // One key that failed to store must not leave the caller believing it holds a
                    // usable set: a rescue key the user was shown but that was never persisted is
                    // worse than a failed regeneration.
                    throw new IllegalStateException("[T10] Échec de la génération d'une clé de secours", e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("[T10] Génération des clés de secours interrompue", e);
                }
            }
        }
        return values;
    }

    public void deleteAllKeys(String idUser, String idRealm) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty()) return;
        keyDataBase.deleteAllKey(idUser, idRealm);
    }

    public int getCountKey(String idUser, String idRealm) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty()) return 0;
        return keyDataBase.countKeysByUser(idUser, idRealm);
    }

    public @NonNull Length getEnumLength() {
        return Length.idMedium;
    }

    public synchronized boolean verifyRescueKey(String idUser, String idRealm, String valueKey, boolean removeKey) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty() || valueKey == null || valueKey.isEmpty())
            return false;

        String guardKey = "rescue:" + idRealm + ":" + idUser;
        BruteForceGuard.assertNotBlocked(guardKey);

        String keyByUser = keyDataBase.verifyKeyByUser(idUser, idRealm, valueKey);
        if (keyByUser != null && !keyByUser.isEmpty()) {
            if (removeKey) keyDataBase.deleteKey(idUser, idRealm, keyByUser);
            BruteForceGuard.recordSuccess(guardKey);
            return true;
        } else {
            BruteForceGuard.recordFailure(guardKey);
            return false;
        }
    }
}