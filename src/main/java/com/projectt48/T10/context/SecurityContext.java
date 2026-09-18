package com.projectt48.T10.context;

import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.T10.security.RealmIdleExpiry;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import jakarta.servlet.http.HttpSession;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * LOW-LEVEL ENGINE — migrated to HttpSession, no more VaadinSession dependency. Deliberate
 * breaking change: old VaadinSession-based signatures were removed rather than kept alongside
 * the new ones, to force call sites to update instead of letting two paths silently diverge.
 * <p>
 * No implicit "current session" resolution exists anymore: every method requires an explicit
 * HttpSession and throws IllegalArgumentException if it's null, rather than silently
 * degrading to unpersisted state.
 */
public class SecurityContext implements Serializable {

    private static final long serialVersionUID = 2L;
    private static final String DEFAULT_REALM_ID = "DEFAULT_REALM";
    private static final String REGISTRY_KEY = "T10_CONNECTED_REALMS_REGISTRY";
    // Session attribute NOT prefixed by realm (unlike buildSessionKey): holds the global
    // idUser once authenticated on at least one realm in this session, so cross-realm
    // preferences (theme, language) can find the user's identity. NOT proof of auth for the
    // current realm — a convenience pointer only, not a security check.
    private static final String SHARED_USER_KEY = "T10_SHARED_AUTHENTICATED_USER_ID";

    // Told after a realm of a session has been logged out, whatever closed it: a logout, idle expiry,
    // an admin block, the kill switch. Set by the Vaadin side (AccountSecurityInitializer) to reload
    // the tabs that realm was showing; a no-op otherwise, which keeps this class free of Vaadin.
    private static volatile Consumer<HttpSession> realmClosedListener = closedSession -> { };

    // The mirror: told, with the realm's id, after a realm of a session has been logged into — fully,
    // not a password still owing its second factor. Set by the Vaadin side to take the session's other
    // tabs off that realm's login page; a no-op otherwise.
    private static volatile BiConsumer<HttpSession, String> realmOpenedListener = (openedSession, openedRealm) -> { };

    private final AppConfig config;
    private final String realmId;
    // volatile: login()/setAwaiting2Fa()/logout() mutate these under synchronized(session), but
    // isAuthenticated()/getUser()/getUserId()/getStatus() read them without re-entering that
    // lock (they take no session parameter) — volatile is what gives those reads a JMM
    // visibility guarantee against a concurrent mutation on another thread.
    private volatile RecordIdUser user = null;
    private volatile AuthStatus status = AuthStatus.ANONYMOUS;

    private SecurityContext(AppConfig config, String realmId) {
        this.config = config;
        this.realmId = resolveRealmId(config, realmId);
    }

    /**
     * config.getRealmId() is authoritative whenever available — never the separately-passed
     * realmId argument. AppContext.getConfig(realmId) silently falls back to the default
     * realm's config when realmId is unknown; a caller that still forwards the original,
     * now-mismatched realmId here would otherwise split one user's auth state across two
     * different session keys (see buildSessionKey).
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
            throw new IllegalStateException("[T10] Impossible de déterminer la configuration AppConfig pour la session.");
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

    /**
     * Sets who is told when a realm of a session is logged out; null removes it. A single listener:
     * T10 installs its own, and a second call replaces it.
     */
    public static void onRealmClosed(Consumer<HttpSession> listener) {
        realmClosedListener = (listener != null) ? listener : closedSession -> { };
    }

    /**
     * Sets who is told, with the realm's id, when a realm of a session is fully logged into; null
     * removes it. A single listener, like onRealmClosed.
     * <p>
     * It is told inside the login's request, while the browser still holds the old session id: work
     * that makes the browser send a request goes through CurrentHttpRequest#afterResponse.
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
     * Logs out every realm this session is currently authenticated on — the "all realms"
     * counterpart to isAnyRealmAuthenticated. Session-wide, not tied to any single realm's
     * context (unlike login()/logout()/setAwaiting2Fa()), hence static like the rest of this
     * section rather than an instance method.
     */
    public static void logoutAll(HttpSession session) {
        requireSession(session);
        synchronized (session) {
            Map<String, AppConfig> allConfigs = AppContext.get().getAllConfigs();

            if (allConfigs != null) {
                for (Map.Entry<String, AppConfig> entry : allConfigs.entrySet()) {
                    SecurityContext secContext = SecurityContext.getHttp(session, entry.getValue(), entry.getKey());
                    if (secContext.isAuthenticated()) {
                        secContext.logout(session);
                    }
                }
            }
        }
    }

