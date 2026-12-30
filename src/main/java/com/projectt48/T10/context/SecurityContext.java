package com.projectt48.T10.context;

import com.projectt48.T10.internal.ConnectionChannel;
import com.projectt48.T10.internal.ServerStart;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.T10.security.RealmIdleExpiry;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** LOW-LEVEL ENGINE — migrated to HttpSession, no more VaadinSession dependency. */
public class SecurityContext implements Serializable {

    private static final long serialVersionUID = 2L;
    private static final String DEFAULT_REALM_ID = "DEFAULT_REALM";
    private static final String REGISTRY_KEY = "T10_CONNECTED_REALMS_REGISTRY";
    // Session attribute NOT prefixed by realm (unlike buildSessionKey): holds the global idUser
    // once authenticated on at least one realm in this session, so cross-realm preferences (theme,
    // language) can find the user's identity.
    private static final String SHARED_USER_KEY = "T10_SHARED_AUTHENTICATED_USER_ID";

    // Told after a realm of a session has been logged out, whatever closed it: a logout, idle
    // expiry, an admin block, the kill switch.
    private static volatile Consumer<HttpSession> realmClosedListener = closedSession -> { };

    // The mirror: told, with the realm's id, after a realm of a session has been logged into
    private static volatile BiConsumer<HttpSession, String> realmOpenedListener = (openedSession, openedRealm) -> { };

    // Not kept with a session a container writes to disk: read again from AppContext, by the realm's name.
    private final transient AppConfig config;
    private final String realmId;
    // volatile: login()/setAwaiting2Fa()/logout() mutate these under synchronized(session), but
    // isAuthenticated()/getUser()/getUserId()/getStatus() read them without re-entering that lock
    // (they take no session parameter)
    private volatile UserId user = null;
    private volatile AuthStatus status = AuthStatus.ANONYMOUS;

    private SecurityContext(AppConfig config, String realmId) {
        this.config = config;
        this.realmId = resolveRealmId(config, realmId);
    }

    /**
     * config.getRealmId() is authoritative whenever available — never the separately-passed realmId
     * argument.
     */
    private static String resolveRealmId(AppConfig config, String realmId) {
        if (config != null && config.getRealmId() != null && !config.getRealmId().isBlank()) {
            return config.getRealmId();
        }
        return (realmId != null && !realmId.isBlank()) ? realmId : DEFAULT_REALM_ID;
    }

    public static SecurityContext getSecContext(HttpSession session) {
        requireSession(session);
        AppConfig realmConfig = TargetUrlCache.displayRequestRealmConfig(session);

        if (realmConfig == null) {
            throw new IllegalStateException("[T10] Unable to determine the AppConfig for the session.");
        }

        return getHttp(session, realmConfig, realmConfig.getRealmId());
    }

    // ===== Factory — isolated per (config, realmId), one instance per realm per session =====

    public static SecurityContext getHttp(HttpSession session, AppConfig config, String realmId) {
        requireSession(session);

        String sessionAttributeKey = buildSessionKey(config, realmId);

        synchronized (session) {
            SecurityContext ctx = (SecurityContext) session.getAttribute(sessionAttributeKey);
            if (ctx == null) {
                ctx = new SecurityContext(config, realmId);
                session.setAttribute(sessionAttributeKey, ctx);
            }
            return ctx;
        }
    }

    /** Sets who is told when a realm of a session is logged out; null removes it. */
    public static void onRealmClosed(Consumer<HttpSession> listener) {
        realmClosedListener = (listener != null) ? listener : closedSession -> { };
    }

    /**
     * Sets who is told, with the realm's id, when a realm of a session is fully logged into; null
     * removes it.
     */
    public static void onRealmOpened(BiConsumer<HttpSession, String> listener) {
        realmOpenedListener = (listener != null) ? listener : (openedSession, openedRealm) -> { };
    }

    // ===== Multi-realm registry & queries =====

    public static boolean isAnyRealmAuthenticated(HttpSession session) {
        if (session == null) return false;
        return registry(session).containsValue(AuthStatus.AUTHENTICATED);
    }

    /**
     * The realms this session is signed into, the ones still held at their arrival included — what
     * the session's rules (idle expiry, blocks, cuts, the kill switch) and its timeout apply to.
     * Never a question of access: {@link #getListRealm} with {@code true} answers that.
     */
    public static List<AppConfig> getSignedInRealms(HttpSession session) {
        List<AppConfig> appConfigs = new ArrayList<>();
        if (session == null) return appConfigs;
        Map<String, AppConfig> allConfigs = AppContext.get().getAllConfigs();
        if (allConfigs != null) {
            synchronized (session) {
                for (Map.Entry<String, AppConfig> entry : allConfigs.entrySet()) {
                    if (SecurityContext.getHttp(session, entry.getValue(), entry.getKey()).isSignedIn()) {
                        appConfigs.add(entry.getValue());
                    }
                }
            }
        }
        return appConfigs;
    }

