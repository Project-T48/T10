package com.projectt48.T10.security;

import com.projectt48.T10.api.Auth;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.internal.ServerStart;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The rules every request applies to its session before anything reads it — whatever the request is
 * addressed to: a Vaadin tab, a protected servlet, a static file — and every REST call, on the
 * session T10-rest holds for it.
 */
public final class SessionRules {

    private SessionRules() {
        // utility class
    }

    /**
     * Applies the rules to this session.
     *
     * @param now the request's time, epoch milliseconds
     */
    public static void enforce(HttpSession session, long now) {
        if (session == null || !AppContext.isInitialized()) {
            return;
        }
        try {
            if (KillSwitch.isEngaged()) {
                closeEveryRealm(session);
            }
            closeRealmsOfEarlierStart(session);
            RealmIdleExpiry.expireIdleRealms(session, now);
            closeBlockedRealms(session);
            SessionPolicy.apply(session, TargetUrlCache.requestedRealmConfig(session));
        } catch (IllegalStateException invalidated) {
            // Invalidated by a concurrent request (a logout in another tab): nothing left to apply.
        }
    }

    /**
     * A stop of the application signs everybody out, even where the container kept their session: every realm
     * signed in to before this start is closed, one waiting for its second factor included. A realm may keep
     * its own through a short stop (RealmSettingsSupport#sessionKeptOnRestart).
     *
     * @return ids of the realms closed, empty when none
     */
    static Set<String> closeRealmsOfEarlierStart(HttpSession session) {
        Set<String> closed = new LinkedHashSet<>();
        // One request decides for the session: another tab's, at the same moment, waits for it.
        synchronized (session) {
            Duration stopped = ServerStart.stoppedFor(session);
            if (stopped == null) {
                return closed;
            }
            boolean shortStop = stopped.compareTo(ServerStart.SHORT_STOP) < 0;
            for (AppConfig realm : AppContext.get().getAllConfigs().values()) {
                String realmId = realm.getRealmId();
                if (SecurityContext.getHttp(session, realm, realmId).getStatus() == SecurityContext.AuthStatus.ANONYMOUS
                        || (shortStop && realm.isSessionKeptOnRestart())) {
                    continue;
                }
                Auth.logout(realmId, session);
                TargetUrlCache.markConnectionClosed(session, realmId, CLOSED_BY_RESTART);
                closed.add(realmId);
            }
            ServerStart.mark(session);
        }
        if (!closed.isEmpty()) {
            LogAPI.infoFor("T10", "SessionRules", "[T10] Session closed on " + String.join(", ", closed)
                    + ": opened before the application restarted.");
        }
        return closed;
    }

    /** The kill switch is engaged. */
    static void closeEveryRealm(HttpSession session) {
        for (AppConfig realm : SecurityContext.getSignedInRealms(session)) {
            SecurityContext.getHttp(session, realm, realm.getRealmId()).logout(session);
            LogAPI.warnFor("T10", "SessionRules", "[T10] Session closed on " + realm.getRealmId()
                    + ": installation disabled by its operator (-D" + KillSwitch.PROPERTY + ").");
        }
    }

    /**
     * Closes every realm whose account an administrator has blocked, flagged so the login page says
     * why rather than "session expired" — every realm whose account no longer exists there: deleted
     * by its owner from another session, or by an erasure — and every realm whose connection opened
     * before its account's connections were all cut (ConnectionCutService): a password changed, an
     * emergency lock.
     *
     * @return ids of the realms closed, empty when none
     */
    static Set<String> closeBlockedRealms(HttpSession session) {
        Set<String> closed = new LinkedHashSet<>();
        // Read before the database: a block or a cut landing during the check leaves an older count
        // behind, and the next request checks again.
        long changes = AppContext.get().getUserBlockService().changeCount()
                + AppContext.get().getConnectionCutService().changeCount();
        for (AppConfig realm : SecurityContext.getSignedInRealms(session)) {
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
            long cutAt;
            if (TargetUrlCache.isBlockCheckStale(session, cacheKey, changes)) {
                blocked = AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId).isPresent();
                // A technical realm owns no accounts: nothing there could have been deleted.
                deleted = !blocked && !realm.isTechnicalRealm()
                        && !AppContext.get().getUserService().realmIds(idUser).contains(realmId);
                cutAt = (blocked || deleted || realm.isTechnicalRealm()) ? 0L
                        : AppContext.get().getConnectionCutService().cutAt(idUser, realmId);
                TargetUrlCache.cacheBlockStatus(session, cacheKey, blocked || deleted, cutAt, changes);
            } else {
                blocked = TargetUrlCache.getCachedBlockStatus(session, cacheKey);
                cutAt = TargetUrlCache.getCachedConnectionsCutAt(session, cacheKey);
            }
            if (blocked) {
                Auth.logout(realmId, session);
                TargetUrlCache.markAccountBlocked(session, realmId);
                LogAPI.warnFor("T10", "SessionRules", "[T10] Session closed on " + realmId
                        + ": account blocked by an administrator.");
                closed.add(realmId);
            } else if (deleted) {
                Auth.logout(realmId, session);
                TargetUrlCache.markSessionExpired(session, realmId);
                LogAPI.warnFor("T10", "SessionRules", "[T10] Session closed on " + realmId
                        + ": the account no longer exists on this realm.");
                closed.add(realmId);
            } else if (ConnectionRegistry.openedAt(session, realmId) < cutAt) {
                Auth.logout(realmId, session);
                TargetUrlCache.markConnectionClosed(session, realmId, CLOSED_BY_CUT);
                LogAPI.warnFor("T10", "SessionRules", "[T10] Session closed on " + realmId
                        + ": opened before all the account's connections were cut.");
                closed.add(realmId);
            } else {
                // Still open, and listed in Mon compte → Connexions: put back if this server lost
                // it.
                ConnectionRegistry.reattach(session, realmId, idUser);
            }
        }
        return closed;
    }

    /** What the login page of a connection closed by a cut says — it does not know which one. */
    static final String CLOSED_BY_CUT = "T10ConnectionClosedByHolder";

    /** What the login page says after a restart. */
    static final String CLOSED_BY_RESTART = "T10ConnectionClosedByRestart";
}
