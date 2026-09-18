package com.projectt48.T10.db;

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
 * Device-recognition token store, mirroring KeyDataBase's hash-then-verify-app-side pattern
 * (hashes can't be compared in SQL). One row per remembered device — several rows may exist per
 * (idUser, idRealm), one per device that has ever completed a login on this account.
 * <p>
 * A row's hash lives in the vault (HashVaultDataBase) and is reachable only through the row: every
 * deletion here takes the hash with it.
 */
public class DeviceTokenDataBase {

    /**
     * Ceiling on concurrent verifications, so a burst cannot take the whole connection pool: each
     * one holds a connection while it runs. Mirrors KeyDataBase#MAX_PARALLEL_VERIFICATIONS and
     * Service.Key#MAX_PARALLEL_HASHES.
     */
    private static final int MAX_PARALLEL_VERIFICATIONS = 8;

    private final AccountDbManager dbManager;

    public DeviceTokenDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    private record TokenCandidate(long id, String tokenHash) {
    }

    /**
     * Verifies presentedToken against every stored candidate for (idUser, idRealm), returning
     * the matched row's internal id if any — read-only, does not delete/rotate. tokenHash stores
     * an idHash (see PasswordHasher/HashVaultDataBase), verified via the vault.
     */
    public Optional<Long> findMatchingId(String idUser, String idRealm, String presentedToken) {
        return firstMatch(rows(idUser, idRealm), presentedToken);
    }

    /** Every token row of (idUser, idRealm), newest first. */
    private List<TokenCandidate> rows(String idUser, String idRealm) {
        String sql = "SELECT id, tokenHash FROM userDeviceToken WHERE idUser = ? AND idRealm = ? ORDER BY createdAt DESC, id DESC";
        return queryList(dbManager, sql,
                rs -> new TokenCandidate(rs.getLong("id"), rs.getString("tokenHash")),
                idUser, idRealm);
    }

    /**
     * The matching row, checked in parallel — same discipline as KeyDataBase#firstMatch, for the
     * same reason: each verification is a PBKDF2 derivation, so a serial scan costs
     * candidates × one derivation, and this one sits on the login path (see Auth#login and
     * Auth#verifyOtp, which both call it before anything else happens).
     * <p>
     * The scan runs to completion for every candidate on a MISS, and a miss is not rare: tokens
     * rotate on each successful login, so a second browser or a tab left open presents a stale
     * token and pays the full width. That is the case worth making parallel.
     * <p>
     * PBKDF2 is CPU-bound, so the pool is platform threads sized to the processors — virtual
     * threads buy nothing here — capped at {@link #MAX_PARALLEL_VERIFICATIONS} so a burst cannot
     * exhaust the connection pool underneath (each verification reads the vault, and rehashes it
     * one time in fifteen).
     * <p>
     * Result order comes from the candidate list, never from whichever thread finished first, so
     * the row returned does not depend on scheduling. Nothing is cancelled once running: PBKDF2
     * has no interruption point, so a cancel would only leak the thread.
     * <p>
     * Cost accepted knowingly: where the serial version stopped at the first match, this one
     * always spends all the derivations. Wall-clock is what a login waits on, and that improves;
     * total CPU per login rises. It stays modest because the candidate list is capped
     * (DeviceTokenService#MAX_DEVICES).
     */
    private Optional<Long> firstMatch(List<TokenCandidate> candidates, String presentedToken) {
        if (candidates.isEmpty()) {
            // Still one derivation: an account with no token must not answer faster than one with
            // some — the difference told who had remembered devices.
            PasswordHasher.verifyDummy(presentedToken);
            return Optional.empty();
        }
        int parallelism = Math.min(Math.max(Runtime.getRuntime().availableProcessors(), 1), MAX_PARALLEL_VERIFICATIONS);
        if (candidates.size() == 1 || parallelism == 1) {
            for (TokenCandidate candidate : candidates) {
                if (PasswordHasher.verify(dbManager, presentedToken, candidate.tokenHash())) {
                    return Optional.of(candidate.id());
                }
            }
            return Optional.empty();
        }

        try (ExecutorService pool = Executors.newFixedThreadPool(parallelism)) {
            List<Future<Boolean>> matches = new ArrayList<>(candidates.size());
            for (TokenCandidate candidate : candidates) {
                matches.add(pool.submit(() -> PasswordHasher.verify(dbManager, presentedToken, candidate.tokenHash())));
            }
            for (int i = 0; i < matches.size(); i++) {
                try {
                    if (Boolean.TRUE.equals(matches.get(i).get())) {
                        return Optional.of(candidates.get(i).id());
                    }
                } catch (ExecutionException e) {
                    // Reporting a blown-up candidate as "no match" would silently downgrade a
                    // recognised device to an unrecognised one — the visitor keeps their account,
                    // but loses the relaxed rate limit with no trace of why.
                    throw new IllegalStateException("[T10] Échec de la vérification d'un jeton d'appareil", e.getCause());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Optional.empty();
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Inserts a new device token row. rawToken is hashed here (never stored/logged in the
     * clear) — caller (DeviceTokenService) is responsible for handing rawToken back to the
     * browser exactly once and never persisting it itself.
     */
    public void insert(String idUser, String idRealm, String rawToken, enumLevel level, enumTypeHash typeHash) {
        String sql = "INSERT INTO userDeviceToken (idUser, idRealm, tokenHash, createdAt, lastUsedAt) VALUES (?, ?, ?, ?, ?)";
        String tokenIdHash = PasswordHasher.hash(dbManager, rawToken, level, typeHash);
        long now = System.currentTimeMillis();
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement du device token pour l'idUser : " + idUser,
                idUser, idRealm, tokenIdHash, now, now);
    }

    public void delete(String idUser, String idRealm, long id) {
        String sql = "SELECT id, tokenHash FROM userDeviceToken WHERE idUser = ? AND idRealm = ? AND id = ?";
        querySingle(dbManager, sql, rs -> new TokenCandidate(rs.getLong("id"), rs.getString("tokenHash")),
                idUser, idRealm, id)
                .ifPresent(row -> deleteRow(idUser, idRealm, row));
    }

    /**
     * Keeps the {@code keep} newest tokens of (idUser, idRealm) and deletes the others, hashes
     * included — see DeviceTokenService#MAX_DEVICES.
     */
    public void keepNewest(String idUser, String idRealm, int keep) {
        List<TokenCandidate> rows = rows(idUser, idRealm);
        for (TokenCandidate stale : rows.subList(Math.min(Math.max(keep, 0), rows.size()), rows.size())) {
            deleteRow(idUser, idRealm, stale);
        }
    }

    /** For GDPR account/realm deletion — see Rgpd#deleteRealm. The hashes go with the rows. */
    public void deleteAll(String idUser, String idRealm) {
        for (TokenCandidate row : rows(idUser, idRealm)) {
            deleteRow(idUser, idRealm, row);
        }
        // Whatever the listing above could not see (a row inserted meanwhile) still goes.
        String sql = "DELETE FROM userDeviceToken WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la suppression des device tokens pour l'idUser : " + idUser,
                idUser, idRealm);
    }

    /**
     * One row, then its hash. Deleting the row alone left the hash in the vault for good — nothing
     * else leads to it.
     */
    private void deleteRow(String idUser, String idRealm, TokenCandidate row) {
        executeUpdate(dbManager, "DELETE FROM userDeviceToken WHERE idUser = ? AND idRealm = ? AND id = ?",
                "Erreur lors de la suppression du device token : " + row.id(), idUser, idRealm, row.id());
        new HashVaultDataBase(dbManager).delete(row.tokenHash());
    }
}
