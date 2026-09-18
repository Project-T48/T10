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
 * The rules every request applies to its session before anything reads it — whatever the request
 * is addressed to: a Vaadin tab, a protected servlet, a static file.
 * <p>
 * They used to run in the navigation guard, which is to say only when the visitor navigated: a
 * blocked account or an engaged kill switch left an open page working until its holder moved
 * elsewhere. Run by ServletSecurityFilter, they hold on every request instead, and none of them
 * depends on Vaadin.
 * <p>
 * In this order, because each one changes what the next one sees:
 * <ol>
 *   <li>the kill switch closes every realm;</li>
 *   <li>each realm idle past its own timeout is closed (RealmIdleExpiry);</li>
 *   <li>each realm whose account an administrator blocked, or whose account was deleted, is closed;</li>
 *   <li>the container is told how long to keep what is left (SessionPolicy).</li>
 * </ol>
 */
final class SessionRules {

    private SessionRules() {
        // utility class
    }

    /**
     * Applies the rules to this session. Does nothing without a session, or before T10 has realms
     * to judge against — no session can be authenticated before that.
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

    /**
     * The kill switch is engaged. Authentication is already refused to newcomers (the api façade);
     * this closes the sessions opened before the restart that engaged it, so "this build
     * authenticates nobody" holds for them too.
     */
    static void closeEveryRealm(HttpSession session) {
        for (AppConfig realm : SecurityContext.getListRealm(session, true)) {
            SecurityContext.getHttp(session, realm, realm.getRealmId()).logout(session);
            LogAPI.warn("SessionRules", "[T10] Session fermée sur " + realm.getRealmId()
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
        }
    }

    /**
     * Closes every realm whose account an administrator has blocked, flagged so the login page says
     * why rather than "session expired" — and every realm whose account no longer exists there: deleted
     * by its owner from another session, or by an erasure. That one's login page says the session
     * expired; there is no account left to tell anything to.
     * <p>
     * Checked against the database at most once a minute per realm and account
     * (TargetUrlCache#isBlockCheckStale), so a busy session does not query it on every request — and
     * again as soon as a block is set or lifted, or an account deleted, in this JVM
     * (UserBlockService#changeCount). A block therefore reaches an open session at its next request: a
     * click, or the heartbeat within a minute. Only a change written by another node on the same
     * database waits for the minute.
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
