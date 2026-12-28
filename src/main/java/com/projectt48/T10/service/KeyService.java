package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.KeyDataBase;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.mail.SecurityAlerts;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.security.BruteForceGuard;
import jakarta.annotation.Nonnull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.locks.ReentrantLock;

public class KeyService {

    /** Upper bound on concurrent rescue-key hashes. */
    private static final int MAX_PARALLEL_HASHES = 8;

    /**
     * One regeneration at a time per account (see setKeys) — striped like BruteForceGuard's locks,
     * but apart from them, so that hashing a new set never holds up an unrelated login sharing a
     * stripe.
     */
    private static final int REGENERATION_STRIPES = 64;
    private static final ReentrantLock[] REGENERATION_LOCKS = new ReentrantLock[REGENERATION_STRIPES];

    static {
        for (int i = 0; i < REGENERATION_STRIPES; i++) {
            REGENERATION_LOCKS[i] = new ReentrantLock();
        }
    }

    private final KeyDataBase keyDataBase;

    public KeyService(DbManager dbManager, DbManager vault) {
        this.keyDataBase = new KeyDataBase(dbManager, vault);
    }

    /**
     * Tops idUser's rescue keys on this realm up to the full set — after deleting them all when
     * removeAllKey — and returns the new ones in clear, this once.
     */
    public ArrayList<String> setKeys(String idUser, String idRealm, boolean removeAllKey) {
        ArrayList<String> keys = new ArrayList<>();
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty()) return keys;

        ReentrantLock lock = lockFor(idUser, idRealm);
        boolean first;
        lock.lock();
        try {
            first = !removeAllKey && getCountKey(idUser, idRealm) == 0;
            if (removeAllKey) {
                keyDataBase.deleteAllKey(idUser, idRealm);
            }
            int countKey = getCountKey(idUser, idRealm);

            int missing = getEnumLength().getValue() - countKey;
            if (missing > 0) {
                keys.addAll(storeInParallel(idUser, idRealm, freshValues(missing)));
            }
        } finally {
            lock.unlock();
        }
        tellRenewed(idUser, idRealm, first || keys.isEmpty());
        return keys;
    }

    /**
     * The keys {@link #setKeys} would store, in clear, with nothing written: what is shown to be
     * noted before anything changes (see {@link #storeKeys}). Empty when the set is already full.
     */
    public List<String> prepareKeys(String idUser, String idRealm, boolean removeAllKey) {
        return prepareKeys(idUser, idRealm, removeAllKey, List.of());
    }

    /**
     * The same, starting from keys shown before and not noted yet: they are shown again — topped up
     * when keys were used since — unless they no longer fit (keys added since): then a new set.
     */
    public List<String> prepareKeys(String idUser, String idRealm, boolean removeAllKey, List<String> shownBefore) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty()) return List.of();
        int missing = getEnumLength().getValue() - (removeAllKey ? 0 : getCountKey(idUser, idRealm));
        if (missing <= 0) {
            return List.of();
        }
        if (shownBefore.isEmpty() || shownBefore.size() > missing) {
            return freshValues(missing);
        }
        List<String> keys = new ArrayList<>(shownBefore);
        keys.addAll(freshValues(missing - shownBefore.size()));
        return List.copyOf(keys);
    }

    /**
     * Stores keys prepared by {@link #prepareKeys} once they have been noted — after deleting the
     * whole set when removeAllKey. Refused, nothing written, when they no longer fit: keys used or
     * added since they were prepared.
     */
    public boolean storeKeys(String idUser, String idRealm, List<String> values, boolean removeAllKey) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty() || values == null) return false;
        ReentrantLock lock = lockFor(idUser, idRealm);
        lock.lock();
        try {
            boolean first = !removeAllKey && getCountKey(idUser, idRealm) == 0;
            if (removeAllKey) {
                if (values.size() != getEnumLength().getValue()) {
                    return false;
                }
                keyDataBase.deleteAllKey(idUser, idRealm);
            } else if (values.size() > getEnumLength().getValue() - getCountKey(idUser, idRealm)) {
                return false;
            }
            if (!values.isEmpty()) {
                storeInParallel(idUser, idRealm, values);
            }
            tellRenewed(idUser, idRealm, first || values.isEmpty());
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** The holder is told of keys added or replaced — not of the first ones, handed over at the first login. */
    private static void tellRenewed(String idUser, String idRealm, boolean notNews) {
        if (!notNews) {
            SecurityAlerts.tell(idRealm, idUser, MailType.RESCUE_KEYS_RENEWED);
        }
    }

    private static ReentrantLock lockFor(String idUser, String idRealm) {
        return REGENERATION_LOCKS[Math.floorMod((idRealm + ":" + idUser).hashCode(), REGENERATION_STRIPES)];
    }

    /** Key material: cheap, generated up front so that only the hashing runs in parallel. */
    private List<String> freshValues(int count) {
        List<String> values = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            values.add(RandomText.generateSecureRescueKey(getEnumLength()));
        }
        return values;
    }

    /** Hashes and stores {@code values}, several at a time. */
    private List<String> storeInParallel(String idUser, String idRealm, List<String> values) {
        int missing = values.size();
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
                    throw new IllegalStateException("[T10] Failed to generate a rescue key", e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("[T10] Rescue key generation interrupted", e);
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

    public @Nonnull Length getEnumLength() {
        return Length.idMedium;
    }

    /** Whether valueKey is one of idUser's rescue keys on this realm — consumed when removeKey. */
    public boolean verifyRescueKey(String idUser, String idRealm, String valueKey, boolean removeKey) {
        if (idUser == null || idUser.isEmpty() || idRealm == null || idRealm.isEmpty() || valueKey == null || valueKey.isEmpty())
            return false;

        String guardKey = "rescue:" + idRealm + ":" + idUser;
        try (BruteForceGuard.Guard ignored = BruteForceGuard.acquire(guardKey)) {
            BruteForceGuard.assertNotBlocked(guardKey);

            String keyByUser = keyDataBase.verifyKeyByUser(idUser, idRealm, valueKey);
            if (keyByUser != null && !keyByUser.isEmpty()) {
                if (removeKey) keyDataBase.deleteKey(idUser, idRealm, keyByUser);
                BruteForceGuard.recordSuccess(guardKey);
                return true;
            }
            BruteForceGuard.recordFailure(guardKey);
            return false;
        }
    }
}
