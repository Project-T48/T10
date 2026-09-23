package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The rules every request applies to its session before anything reads it — whatever the request is
 * addressed to: a Vaadin tab, a protected servlet, a static file.
 */
final class SessionRules {

    private SessionRules() {
        // utility class
    }

    /**
     * Applies the rules to this session.
     *
     * @param now the request's time, epoch milliseconds
     */
    static void enforce(HttpSession session, long now) {
        if (session == null || !AppContext.isInitialized()) {
            return;
        }
        try {
            if (KillSwitch.isEngaged()) {
                closeEveryRealm(session);
            }
            RealmIdleExpiry.expireIdleRealms(session, now);
            closeBlockedRealms(session);
            SessionPolicy.apply(session, TargetUrlCache.requestedRealmConfig(session));
        } catch (IllegalStateException invalidated) {
            // Invalidated by a concurrent request (a logout in another tab): nothing left to apply.
        }
    }

    /** The kill switch is engaged. */
    static void closeEveryRealm(HttpSession session) {
        for (AppConfig realm : SecurityContext.getListRealm(session, true)) {
            SecurityContext.getHttp(session, realm, realm.getRealmId()).logout(session);
            LogAPI.warn("SessionRules", "[T10] Session fermée sur " + realm.getRealmId()
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
        }
    }

    /**
     * Closes every realm whose account an administrator has blocked, flagged so the login page says
     * why rather than "session expired" — and every realm whose account no longer exists there:
     * deleted by its owner from another session, or by an erasure.
     *
     * @return ids of the realms closed, empty when none
     */
    static Set<String> closeBlockedRealms(HttpSession session) {
        Set<String> closed = new LinkedHashSet<>();
        // Read before the database: a block landing during the check leaves an older count behind,
        // and the next request checks again.
        long blockChanges = AppContext.get().getUserBlockService().changeCount();
        for (AppConfig realm : SecurityContext.getListRealm(session, true)) {
            String realmId = realm.getRealmId();
            String idUser = SecurityContext.getHttp(session, realm, realmId).getUserId();
            if (idUser == null) {
                continue;
            }
            // Cached per account as well as per realm: a "blocked" answer kept for the minute must
            // not close the next account that logs into the same realm.
            String cacheKey = realmId + "|" + idUser;
            boolean blocked;
            boolean deleted = false;
            if (TargetUrlCache.isBlockCheckStale(session, cacheKey, blockChanges)) {
                blocked = AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId).isPresent();
                // A technical realm owns no accounts: nothing there could have been deleted.
                deleted = !blocked && !realm.isTechnicalRealm()
                        && !AppContext.get().getUserService().realmIds(idUser).contains(realmId);
                TargetUrlCache.cacheBlockStatus(session, cacheKey, blocked || deleted, blockChanges);
            } else {
                blocked = TargetUrlCache.getCachedBlockStatus(session, cacheKey);
            }
            if (blocked) {
                Auth.logout(realmId, session);
                TargetUrlCache.markAccountBlocked(session, realmId);
                LogAPI.warn("SessionRules", "[T10] Session fermée sur " + realmId
                        + " : compte bloqué par un administrateur.");
                closed.add(realmId);
            } else if (deleted) {
                Auth.logout(realmId, session);
                TargetUrlCache.markSessionExpired(session, realmId);
                LogAPI.warn("SessionRules", "[T10] Session fermée sur " + realmId
                        + " : le compte n'existe plus sur ce realm.");
                closed.add(realmId);
            }
        }
        return closed;
    }
}
