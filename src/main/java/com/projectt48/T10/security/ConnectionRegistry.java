package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.Length;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connections this server holds: one per realm an HTTP session is logged into — what the
 * account's holder sees in Mon compte → Connexions, and cuts there.
 * <ul>
 *   <li>Told by SecurityContext at each login and logout, and by the container when a session
 *   ends (ConnectionSessionListener).</li>
 *   <li>Each session also keeps the stamp of its connections — serializable, so a session the
 *   container restores after a restart comes back with it, and is put back in the list at its
 *   first request (SessionRules).</li>
 *   <li>This server's connections only: another server's are cut by the date of the last cut
 *   (ConnectionCutService), at their next request, not listed here.</li>
 * </ul>
 */
public final class ConnectionRegistry {

    /** Session attribute: realm id → the stamp of the connection the session holds there. */
    private static final String ATTR_STAMPS = "T10_CONNECTION_STAMPS";

    /** What a session keeps of one of its connections. */
    record Stamp(String connectionId, String idUser, long openedAt, @Nullable String browser) implements Serializable {

        Stamp reopenedAt(long at) {
            return new Stamp(connectionId, idUser, at, browser);
        }
    }

    /** A connection this server can reach: its stamp, and the session holding it. */
    private record Live(String realmId, Stamp stamp, HttpSession session) {
    }

    private static final Map<String, Live> LIVE = new ConcurrentHashMap<>();

    private ConnectionRegistry() {
        // utility class
    }

    /** A realm of this session was just logged into — by SecurityContext#login. */
    public static void opened(HttpSession session, String realmId, String idUser) {
        if (session == null || realmId == null || idUser == null) {
            return;
        }
        Stamp stamp = new Stamp(RandomText.generateSecureRescueKey(Length.idMedium), idUser,
                System.currentTimeMillis(), BrowserContext.current());
        put(session, realmId, stamp);
    }

    /** A realm of this session was logged out — by SecurityContext#logout. */
    public static void closed(HttpSession session, String realmId) {
        if (session == null || realmId == null) {
            return;
        }
        Stamp removed = null;
        try {
            synchronized (session) {
                Map<String, Stamp> stamps = stamps(session);
                if (stamps != null) {
                    removed = stamps.remove(realmId);
                    session.setAttribute(ATTR_STAMPS, stamps);
                }
            }
        } catch (IllegalStateException invalidated) {
            // Its connections go with it (sessionEnded).
        }
        if (removed != null) {
            LIVE.remove(removed.connectionId());
        }
    }

    /** The container ended this session: its connections go with it. */
    static void sessionEnded(HttpSession session) {
        if (session == null) {
            return;
        }
        try {
            Map<String, Stamp> stamps = stamps(session);
            if (stamps != null) {
                stamps.values().forEach(stamp -> LIVE.remove(stamp.connectionId()));
            }
        } catch (IllegalStateException invalidated) {
            // Read too late: the sweep below finds them all the same.
        }
        LIVE.values().removeIf(live -> live.session() == session);
    }

    /**
     * A realm this session is logged into, that this server does not list: a session restored after
     * a restart, or opened before this server listed connections — put back, under the stamp it
     * kept. One with no stamp gets one opened at 0: whatever cut happened since, it is older.
     */
    static void reattach(HttpSession session, String realmId, String idUser) {
        Stamp stamp = stamp(session, realmId);
        if (stamp == null || !stamp.idUser().equals(idUser)) {
            put(session, realmId, new Stamp(RandomText.generateSecureRescueKey(Length.idMedium), idUser, 0L, null));
        } else if (!LIVE.containsKey(stamp.connectionId())) {
            LIVE.put(stamp.connectionId(), new Live(realmId, stamp, session));
        }
    }

    /** When this session's connection to this realm opened — 0 when it has none on record. */
    static long openedAt(HttpSession session, String realmId) {
        Stamp stamp = stamp(session, realmId);
        return stamp == null ? 0L : stamp.openedAt();
    }

    /**
     * Dates this session's connection to this realm from {@code at}: the one a cut keeps (see
     * ConnectionCutService#cutAll) — a session is closed when it opened before the cut.
     */
    public static void keepThrough(HttpSession session, String realmId, long at) {
        Stamp stamp = stamp(session, realmId);
        if (stamp != null) {
            put(session, realmId, stamp.reopenedAt(at));
        }
    }

