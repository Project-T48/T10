package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.internal.Length;
import com.projectt48.T10.functions.BrowserContext;
import com.projectt48.T10.functions.RandomText;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.service.SessionRenewalService;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The connections this server holds: one per realm an HTTP session is logged into — what the
 * account's holder sees in Mon compte → Connexions, and cuts there.
 */
public final class ConnectionRegistry {

    /** Session attribute: realm id → the stamp of the connection the session holds there. */
    private static final String ATTR_STAMPS = "T10_CONNECTION_STAMPS";

    /** What a session keeps of one of its connections. */
    record Stamp(String connectionId, String idUser, long openedAt, @Nullable String browser,
                 @Nullable String channel) implements Serializable {

        Stamp reopenedAt(long at) {
            return new Stamp(connectionId, idUser, at, browser, channel);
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
        ConnectionChannel channel = channelOf(session);
        // A channel's client describes itself: a browser step done for it (T10-rest) is not it.
        Stamp stamp = new Stamp(RandomText.generateSecureRescueKey(Length.idMedium), idUser,
                System.currentTimeMillis(), channel != null ? channel.client() : BrowserContext.current(),
                channel != null ? channel.name() : null);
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

    /**
     * The container ended this session — or the front holding it (T10-rest): its connections go with
     * it.
     */
    public static void sessionEnded(HttpSession session) {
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
        LIVE.values().removeIf(live -> isSame(live.session(), session));
    }

    /**
     * A realm this session is logged into, that this server does not list: a session restored after
     * a restart, or opened before this server listed connections — put back, under the stamp it
     * kept.
     */
    static void reattach(HttpSession session, String realmId, String idUser) {
        Stamp stamp = stamp(session, realmId);
        if (stamp == null || !stamp.idUser().equals(idUser)) {
            ConnectionChannel channel = channelOf(session);
            put(session, realmId, new Stamp(RandomText.generateSecureRescueKey(Length.idMedium), idUser, 0L,
                    channel != null ? channel.client() : null, channel != null ? channel.name() : null));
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
     * This account's connections to this realm on this server, the one {@code current} holds first,
     * then the most recently active.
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
                    lastActivity, live.stamp().browser(), isSame(live.session(), current), live.stamp().channel(),
                    renewableUntil(live.session())));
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
            if (live.realmId().equals(realmId) && live.stamp().idUser().equals(idUser) && !isSame(live.session(), keep)) {
                logout(live, messageKey);
                closed++;
            }
        }
        return closed;
    }

    /** Closes every connection of these accounts to this realm. */
    public static void closeAll(Collection<String> idUsers, String realmId, String messageKey) {
        Set<String> closed = Set.copyOf(idUsers);
        for (Live live : List.copyOf(LIVE.values())) {
            if (live.realmId().equals(realmId) && closed.contains(live.stamp().idUser())) {
                logout(live, messageKey);
            }
        }
    }

    /**
     * Closes the connection holding this renewal lineage, without revoking it: a renewal opens the
     * lineage's next session (api.SessionRenewals), or the lineage was revoked already.
     *
     * @return how many were closed
     */
    public static int closeHolding(String idUser, String realmId, String lineage, String messageKey) {
        int closed = 0;
        for (Live live : List.copyOf(LIVE.values())) {
            if (live.realmId().equals(realmId) && live.stamp().idUser().equals(idUser)
                    && lineage.equals(lineageOf(live.session()))) {
                try {
                    live.session().removeAttribute(SessionRenewalService.SESSION_ATTRIBUTE);
                } catch (IllegalStateException invalidated) {
                    // Ended meanwhile: logout() finds nothing to close either.
                }
                logout(live, messageKey);
                closed++;
            }
        }
        return closed;
    }

    /** Whether a connection this server holds carries this renewal lineage. */
    public static boolean holdsLineage(String lineage) {
        return LIVE.values().stream().anyMatch(live -> lineage.equals(lineageOf(live.session())));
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
            // Held at its arrival too: the password replaced there keeps the session that replaced it.
            return context.isSignedIn() && idUser.equals(context.getUserId()) ? session : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    private static void logout(Live live, String messageKey) {
        HttpSession session = live.session();
        try {
            AppConfig config = AppContext.get().getConfig(live.realmId());
            // Through the same door as a logout in that session: its tabs are told
            // (StaleTabReloader).
            SecurityContext.getHttp(session, config, live.realmId()).logout(session);
            TargetUrlCache.markConnectionClosed(session, live.realmId(), messageKey);
            // Cut, not ended of itself: the lineage it holds renews nothing any more.
            String lineage = lineageOf(session);
            if (lineage != null) {
                AppContext.get().getSessionRenewalService().revoke(lineage);
                session.removeAttribute(SessionRenewalService.SESSION_ATTRIBUTE);
            }
            LogAPI.warnFor("T10", "ConnectionRegistry", "[T10] Connection " + live.stamp().connectionId() + " closed on "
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
                // Set again after each change: a replicated or persisted session sees only what is
                // set.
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

    /**
     * Whether these are the same session. Not the same object: a container may give a new one at each
     * request for the session it holds (Quarkus does).
     */
    private static boolean isSame(HttpSession one, @Nullable HttpSession other) {
        if (one == other) {
            return true;
        }
        try {
            return other != null && one.getId().equals(other.getId());
        } catch (IllegalStateException invalidated) {
            return false;
        }
    }

    /** The renewal lineage this session holds (api.SessionRenewals), or null. */
    private static @Nullable String lineageOf(HttpSession session) {
        try {
            return session.getAttribute(SessionRenewalService.SESSION_ATTRIBUTE) instanceof String lineage
                    ? lineage : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }

    /** Until when the lineage this session holds may renew it — 0 when it holds none. */
    private static long renewableUntil(HttpSession session) {
        String lineage = lineageOf(session);
        if (lineage == null || !AppContext.isInitialized()) {
            return 0L;
        }
        SessionRenewalService renewals = AppContext.get().getSessionRenewalService();
        return renewals.find(lineage).map(renewals::renewableUntil).orElse(0L);
    }

    private static @Nullable ConnectionChannel channelOf(HttpSession session) {
        try {
            return (session.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel)
                    ? channel : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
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
