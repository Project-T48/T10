package com.projectt48.T10.Service;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.db.UserBlockDataBase;

import java.util.Optional;

/**
 * Admin-issued user blocking. Only relaxes/tightens login — see the four AuthResult.Success
 * call sites, each checked against getActiveBlock() before a session is granted.
 */
public class UserBlockService {

    private final UserBlockDataBase repository;

    public UserBlockService(AccountDbManager dbManager) {
        this.repository = new UserBlockDataBase(dbManager);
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
    }

    public void clearBlock(String idUser, String idRealmOrNull) {
        repository.clearBlock(idUser, idRealmOrNull);
    }

    /** For GDPR global identity deletion — see Rgpd#deleteAllReamlAndUser. */
    public void deleteAll(String idUser) {
        repository.deleteAll(idUser);
    }
}