    /**
     * Logs out every realm this session is currently authenticated on — the "all realms"
     * counterpart to isAnyRealmAuthenticated.
     */
    public static void logoutAll(HttpSession session) {
        requireSession(session);
        synchronized (session) {
            Map<String, AppConfig> allConfigs = AppContext.get().getAllConfigs();

            if (allConfigs != null) {
                for (Map.Entry<String, AppConfig> entry : allConfigs.entrySet()) {
                    SecurityContext secContext = SecurityContext.getHttp(session, entry.getValue(), entry.getKey());
                    if (secContext.isSignedIn()) {
                        secContext.logout(session);
                    }
                }
            }
        }
    }

    /**
     * Global idUser known for this session, regardless of realm — set by login() on any realm,
     * cleared by logout() only once no realm in the session is authenticated anymore.
     */
    public static String getSharedUserId(HttpSession session) {
        if (session == null) return null;
        synchronized (session) {
            return (String) session.getAttribute(SHARED_USER_KEY);
        }
    }

    public static List<AppConfig> getListRealm(HttpSession session, boolean connectedUser) {
        List<AppConfig> appConfigs = new ArrayList<>();
        if (session == null) return appConfigs;

        Map<String, AppConfig> allConfigs = AppContext.get().getAllConfigs();

        if (allConfigs != null && !allConfigs.isEmpty()) {
            // Single lock for the whole loop rather than acquire/release per realm (getHttp also
            // locks on `session`, reentrant so no deadlock risk)
            synchronized (session) {
                for (Map.Entry<String, AppConfig> entry : allConfigs.entrySet()) {
                    String realmId = entry.getKey();
                    AppConfig config = entry.getValue();

                    SecurityContext secContext = SecurityContext.getHttp(session, config, realmId);
                    if (connectedUser && secContext.isAuthenticated()) {
                        appConfigs.add(config);
                    } else if (!connectedUser && !secContext.isAuthenticated()) {
                        appConfigs.add(config);
                    }
                }
            }
        }
        return appConfigs;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, AuthStatus> registry(HttpSession session) {
        synchronized (session) {
            Map<String, AuthStatus> registry = (Map<String, AuthStatus>) session.getAttribute(REGISTRY_KEY);
            if (registry == null) {
                registry = new ConcurrentHashMap<>();
                session.setAttribute(REGISTRY_KEY, registry);
            }
            return registry;
        }
    }

    private static void updateRegistry(HttpSession session, String realmId, AuthStatus status) {
        if (session != null) {
            registry(session).put(realmId, status);
        }
    }

    // ===== Login logic & thread-safe mutations =====

    private static void requireSession(HttpSession session) {
        if (session == null) {
            throw new IllegalArgumentException("[T10] HttpSession required (no implicit resolution any more since the move away from VaadinSession).");
        }
    }

    private static String buildSessionKey(AppConfig config, String realmId) {
        String canonical = resolveRealmId(config, realmId);
        return canonical + "_" + canonical;
    }

    public void login(UserId user, HttpSession session) {
        login(user, session, false);
    }

    /**
     * @param owesArrival whether the login left something to hand over or to ask first (Arrival):
     * then the realm is signed into but not usable — {@link AuthStatus#ARRIVAL_DUE}, which no door of
     * the application lets through — until {@link #completeArrival}
     */
    public void login(UserId user, HttpSession session, boolean owesArrival) {
        requireSession(session);
        closeAnotherAccount(user, session);
        synchronized (session) {
            this.user = user;
            this.status = owesArrival ? AuthStatus.ARRIVAL_DUE : AuthStatus.AUTHENTICATED;
            this.save(session);
            // Shares identity with other realms in this session (see SHARED_USER_KEY), under the
            // same lock as the rest of the mutation.
            if (user != null) {
                session.setAttribute(SHARED_USER_KEY, user.idUser());
            }
        }
        // A session that just gained rights gets a new id
        CurrentHttpRequest.renewSessionId(session);
        if (user != null) {
            // Listed in Mon compte → Connexions, where its holder may cut it.
            ConnectionRegistry.opened(session, realmId, user.idUser());
            // Said here, once, whichever front-end the login came through.
            LogAPI.infoFor("T10", "SecurityContext", "[T10] Login on " + realmId + " for identity " + user.idUser()
                    + (session.getAttribute(ConnectionChannel.ATTRIBUTE) instanceof ConnectionChannel channel
                    ? " (" + channel.name() + (channel.client() != null ? " — " + channel.client() : "") + ")"
                    : "") + ".");
        }
        try {
            realmOpenedListener.accept(session, realmId);
        } catch (RuntimeException e) {
            // The login is done
            LogAPI.warnFor("T10", "SecurityContext", "[T10] Post-login step for realm " + realmId
                    + " failed: " + e);
        }
    }

    /**
     * The arrival gone through: the realm becomes usable. Nothing happens to a realm that owed none,
     * or that was logged out meanwhile.
     *
     * @return whether the realm was waiting for it
     */
    public boolean completeArrival(HttpSession session) {
        requireSession(session);
        synchronized (session) {
            if (this.status != AuthStatus.ARRIVAL_DUE) {
                return false;
            }
            this.status = AuthStatus.AUTHENTICATED;
            this.save(session);
        }
        LogAPI.infoFor("T10", "SecurityContext", "[T10] Arrival gone through on " + realmId + " for identity "
                + getUserId() + ": the realm is usable.");
        return true;
    }

    public void setAwaiting2Fa(UserId user, HttpSession session) {
        requireSession(session);
        closeAnotherAccount(user, session);
        synchronized (session) {
            this.user = user;
            this.status = AuthStatus.AWAITING_2FA;
            this.save(session);
        }
        // A password accepted is already a right gained (see login), and some servlets accept it
        // alone.
        CurrentHttpRequest.renewSessionId(session);
    }

    /**
     * A sign-in over this realm's connection of another account closes that one first, as a logout
     * would: out of Mon compte → Connexions, its identity no longer shared with the other realms.
     */
    private void closeAnotherAccount(UserId incoming, HttpSession session) {
        if (this.status != AuthStatus.ANONYMOUS && this.user != null && !this.user.equals(incoming)) {
            logout(session);
        }
    }

    // ===== Keys & private utilities =====

    public void logout(HttpSession session) {
        requireSession(session);
        boolean wasOpen;
        synchronized (session) {
            wasOpen = this.status != AuthStatus.ANONYMOUS;
            String leaving = getUserId();
            this.user = null;
            this.status = AuthStatus.ANONYMOUS;
            session.removeAttribute(getSessionAttributeKey());
            updateRegistry(session, realmId, AuthStatus.ANONYMOUS);

            // The shared identity is one the session still holds: another one when the account that
            // leaves was it, none once no realm in this session is signed into.
            String remaining = remainingUserId(session, (String) session.getAttribute(SHARED_USER_KEY), leaving);
            if (remaining == null) {
                session.removeAttribute(SHARED_USER_KEY);
            } else {
                session.setAttribute(SHARED_USER_KEY, remaining);
            }
        }
        if (wasOpen) {
            ConnectionRegistry.closed(session, realmId);
            try {
                realmClosedListener.accept(session);
            } catch (RuntimeException e) {
                // The logout is done
                LogAPI.warnFor("T10", "SecurityContext", "[T10] Post-logout step for realm " + realmId
                        + " failed: " + e);
            }
        }
    }

    /** {@code shared} while a realm is still signed in to with it, else another identity still signed in, else null. */
    private static String remainingUserId(HttpSession session, String shared, String leaving) {
        String another = null;
        for (Map.Entry<String, AuthStatus> realm : registry(session).entrySet()) {
            if ((realm.getValue() == AuthStatus.AUTHENTICATED || realm.getValue() == AuthStatus.ARRIVAL_DUE)
                    && session.getAttribute(buildSessionKey(null, realm.getKey())) instanceof SecurityContext open
                    && open.getUserId() != null) {
                if (open.getUserId().equals(shared) || !Objects.equals(shared, leaving)) {
                    return shared;
                }
                another = open.getUserId();
            }
        }
        return another;
    }

    private void save(HttpSession session) {
        session.setAttribute(getSessionAttributeKey(), this);
        updateRegistry(session, realmId, this.status);
        ServerStart.mark(session);
        // Logging in
        RealmIdleExpiry.recordActivity(session, realmId, System.currentTimeMillis());
    }

    private String getSessionAttributeKey() {
        return buildSessionKey(this.config, this.realmId);
    }

    // ===== Getters & accessors =====

    /** Usable: signed in, nothing owed. The question every door of the application asks. */
    public boolean isAuthenticated() {
        return this.status == AuthStatus.AUTHENTICATED;
    }

    /**
     * Signed in, usable or held at its arrival — the question of T10's own machinery (the session's
     * rules, its connections, the arrival's pages), never of access.
     */
    public boolean isSignedIn() {
        return this.status == AuthStatus.AUTHENTICATED || this.status == AuthStatus.ARRIVAL_DUE;
    }

    public UserId getUser() {
        return user;
    }

    public String getUserId() {
        UserId idRecord = getUser();
        return idRecord != null ? idRecord.idUser() : null;
    }

    public AuthStatus getStatus() {
        return status;
    }

    public AppConfig getConfig() {
        return config != null ? config : AppContext.get().getConfig(realmId);
    }

    public String getRealmId() {
        return realmId;
    }

    public enum AuthStatus {
        ANONYMOUS,
        AWAITING_2FA,
        /** Signed in, but the login left something owed first (Arrival): not usable yet. */
        ARRIVAL_DUE,
        AUTHENTICATED
    }
}
