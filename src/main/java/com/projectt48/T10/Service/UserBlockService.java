package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.db.UserBlockDataBase;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Admin-issued user blocking. Checked before the credential on every login path (the password, the
 * second factor, an API token — see Auth and Tokens), and after it where there is no guessable secret
 * (a passkey, an identity provider), always before a session is granted.
 */
public class UserBlockService {

    private final UserBlockDataBase repository;
    private final AtomicLong changes = new AtomicLong();

    public UserBlockService(AccountDbManager dbManager) {
        this.repository = new UserBlockDataBase(dbManager);
    }

    /**
     * Moves each time a block is set, lifted or erased through this service, and each time an account
     * is deleted (accountRemoved). SessionRules keeps its answer for a minute, but reads it again once
     * this has moved: a block, or a deletion, reaches an open session at its next request. Counts this
     * JVM's changes only — one written by another node on the same database still waits for the minute.
     */
    public long changeCount() {
        return changes.get();
    }

    /**
     * The effective block for (idUser, idRealm), if any — a global (idRealm-null) block takes
     * priority over a realm-specific one when both exist (see UserBlockDataBase#findActive's
     * ordering).
     */
    public Optional<AccountBlock> getActiveBlock(String idUser, String idRealm) {
        return repository.findActive(idUser, idRealm, System.currentTimeMillis()).stream().findFirst()
                .map(row -> new AccountBlock(row.idRealm(), row.idUserOrderBlock(), row.timestampStart(), row.timestampEnd()));
    }

    /**
     * @param idRealmOrNull   null = block on every realm; a realmId = block on that realm only
     * @param durationMillis  -1 = permanent, otherwise added to "now" for the expiry. Callers
     *                        must not pass 0 here — 0 in the admin UI means "call clearBlock()"
     *                        instead of "block for zero milliseconds."
     */
    public void setBlock(String idUser, String idRealmOrNull, String idUserOrderBlock, long durationMillis) {
        long now = System.currentTimeMillis();
        long timestampEnd = durationMillis == -1 ? -1 : now + durationMillis;
        repository.setBlock(idUser, idRealmOrNull, idUserOrderBlock, now, timestampEnd);
        changes.incrementAndGet();
    }

    public void clearBlock(String idUser, String idRealmOrNull) {
        repository.clearBlock(idUser, idRealmOrNull);
        changes.incrementAndGet();
    }

    /** For deleting an account on one realm: that realm's blocks go with it — see Rgpd#deleteRealm. */
    public void deleteForRealm(String idUser, String idRealm) {
        repository.deleteForRealm(idUser, idRealm);
        changes.incrementAndGet();
    }

    /** For GDPR global identity deletion — see Rgpd#deleteAllReamlAndUser. */
    public void deleteAll(String idUser) {
        repository.deleteAll(idUser);
        changes.incrementAndGet();
    }

    /**
     * An account was deleted: open sessions check at their next request that their accounts still exist
     * (SessionRules), rather than when their cached answer turns a minute old.
     */
    public void accountRemoved() {
        changes.incrementAndGet();
    }
}
