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
 */
public final class RealmIdleExpiry {

    /**
     * Prefix of each realm's last activity attribute, epoch milliseconds (Long) — see
     * {@link #activityAttribute}.
     */
    private static final String ATTR_LAST_ACTIVITY_PREFIX = "T10_LAST_ACTIVITY|";

    private RealmIdleExpiry() {
        // utility class
    }

    /** The session attribute holding this realm's last activity. */
    public static String activityAttribute(String realmId) {
        return ATTR_LAST_ACTIVITY_PREFIX + realmId;
    }

    /** Records activity on this realm at {@code timestamp}. */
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
     * Logs out every realm of this session whose own timeout has elapsed since its own last
     * activity, and flags each one so its login page tells the visitor the session expired.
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
                        // Nothing recorded for this realm.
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
                    LogAPI.infoFor("T10", "RealmIdleExpiry", "[T10] Session closed on " + realmId + " after "
                            + timeouts.get(realmId).getMinutes() + " minute(s) of inactivity on this realm.");
                }
                return idle;
            }
        } catch (IllegalStateException invalidated) {
            // Session invalidated meanwhile (logout in another tab): nothing left to expire.
            return Set.of();
        }
    }

    /** The realms whose timeout has elapsed since their own last activity. */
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
    public static long lastActivity(HttpSession session, String realmId) {
        return (session.getAttribute(activityAttribute(realmId)) instanceof Long timestamp) ? timestamp : 0L;
    }
}
