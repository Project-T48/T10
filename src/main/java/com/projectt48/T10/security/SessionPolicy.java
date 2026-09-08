package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.records.AppConfig;
import jakarta.servlet.http.HttpSession;

import java.util.List;

/**
 * Applies each realm's configured idle lifetime (see {@link SessionTimeout} and
 * AppConfig#withSessionTimeout) to the actual HTTP session.
 * <p>
 * <b>The multi-realm rule: the shortest timeout wins.</b> One browser session can be
 * authenticated on several realms at once (see SecurityContext's per-realm registry), but the
 * servlet container holds a SINGLE expiry for the whole HttpSession — there is no per-realm
 * expiry to hand it. Taking the shortest of the authenticated realms' timeouts is the only
 * choice that keeps every realm's policy honoured: with any other rule, authenticating on a
 * relaxed realm would silently extend the life of a session that is also authenticated on a
 * strict one, letting the strict realm's own setting be bypassed simply by logging into a
 * second realm. The cost is that the relaxed realm expires sooner than its own setting asks —
 * an inconvenience, where the reverse would be a hole.
 * <p>
 * With no realm authenticated yet (the login screen itself), the realm being visited supplies
 * the value, so an anonymous session is bounded too.
 * <p>
 * Applied on every navigation from AccountSecurityFilter rather than once at login, for two
 * reasons: the login views renew the HTTP session right after authenticating (session-fixation
 * protection, see loginView#handleLoginResult), and {@code maxInactiveInterval} is a property of
 * the session object — not one of the attributes VaadinService#reinitializeSession carries over —
 * so a value set at login would be lost moments later. Re-applying is idempotent and also picks
 * up an admin's change from the configuration screen without needing anyone to log out.
 */
public final class SessionPolicy {

    private SessionPolicy() {
        // utility class
    }

    /**
     * Sets the session's idle timeout to the effective policy for this request.
     *
     * @param session      the live HTTP session; ignored when null
     * @param visitedRealm realm of the view being entered — used only when no realm in the
     *                     session is authenticated yet
     */
    public static void apply(HttpSession session, AppConfig visitedRealm) {
        if (session == null) {
            return;
        }
        SessionTimeout effective = resolve(session, visitedRealm);
        int seconds = effective.getSeconds();
        // Guarded: setMaxInactiveInterval on an already-invalidated session throws, and this runs
        // on every navigation — including ones racing a logout in another tab.
        try {
            if (session.getMaxInactiveInterval() != seconds) {
                session.setMaxInactiveInterval(seconds);
            }
        } catch (IllegalStateException ignored) {
            // Session already invalidated: nothing left to configure.
        }
    }

    /**
     * The timeout that applies to this session right now — shortest among the realms it is
     * authenticated on, or the visited realm's when it is authenticated on none.
     */
    public static SessionTimeout resolve(HttpSession session, AppConfig visitedRealm) {
        if (session == null || !AppContext.isInitialized()) {
            return fallback(visitedRealm);
        }

        List<AppConfig> authenticated = SecurityContext.getListRealm(session, true);
        if (authenticated.isEmpty()) {
            return fallback(visitedRealm);
        }

        SessionTimeout shortest = null;
        for (AppConfig config : authenticated) {
            SessionTimeout candidate = config.getSessionTimeout();
            if (shortest == null || candidate.getMinutes() < shortest.getMinutes()) {
                shortest = candidate;
            }
        }
        return shortest;
    }

    private static SessionTimeout fallback(AppConfig visitedRealm) {
        return (visitedRealm != null) ? visitedRealm.getSessionTimeout() : SessionTimeout.DEFAULT;
    }
}
