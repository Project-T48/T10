package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Ends each realm of a session on its own idle timeout, counting the activity of that realm only.
 * <p>
 * <b>Why per realm.</b> The timeout is a realm setting, and one browser session can be
 * authenticated on several realms at once. The servlet container holds a single expiry for the
 * whole HttpSession, so it cannot honour several values: SessionPolicy hands it the longest, and
 * this class closes the stricter realms before that. A realm expiring leaves the others logged in.
 * <p>
 * <b>What counts as activity, and for which realm.</b> The same as for Vaadin's own idle closing: a
 * message from the browser (click, input, navigation), heartbeats excluded — a tab merely left open
 * must not keep a realm alive. It counts for the realm of the page the tab shows
 * (OpenTabs#activityRealmOf): the page's realm for a page reserved to one, and for a public page of a
 * realm; the realm the session works on for a page spanning realms (Mon compte, the administration
 * panels). A call to a protected servlet counts for the servlet's realm, a login for the realm logged
 * into. ServletSecurityFilter records the messages and the servlet calls
 * (VaadinProtocol#isVisitorActivity), SecurityContext the logins.
 * <p>
 * The activity used to be one value for the whole session: working on Beta kept a stricter Alpha
 * open, however long Alpha had been left alone.
 * <p>
 * <b>When it is checked.</b> At the start of every request, before the request is processed, by
 * ServletSecurityFilter (SessionRules) — Vaadin traffic and servlets alike.
 * Nothing runs between requests, and nothing needs to: an expired realm is closed before anything
 * can use it. What the visitor sees — the login page — comes with their next action in the tab.
 */
public final class RealmIdleExpiry {

    /** Prefix of each realm's last activity attribute, epoch milliseconds (Long) — see {@link #activityAttribute}. */
    private static final String ATTR_LAST_ACTIVITY_PREFIX = "T10_LAST_ACTIVITY|";

    private RealmIdleExpiry() {
        // utility class
    }

    /** The session attribute holding this realm's last activity. */
    static String activityAttribute(String realmId) {
        return ATTR_LAST_ACTIVITY_PREFIX + realmId;
    }

    /**
     * Records activity on this realm at {@code timestamp}. Never moves backwards: concurrent requests
     * can report out of order, and only the latest activity counts.
     */
    public static void recordActivity(HttpSession session, String realmId, long timestamp) {
        if (session == null || realmId == null) {
            return;
        }
        try {
            synchronized (session) {
                if (timestamp > lastActivity(session, realmId)) {
                    session.setAttribute(activityAttribute(realmId), timestamp);
                }
            }
        } catch (IllegalStateException ignored) {
            // Session already invalidated: no realm left to keep alive.
        }
    }

    /**
     * Logs out every realm of this session whose own timeout has elapsed since its own last activity,
     * and flags each one so its login page tells the visitor the session expired.
     * <p>
     * A realm still waiting for its second factor is closed too: a password entered and left there
     * must not stay usable beyond the realm's timeout.
     *
     * @return ids of the realms closed, empty when none
     */
    public static Set<String> expireIdleRealms(HttpSession session, long now) {
        if (session == null || !AppContext.isInitialized()) {
            return Set.of();
        }
        Map<String, AppConfig> allConfigs = AppContext.get().getAllConfigs();
        if (allConfigs == null || allConfigs.isEmpty()) {
            return Set.of();
        }
        try {
            synchronized (session) {
                Map<String, SecurityContext> open = new LinkedHashMap<>();
                Map<String, SessionTimeout> timeouts = new LinkedHashMap<>();
                Map<String, Long> lastActivities = new LinkedHashMap<>();
                for (Map.Entry<String, AppConfig> entry : allConfigs.entrySet()) {
                    SecurityContext context = SecurityContext.getHttp(session, entry.getValue(), entry.getKey());
                    if (context.getStatus() == SecurityContext.AuthStatus.ANONYMOUS) {
                        continue;
                    }
                    String realmId = context.getRealmId();
                    long lastActivity = lastActivity(session, realmId);
                    if (lastActivity == 0L) {
                        // Nothing recorded for this realm. Every login records activity, so a realm open
                        // without any predates this rule: start counting now rather than guess.
                        session.setAttribute(activityAttribute(realmId), now);
                        continue;
                    }
                    open.put(realmId, context);
                    timeouts.put(realmId, entry.getValue().getSessionTimeout());
                    lastActivities.put(realmId, lastActivity);
                }

                Set<String> idle = idleRealms(timeouts, lastActivities, now);
                for (String realmId : idle) {
                    open.get(realmId).logout(session);
                    session.removeAttribute(activityAttribute(realmId));
                    TargetUrlCache.markSessionExpired(session, realmId);
                    LogAPI.info("RealmIdleExpiry", "[T10] Session fermée sur " + realmId + " après "
                            + timeouts.get(realmId).getMinutes() + " minute(s) d'inactivité sur ce realm.");
                }
                return idle;
            }
        } catch (IllegalStateException invalidated) {
            // Session invalidated meanwhile (logout in another tab): nothing left to expire.
            return Set.of();
        }
    }

    /**
     * The realms whose timeout has elapsed since their own last activity. Reaching the timeout is
     * enough — the same boundary as Vaadin's own idle closing. A realm with no activity given is not
     * judged.
     */
    static Set<String> idleRealms(Map<String, SessionTimeout> timeouts, Map<String, Long> lastActivities, long now) {
        Set<String> idle = new LinkedHashSet<>();
        for (Map.Entry<String, SessionTimeout> entry : timeouts.entrySet()) {
            Long lastActivity = lastActivities.get(entry.getKey());
            if (lastActivity != null && now - lastActivity >= entry.getValue().getSeconds() * 1000L) {
                idle.add(entry.getKey());
            }
        }
        return idle;
    }

    /** This realm's last activity in the session, epoch milliseconds — 0 when none is recorded. */
    static long lastActivity(HttpSession session, String realmId) {
        return (session.getAttribute(activityAttribute(realmId)) instanceof Long timestamp) ? timestamp : 0L;
    }
}