    /**
     * This account's connections to this realm on this server, the one {@code current} holds
     * first, then the most recently active.
     */
    public static List<ConnectionInfo> of(String idUser, String realmId, @Nullable HttpSession current) {
        List<ConnectionInfo> connections = new ArrayList<>();
        for (Live live : List.copyOf(LIVE.values())) {
            if (!live.realmId().equals(realmId) || !live.stamp().idUser().equals(idUser)) {
                continue;
            }
            long lastActivity;
            try {
                lastActivity = RealmIdleExpiry.lastActivity(live.session(), realmId);
            } catch (IllegalStateException invalidated) {
                // Ended without the container saying so (no listener): nothing left to list.
                LIVE.remove(live.stamp().connectionId());
                continue;
            }
            connections.add(new ConnectionInfo(live.stamp().connectionId(), live.stamp().openedAt(),
                    lastActivity, live.stamp().browser(), live.session() == current));
        }
        connections.sort(Comparator.comparing(ConnectionInfo::current).reversed()
                .thenComparing(Comparator.comparingLong(ConnectionInfo::lastActivityAt).reversed()));
        return connections;
    }

    /**
     * Closes this connection of this account at once — its open tabs reload on their login page,
     * which says why ({@code messageKey}).
     *
     * @return false when it is no longer here, or is not this account's on this realm
     */
    public static boolean close(String idUser, String realmId, String connectionId, String messageKey) {
        Live live = connectionId == null ? null : LIVE.get(connectionId);
        if (live == null || !live.realmId().equals(realmId) || !live.stamp().idUser().equals(idUser)) {
            return false;
        }
        logout(live, messageKey);
        return true;
    }

    /**
     * Closes at once every connection of this account to this realm on this server, except the one
     * {@code keep} holds.
     *
     * @return how many were closed
     */
    public static int closeAll(String idUser, String realmId, @Nullable HttpSession keep, String messageKey) {
        int closed = 0;
        for (Live live : List.copyOf(LIVE.values())) {
            if (live.realmId().equals(realmId) && live.stamp().idUser().equals(idUser) && live.session() != keep) {
                logout(live, messageKey);
                closed++;
            }
        }
        return closed;
    }

    /**
     * The session of the request this thread serves, when it holds this account on this realm — the
     * one a password change keeps — or null.
     */
    public static @Nullable HttpSession currentSessionOf(String idUser, String realmId) {
        HttpServletRequest request = CurrentHttpRequest.get();
        HttpSession session = request == null ? null : request.getSession(false);
        if (session == null || idUser == null || !AppContext.isInitialized()) {
            return null;
        }
        try {
            AppConfig config = AppContext.get().getConfig(realmId);
            SecurityContext context = SecurityContext.getHttp(session, config, realmId);
            return context.isAuthenticated() && idUser.equals(context.getUserId()) ? session : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    private static void logout(Live live, String messageKey) {
        HttpSession session = live.session();
        try {
            AppConfig config = AppContext.get().getConfig(live.realmId());
            // Through the same door as a logout in that session: its tabs are told (StaleTabReloader).
            SecurityContext.getHttp(session, config, live.realmId()).logout(session);
            TargetUrlCache.markConnectionClosed(session, live.realmId(), messageKey);
            LogAPI.warn("ConnectionRegistry", "[T10] Connexion " + live.stamp().connectionId() + " fermée sur "
                    + live.realmId() + " (" + messageKey + ").");
        } catch (IllegalStateException invalidated) {
            // Ended meanwhile: nothing left to close.
        }
        LIVE.remove(live.stamp().connectionId());
    }

    private static void put(HttpSession session, String realmId, Stamp stamp) {
        Stamp replaced;
        try {
            synchronized (session) {
                Map<String, Stamp> stamps = stamps(session);
                Map<String, Stamp> updated = (stamps == null) ? new HashMap<>() : stamps;
                replaced = updated.put(realmId, stamp);
                // Set again after each change: a replicated or persisted session sees only what is set.
                session.setAttribute(ATTR_STAMPS, updated);
            }
        } catch (IllegalStateException invalidated) {
            return;
        }
        if (replaced != null && !replaced.connectionId().equals(stamp.connectionId())) {
            LIVE.remove(replaced.connectionId());
        }
        LIVE.put(stamp.connectionId(), new Live(realmId, stamp, session));
    }

    private static @Nullable Stamp stamp(HttpSession session, String realmId) {
        try {
            Map<String, Stamp> stamps = stamps(session);
            return stamps == null ? null : stamps.get(realmId);
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static @Nullable Map<String, Stamp> stamps(HttpSession session) {
        Object value = session.getAttribute(ATTR_STAMPS);
        return (value instanceof Map<?, ?> map) ? (Map<String, Stamp>) map : null;
    }
}
