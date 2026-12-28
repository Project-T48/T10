package com.projectt48.T10.service;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.enums.MailType;
import com.projectt48.T10.mail.SecurityAlerts;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.db.UserBlockDataBase;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/** Admin-issued user blocking. */
public class UserBlockService {

    private final UserBlockDataBase repository;
    private final AtomicLong changes = new AtomicLong();

    public UserBlockService(DbManager dbManager) {
        this.repository = new UserBlockDataBase(dbManager);
    }

    /**
     * Moves each time a block is set, lifted or erased through this service, and each time an
     * account is deleted (accountRemoved).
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

    /** The same for several accounts, read together — those free left out. */
    public Map<String, AccountBlock> getActiveBlocks(Collection<String> idUsers, String idRealm) {
        Map<String, AccountBlock> blocks = new HashMap<>();
        repository.findActive(idUsers, idRealm, System.currentTimeMillis()).forEach((idUser, row) -> blocks.put(idUser,
                new AccountBlock(row.idRealm(), row.idUserOrderBlock(), row.timestampStart(), row.timestampEnd())));
        return blocks;
    }

    /** Every block in force on this account here: this realm's, and those of every realm. */
    public List<AccountBlock> active(String idUser, String idRealm) {
        return repository.findActive(idUser, idRealm, System.currentTimeMillis()).stream()
                .map(row -> new AccountBlock(row.idRealm(), row.idUserOrderBlock(), row.timestampStart(), row.timestampEnd()))
                .toList();
    }

    /**
     * @param idRealmOrNull null = block on every realm
     * @param durationMillis -1 = permanent, otherwise added to "now" for the expiry.
     */
    public void setBlock(String idUser, String idRealmOrNull, String idUserOrderBlock, long durationMillis) {
        long now = System.currentTimeMillis();
        long timestampEnd = durationMillis == -1 ? -1 : now + durationMillis;
        repository.setBlock(idUser, idRealmOrNull, idUserOrderBlock, now, timestampEnd);
        changes.incrementAndGet();
        // Set by the holder: the emergency lock (Connections#isEmergencyLock).
        MailType alert = idUser.equals(idUserOrderBlock) ? MailType.EMERGENCY_LOCK : MailType.ACCOUNT_BLOCKED;
        if (idRealmOrNull != null) {
            SecurityAlerts.tell(idRealmOrNull, idUser, alert);
        } else {
            SecurityAlerts.tellEverywhere(idUser, alert);
        }
    }

    public void clearBlock(String idUser, String idRealmOrNull) {
        repository.clearBlock(idUser, idRealmOrNull);
        changes.incrementAndGet();
    }

    /**
     * For deleting an account on one realm: that realm's blocks go with it — see
     * RgpdService#deleteRealm.
     */
    public void deleteForRealm(String idUser, String idRealm) {
        repository.deleteForRealm(idUser, idRealm);
        changes.incrementAndGet();
    }

    /** For GDPR global identity deletion — see RgpdService#deleteAllRealmsAndUser. */
    public void deleteAll(String idUser) {
        repository.deleteAll(idUser);
        changes.incrementAndGet();
    }

    /**
     * An account was deleted: open sessions check at their next request that their accounts still
     * exist (SessionRules), rather than when their cached answer turns a minute old.
     */
    public void accountRemoved() {
        changes.incrementAndGet();
    }
}
