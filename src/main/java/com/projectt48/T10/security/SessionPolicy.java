package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

import java.util.List;

/**
 * Sizes the HTTP session's idle lifetime from the realms' configured timeouts (see
 * {@link SessionTimeout} and RealmSettingsSupport#sessionTimeout).
 */
public final class SessionPolicy {

    private SessionPolicy() {
        // utility class
    }

    /**
     * Sets the session's idle timeout to the effective policy for this request.
     *
     * @param session the live HTTP session
     * @param visitedRealm the realm the session was last sent to
     */
    public static void apply(HttpSession session, AppConfig visitedRealm) {
        if (session == null) {
            return;
        }
        SessionTimeout effective = resolve(session, visitedRealm);
        int seconds = effective.getSeconds();
        // Guarded: setMaxInactiveInterval on an already-invalidated session throws, and this runs
        // before every request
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

        // Held at its arrival too: its timeout is the realm's from the login on.
        List<AppConfig> authenticated = SecurityContext.getSignedInRealms(session);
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