    /**
     * Global idUser known for this session, regardless of realm — set by login() on any
     * realm, cleared by logout() only once no realm in the session is authenticated anymore.
     * For cross-realm convenience only (theme, language); not an auth check — use
     * {@link #getUserId()} for that.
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
            // Single lock for the whole loop rather than acquire/release per realm (getHttp
            // also locks on `session`, reentrant so no deadlock risk) — avoids a concurrent
            // login()/logout() interleaving and producing an inconsistent list.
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
            throw new IllegalArgumentException("[T10] HttpSession requise (plus de résolution implicite depuis la migration hors VaadinSession).");
        }
    }

    private static String buildSessionKey(AppConfig config, String realmId) {
        String canonical = resolveRealmId(config, realmId);
        return canonical + "_" + canonical;
    }

    public void login(RecordIdUser user, HttpSession session) {
        requireSession(session);
        synchronized (session) {
            this.user = user;
            this.status = AuthStatus.AUTHENTICATED;
            this.save(session);
            // Shares identity with other realms in this session (see SHARED_USER_KEY), under
            // the same lock as the rest of the mutation.
            if (user != null) {
                session.setAttribute(SHARED_USER_KEY, user.idUser());
            }
        }
        // A session that just gained rights gets a new id — session-fixation protection, here
        // because every login path ends here: password, OTP, passkey, OIDC, HTTP Basic, a host's
        // own views. Outside the session monitor: the container may take its own locks to do it.
        CurrentHttpRequest.renewSessionId(session);
        try {
            realmOpenedListener.accept(session, realmId);
        } catch (RuntimeException e) {
            // The login is done; a listener failing must neither undo it nor reach the caller.
            LogAPI.warn("SecurityContext", "[T10] Suite de la connexion au realm " + realmId
                    + " en échec : " + e);
        }
    }

    public void setAwaiting2Fa(RecordIdUser user, HttpSession session) {
        requireSession(session);
        synchronized (session) {
            this.user = user;
            this.status = AuthStatus.AWAITING_2FA;
            this.save(session);
        }
        // A password accepted is already a right gained (see login), and some servlets accept it alone.
        CurrentHttpRequest.renewSessionId(session);
    }

    // ===== Keys & private utilities =====

    public void logout(HttpSession session) {
        requireSession(session);
        boolean wasOpen;
        synchronized (session) {
            wasOpen = this.status != AuthStatus.ANONYMOUS;
            this.user = null;
            this.status = AuthStatus.ANONYMOUS;
            session.removeAttribute(getSessionAttributeKey());
            updateRegistry(session, realmId, AuthStatus.ANONYMOUS);

            // Only clears the shared idUser once no realm in this session is authenticated —
            // otherwise the user is still logged in elsewhere in the session.
            if (!registry(session).containsValue(AuthStatus.AUTHENTICATED)) {
                session.removeAttribute(SHARED_USER_KEY);
            }
        }
        if (wasOpen) {
            try {
                realmClosedListener.accept(session);
            } catch (RuntimeException e) {
                // The logout is done; a listener failing must neither undo it nor reach the caller.
                LogAPI.warn("SecurityContext", "[T10] Suite de la déconnexion du realm " + realmId
                        + " en échec : " + e);
            }
        }
    }

    private void save(HttpSession session) {
        session.setAttribute(getSessionAttributeKey(), this);
        updateRegistry(session, realmId, this.status);
        // Logging in — fully or up to the second factor — is activity on this realm: its idle timeout
        // counts from here, not from whatever the visitor did before (an identity provider round
        // trip can outlast a short timeout). See RealmIdleExpiry.
        RealmIdleExpiry.recordActivity(session, realmId, System.currentTimeMillis());
    }

    private String getSessionAttributeKey() {
        return buildSessionKey(this.config, this.realmId);
    }

    // ===== Getters & accessors =====

    public boolean isAuthenticated() {
        return this.status == AuthStatus.AUTHENTICATED;
    }

    public RecordIdUser getUser() {
        return user;
    }

    public String getUserId() {
        RecordIdUser idRecord = getUser();
        return idRecord != null ? idRecord.idUser() : null;
    }

    public AuthStatus getStatus() {
        return status;
    }

    public AppConfig getConfig() {
        return config;
    }

    public String getRealmId() {
        return realmId;
    }

    public enum AuthStatus {
        ANONYMOUS,
        AWAITING_2FA,
        AUTHENTICATED
    }
}
