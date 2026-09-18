package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

import java.util.List;

/**
 * Sizes the HTTP session's idle lifetime from the realms' configured timeouts (see
 * {@link SessionTimeout} and AppConfig#withSessionTimeout).
 * <p>
 * <b>The multi-realm rule: the container keeps the longest timeout.</b> One browser session can be
 * authenticated on several realms at once (see SecurityContext's per-realm registry), but the
 * servlet container holds a SINGLE expiry for the whole HttpSession. The realms do not rely on it:
 * RealmIdleExpiry closes each one on its own timeout, before every request. The container only has
 * to keep the session as long as the most permissive authenticated realm allows — anything shorter
 * would log the visitor out of that realm because a stricter one ended, which is exactly what a
 * per-realm setting must not do.
 * <p>
 * With no realm authenticated yet (the login screen itself), the realm being visited supplies
 * the value, so an anonymous session is bounded too.
 * <p>
 * Applied before every request by SessionRules rather than once at login: the container's timeout
 * then follows the realms currently open, and picks up an admin's change from the configuration
 * screen without anyone having to log out. Re-applying is idempotent.
 */
public final class SessionPolicy {

    private SessionPolicy() {
        // utility class
    }

    /**
     * Sets the session's idle timeout to the effective policy for this request.
     *
     * @param session      the live HTTP session; ignored when null
     * @param visitedRealm the realm the session was last sent to — used only when no realm in the
     *                     session is authenticated yet
     */
    public static void apply(HttpSession session, AppConfig visitedRealm) {
        if (session == null) {
            return;
        }
        SessionTimeout effective = resolve(session, visitedRealm);
        int seconds = effective.getSeconds();
        // Guarded: setMaxInactiveInterval on an already-invalidated session throws, and this runs
        // before every request — including ones racing a logout in another tab.
        try {
            if (session.getMaxInactiveInterval() != seconds) {
                session.setMaxInactiveInterval(seconds);
            }
        } catch (IllegalStateException ignored) {
            // Session already invalidated: nothing left to configure.
        }
    }

    /**
     * The timeout the container should hold for this session right now — longest among the realms
     * it is authenticated on, or the visited realm's when it is authenticated on none.
     */
    public static SessionTimeout resolve(HttpSession session, AppConfig visitedRealm) {
        if (session == null || !AppContext.isInitialized()) {
            return fallback(visitedRealm);
        }

        List<AppConfig> authenticated = SecurityContext.getListRealm(session, true);
        if (authenticated.isEmpty()) {
            return fallback(visitedRealm);
        }

        SessionTimeout longest = null;
        for (AppConfig config : authenticated) {
            SessionTimeout candidate = config.getSessionTimeout();
            if (longest == null || candidate.getMinutes() > longest.getMinutes()) {
                longest = candidate;
            }
        }
        return longest;
    }

    private static SessionTimeout fallback(AppConfig visitedRealm) {
        return (visitedRealm != null) ? visitedRealm.getSessionTimeout() : SessionTimeout.DEFAULT;
    }
}
