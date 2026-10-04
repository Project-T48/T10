package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.RouteConfiguration;
import com.vaadin.flow.server.VaadinServletContext;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.startup.ApplicationRouteRegistry;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

public final class TargetUrlCache {

    private static final String ATTR_TARGET_PREFIX = "REDIRECT_TARGET_";
    private static final String ATTR_EXPIRED_PREFIX = "SESSION_EXPIRED_";
    private static final String ATTR_BLOCKED_PREFIX = "ACCOUNT_BLOCKED_";
    private static final String ATTR_OIDC_CALLBACK_FAILURE = "T10_OIDC_CALLBACK_FAILURE";
    private static final String ATTR_PENDING_ACCOUNT_REQUESTS = "T10_PENDING_ACCOUNT_REQUESTS";
    // Admin-block check cache (see SessionRules)
    private static final String ATTR_BLOCK_CHECKED_AT_PREFIX = "BLOCK_CHECKED_AT_";
    private static final String ATTR_BLOCK_STATUS_PREFIX = "BLOCK_STATUS_";
    private static final String ATTR_BLOCK_GENERATION_PREFIX = "BLOCK_GENERATION_";
    private static final String ATTR_CUT_AT_PREFIX = "CONNECTIONS_CUT_AT_";
    // Why a connection was closed from elsewhere (ConnectionRegistry), for its login page
    private static final String ATTR_CLOSED_PREFIX = "CONNECTION_CLOSED_";
    private static final long BLOCK_CHECK_INTERVAL_MS = 60_000;
    // Stores the Class object directly rather than a String
    private static final String ATTR_REQUESTED_REALM_CLASS = "T10_REQUESTED_REALM_CLASS";
    // Captcha gate (see AccountSecurityFilter / CaptchaChallengeView)
    private static final String ATTR_CAPTCHA_PASSED_PREFIX = "CAPTCHA_PASSED_";
    // Single in-flight challenge at a time per session
    private static final String ATTR_CAPTCHA_CHALLENGE_TARGET_REALM = "T10_CAPTCHA_CHALLENGE_TARGET_REALM";
    private static final String ATTR_CAPTCHA_CHALLENGE_CONFIG_REALM = "T10_CAPTCHA_CHALLENGE_CONFIG_REALM";

    private TargetUrlCache() {
    }

    // =========================================================
    // NAVIGATION & USER SESSION HANDLING Low-level: HttpSession only, deliberately no Vaadin types
    // (VaadinSession, Location) in the signatures

    /**
     * The realm id a destination is recorded under when the page asked for spans realms
     * (@AccountRealm(anyRealm = true), the panels, Mon compte): a login on any realm leads back to
     * it, after that realm's own destination if it has one.
     */
    public static final String ANY_REALM = "*";

    /**
     * @param location a route path with its query string, as
     * {@code Location#getPathWithQueryParameters} gives it
     */
    public static void saveLocation(HttpSession session, String realmId, String location) {
        if (session == null || location == null) return;
        session.setAttribute(ATTR_TARGET_PREFIX + realmId, location);
    }

    /**
     * The page each realm would lead back to, by realm id — its path only, to be shown, never
     * followed. The one read that leaves destinations in place, for T10's login page: what it
     * returns cannot be replayed as a redirect nor carry a parameter (a code, a token) to the screen.
     */
    public static Map<String, String> pendingPathsForDisplay(HttpSession session) {
        if (session == null) return Map.of();
        Map<String, String> paths = new HashMap<>();
        for (String name : Collections.list(session.getAttributeNames())) {
            if (name.startsWith(ATTR_TARGET_PREFIX)
                    && session.getAttribute(name) instanceof String target && !target.isBlank()) {
                paths.put(name.substring(ATTR_TARGET_PREFIX.length()), pathOnly(target));
            }
        }
        return Map.copyOf(paths);
    }

    /** A recorded destination as it may be shown: its path from the root, without query nor fragment. */
    static String pathOnly(String location) {
        int query = location.indexOf('?');
        int fragment = location.indexOf('#');
        int end = query < 0 ? fragment : (fragment < 0 ? query : Math.min(query, fragment));
        String path = end < 0 ? location : location.substring(0, end);
        return path.startsWith("/") ? path : "/" + path;
    }

    /**
     * Drops the destination of every realm: the visitor gave up on the page they asked for, whichever
     * realm's login they were looking at when they did.
     */
    public static void forgetAllLocations(HttpSession session) {
        if (session == null) return;
        for (String name : Collections.list(session.getAttributeNames())) {
            if (name.startsWith(ATTR_TARGET_PREFIX)) {
                session.removeAttribute(name);
            }
        }
    }

    /**
     * The destination recorded for this realm, cleared as it is read, or {@code defaultFallback}
     * when there is none — or when what was recorded no longer leads anywhere.
     */
    public static String consumeLocation(HttpSession session, String realmId, String defaultFallback) {
        if (session == null) return defaultFallback;

        String key = ATTR_TARGET_PREFIX + realmId;
        String target = (String) session.getAttribute(key);
        session.removeAttribute(key);
        // A page of every realm waits for whichever login comes first; this one answers it either
        // way, so it does not come back at the next.
        String anyRealmKey = ATTR_TARGET_PREFIX + ANY_REALM;
        String anyRealmTarget = (String) session.getAttribute(anyRealmKey);
        session.removeAttribute(anyRealmKey);
        if (target == null) {
            target = anyRealmTarget;
        }

        if (target == null) {
            return defaultFallback;
        }
        return switch (checkRoute(target, session)) {
            case EXISTS -> target;
            // Nothing could be asked
            case UNKNOWN -> target;
            case MISSING -> {
                LogAPI.config("TargetUrlCache", "[T10] Destination enregistrée [" + target + "] introuvable "
                        + "dans les routes : repli sur [" + defaultFallback + "].");
                yield defaultFallback;
            }
        };
    }

    /** What {@link #checkRoute} could establish about a path — including that it could not ask. */
    private enum RouteCheck { EXISTS, MISSING, UNKNOWN }

    /**
     * Whether this path leads to a registered route — the question every redirect T10 performs on a
     * visitor's behalf should be able to answer before performing it.
     */
    public static boolean resolvesToRoute(String location) {
        return checkRoute(location, null) == RouteCheck.EXISTS;
    }

    /**
     * The same question, answering {@link RouteCheck#UNKNOWN} when it cannot be asked instead of
     * folding that into "no".
     *
     * @param session the session being served, whose servlet context still leads to the
     * application's route registry when no Vaadin request is in progress
     */
    private static RouteCheck checkRoute(String location, @Nullable HttpSession session) {
        if (location == null) {
            return RouteCheck.MISSING;
        }
        String path;
        try {
            // Vaadin's own parsing rather than a cut at '?': the leading "/" and a fragment are
            // then read exactly as the navigation that follows will read them.
            path = new Location(location).getPath();
        } catch (RuntimeException invalidLocation) {
            return RouteCheck.MISSING;
        }
        Optional<RouteConfiguration> routes = routeConfiguration(session);
        if (routes.isEmpty()) {
            return RouteCheck.UNKNOWN;
        }
        try {
            return routes.get().getRoute(path).isPresent() ? RouteCheck.EXISTS : RouteCheck.MISSING;
        } catch (RuntimeException registryUnusable) {
            return RouteCheck.UNKNOWN;
        }
    }

    /**
     * Where to ask about routes: the session registry during a Vaadin request, and otherwise the
     * application registry reached through the servlet context the session belongs to — which is
     * how a servlet (the OIDC return) can ask at all.
     */
    private static Optional<RouteConfiguration> routeConfiguration(@Nullable HttpSession session) {
        try {
            if (VaadinSession.getCurrent() != null) {
                return Optional.of(RouteConfiguration.forSessionScope());
            }
            if (session == null || session.getServletContext() == null) {
                return Optional.empty();
            }
            return Optional.of(RouteConfiguration.forRegistry(ApplicationRouteRegistry.getInstance(
                    new VaadinServletContext(session.getServletContext()))));
        } catch (RuntimeException noRegistry) {
            return Optional.empty();
        }
    }

    /**
     * Default landing route: the host's own root route ("") if it declared one AND that route is
     * reachable without further authentication, otherwise "homeAccount".
     */
    public static String defaultLandingPath() {
        return defaultLandingPath(null);
    }

    /**
     * The same, for a caller that is not inside a Vaadin request but knows whose session it is
     * serving — the OIDC return.
     */
    public static String defaultLandingPath(@Nullable HttpSession session) {
        Optional<RouteConfiguration> routes = routeConfiguration(session);
        if (routes.isEmpty()) {
            // Nowhere to ask at all: T10's own always reachable view is the only answer that cannot
            // be wrong.
            return "homeAccount";
        }
        Optional<Class<? extends Component>> indexTarget;
        try {
            indexTarget = routes.get().getRoute("");
        } catch (RuntimeException registryUnusable) {
            return "homeAccount";
        }
        if (indexTarget.isEmpty() || isPrivateRoute(indexTarget.get())) {
            return "homeAccount";
        }
        return "";
    }

    private static boolean isPrivateRoute(Class<? extends Component> target) {
        AccountRealm annotation = target.getAnnotation(AccountRealm.class);
        return annotation == null || annotation.access() == RouteAccess.PRIVATE;
    }

    public static boolean consumeSessionExpiredFlag(HttpSession session, String realmId) {
        if (session == null) return false;

        String key = ATTR_EXPIRED_PREFIX + realmId;
        Boolean expired = (Boolean) session.getAttribute(key);

        if (Boolean.TRUE.equals(expired)) {
            session.removeAttribute(key);
            return true;
        }
        return false;
    }

    public static void markSessionExpired(HttpSession session, String realmId) {
        if (session != null) {
            session.setAttribute(ATTR_EXPIRED_PREFIX + realmId, Boolean.TRUE);
        }
    }

    /**
     * Same one-shot pattern as consumeSessionExpiredFlag, but for a mid-session forced logout
     * caused by an admin block (see SessionRules) — a distinct message so the user understands why,
     * instead of a generic "session expired."
     */
    public static boolean consumeAccountBlockedFlag(HttpSession session, String realmId) {
        if (session == null) return false;

        String key = ATTR_BLOCKED_PREFIX + realmId;
        Boolean blocked = (Boolean) session.getAttribute(key);

        if (Boolean.TRUE.equals(blocked)) {
            session.removeAttribute(key);
            return true;
        }
        return false;
    }

    public static void markAccountBlocked(HttpSession session, String realmId) {
        if (session != null) {
            session.setAttribute(ATTR_BLOCKED_PREFIX + realmId, Boolean.TRUE);
        }
    }

    /**
     * Records why this realm's connection was closed from elsewhere — cut by the account's holder,
     * its password changed, its emergency lock (ConnectionRegistry) — for its login page: the
     * translation key of the message to show.
     */
    public static void markConnectionClosed(HttpSession session, String realmId, String messageKey) {
        if (session != null && messageKey != null) {
            session.setAttribute(ATTR_CLOSED_PREFIX + realmId, messageKey);
        }
    }

    /** The message key markConnectionClosed recorded for this realm, or null — cleared by reading it. */
    public static @Nullable String consumeConnectionClosed(HttpSession session, String realmId) {
        if (session == null) {
            return null;
        }
        Object messageKey = session.getAttribute(ATTR_CLOSED_PREFIX + realmId);
        session.removeAttribute(ATTR_CLOSED_PREFIX + realmId);
        return (messageKey instanceof String key) ? key : null;
    }

    /**
     * How many registrations are waiting on this account's address (see AccountVerifiedService),
     * counted once at the login that opened this session — the one place where reading it costs a
     * query nobody pays twice.
     */
    public static void markPendingAccountRequests(HttpSession session, int count) {
        if (session == null) {
            return;
        }
        if (count > 0) {
            session.setAttribute(ATTR_PENDING_ACCOUNT_REQUESTS, count);
        } else {
            // Cleared rather than left alone: one session logs into several realms, not always as
            // the same identity, and a count nobody read would otherwise be shown to the next one.
            session.removeAttribute(ATTR_PENDING_ACCOUNT_REQUESTS);
        }
    }

    /** Reads and clears that count — shown once, on the first T10 page opened after the login. */
    public static int consumePendingAccountRequests(HttpSession session) {
        if (session == null) {
            return 0;
        }
        Object count = session.getAttribute(ATTR_PENDING_ACCOUNT_REQUESTS);
        session.removeAttribute(ATTR_PENDING_ACCOUNT_REQUESTS);
        return (count instanceof Integer pending) ? pending : 0;
    }

    /**
     * Records why an OIDC return failed, for the login page OidcCallbackServlet redirects to: the
     * translation key of the message to show.
     */
    public static void markOidcCallbackFailure(HttpSession session, String messageKey) {
        if (session != null && messageKey != null) {
            session.setAttribute(ATTR_OIDC_CALLBACK_FAILURE, messageKey);
        }
    }

    /** The message key markOidcCallbackFailure recorded, or null — cleared by reading it. */
    public static @Nullable String consumeOidcCallbackFailure(HttpSession session) {
        if (session == null) {
            return null;
        }
        Object messageKey = session.getAttribute(ATTR_OIDC_CALLBACK_FAILURE);
        session.removeAttribute(ATTR_OIDC_CALLBACK_FAILURE);
        return (messageKey instanceof String key) ? key : null;
    }

    /**
     * Whether realmId's admin-block status has to be read from the DB again for this session: never
     * checked, checked more than BLOCK_CHECK_INTERVAL_MS ago, or checked before the block change
     * {@code generation} (UserBlockService#changeCount) counts.
     */
    public static boolean isBlockCheckStale(HttpSession session, String realmId, long generation) {
        if (session == null) return true;
        Long checkedAt = (Long) session.getAttribute(ATTR_BLOCK_CHECKED_AT_PREFIX + realmId);
        Long checkedGeneration = (Long) session.getAttribute(ATTR_BLOCK_GENERATION_PREFIX + realmId);
        return checkedAt == null
                || checkedGeneration == null
                || checkedGeneration != generation
                || (System.currentTimeMillis() - checkedAt) > BLOCK_CHECK_INTERVAL_MS;
    }

    public static boolean getCachedBlockStatus(HttpSession session, String realmId) {
        if (session == null) return false;
        return Boolean.TRUE.equals(session.getAttribute(ATTR_BLOCK_STATUS_PREFIX + realmId));
    }

    public static void cacheBlockStatus(HttpSession session, String realmId, boolean blocked, long generation) {
        cacheBlockStatus(session, realmId, blocked, 0L, generation);
    }

    /**
     * Also keeps when the account's connections were last cut (ConnectionCutService), read in the
     * same pass.
     */
    public static void cacheBlockStatus(HttpSession session, String realmId, boolean blocked, long connectionsCutAt,
                                        long generation) {
        if (session == null) return;
        session.setAttribute(ATTR_BLOCK_CHECKED_AT_PREFIX + realmId, System.currentTimeMillis());
        session.setAttribute(ATTR_BLOCK_STATUS_PREFIX + realmId, blocked);
        session.setAttribute(ATTR_CUT_AT_PREFIX + realmId, connectionsCutAt);
        session.setAttribute(ATTR_BLOCK_GENERATION_PREFIX + realmId, generation);
    }

    /** The last cut cacheBlockStatus kept — 0 when none. */
    public static long getCachedConnectionsCutAt(HttpSession session, String realmId) {
        if (session == null) return 0L;
        return (session.getAttribute(ATTR_CUT_AT_PREFIX + realmId) instanceof Long cutAt) ? cutAt : 0L;
    }

    /**
     * Whether realmId's captcha gate has already been solved this session (see
     * AccountSecurityFilter).
     */
    public static boolean isCaptchaPassed(HttpSession session, String realmId) {
        if (session == null || realmId == null) return false;
        return Boolean.TRUE.equals(session.getAttribute(ATTR_CAPTCHA_PASSED_PREFIX + realmId));
    }

    public static void markCaptchaPassed(HttpSession session, String realmId) {
        if (session != null && realmId != null) {
            session.setAttribute(ATTR_CAPTCHA_PASSED_PREFIX + realmId, Boolean.TRUE);
        }
    }

    /**
     * Records the in-flight captcha challenge: targetRealmId is the realm context being gated
     * (whose passed-flag gets set on success — see markCaptchaPassed), configRealmId is which
     * realm's captcha settings to actually render/verify against (see
     * AppContext#resolveCaptchaConfig — can differ from targetRealmId for allRealm=true views that
     * borrowed another realm's config via the fallback chain).
     */
    public static void saveCaptchaChallenge(HttpSession session, String targetRealmId, String configRealmId) {
        if (session == null) return;
        session.setAttribute(ATTR_CAPTCHA_CHALLENGE_TARGET_REALM, targetRealmId);
        session.setAttribute(ATTR_CAPTCHA_CHALLENGE_CONFIG_REALM, configRealmId);
    }

    public static String peekCaptchaChallengeTargetRealm(HttpSession session) {
        return session == null ? null : (String) session.getAttribute(ATTR_CAPTCHA_CHALLENGE_TARGET_REALM);
    }

    public static String peekCaptchaChallengeConfigRealm(HttpSession session) {
        return session == null ? null : (String) session.getAttribute(ATTR_CAPTCHA_CHALLENGE_CONFIG_REALM);
    }

    public static void clearCaptchaChallenge(HttpSession session) {
        if (session != null) {
            session.removeAttribute(ATTR_CAPTCHA_CHALLENGE_TARGET_REALM);
            session.removeAttribute(ATTR_CAPTCHA_CHALLENGE_CONFIG_REALM);
        }
    }

    /** Stores the Class object directly in the session (avoids Class.forName on every read). */
    public static void saveRequestedRealmClass(HttpSession session, Class<? extends FullRealmDefinition> realmClass) {
        if (session != null && realmClass != null) {
            session.setAttribute(ATTR_REQUESTED_REALM_CLASS, realmClass);
        }
    }

    /**
     * The realm this session was last sent to, read from the session alone — steps 1 and 3 of
     * {@link #displayRequestRealmConfig}, without its thread-local step.
     */
    public static AppConfig requestedRealmConfig(HttpSession session) {
        AppContext context = AppContext.get();
        if (session != null) {
            Class<? extends FullRealmDefinition> realmClass = resolveRealmClass(session.getAttribute(ATTR_REQUESTED_REALM_CLASS));
            if (realmClass != null && realmClass != T10.class) {
                AppConfig config = context.getConfigByRealmClass(realmClass);
                if (config != null) {
                    return config;
                }
            }
        }
        return context.getConfigByRealmClass(DefaultRealm.class);
    }

    /**
     * Resolves the Realm config to apply via a deterministic fallback cascade: the realm of the
     * browser tab making the request first (TabRealm), so that another tab cannot move it, then
     * the session's.
     */
    public static AppConfig displayRequestRealmConfig(HttpSession session) {
        Optional<String> tabRealm = TabRealm.current(session);
        if (tabRealm.isPresent()) {
            AppConfig config = AppContext.get().getConfig(tabRealm.get());
            if (config != null && config.getRealmClass() != T10.class) {
                return config;
            }
        }
        return sessionRealmConfig(session);
    }

    /**
     * The session's realm, whatever tab asks: the last realm a page was granted in, or chosen on
     * purpose — what a tab seen for the first time starts from.
     */
    static AppConfig sessionRealmConfig(HttpSession session) {
        AppContext context = AppContext.get();

        // 1. try the class registered in session
        if (session != null) {
            Object rawAttr = session.getAttribute(ATTR_REQUESTED_REALM_CLASS);
            Class<? extends FullRealmDefinition> realmClass = resolveRealmClass(rawAttr);

            if (realmClass != null && realmClass != T10.class) {
                AppConfig config = context.getConfigByRealmClass(realmClass);
                if (config != null) {
                    return config;
                }
            }
        }

        // 2. fallback via UserSessionContext
        String currentRealm = UserSessionContext.getCurrentRealm();
        if (currentRealm != null && !currentRealm.isBlank()) {
            AppConfig config = context.getConfig(currentRealm);
            if (config != null && config.getRealmClass() != T10.class) {
                return config;
            }
        }

        // 3. ultimate fallback: the default realm
        return context.getConfigByRealmClass(DefaultRealm.class);
    }

    // =========================================================
    // PRIVATE UTILITY METHODS =========================================================

    /**
     * Extracts and validates the Realm class stored in session (backward-compatible String /
     * Class).
     */
    @SuppressWarnings("unchecked")
    private static Class<? extends FullRealmDefinition> resolveRealmClass(Object rawAttr) {
        if (rawAttr instanceof Class<?>) {
            Class<?> clazz = (Class<?>) rawAttr;
            if (FullRealmDefinition.class.isAssignableFrom(clazz)) {
                return (Class<? extends FullRealmDefinition>) clazz;
            }
        } else if (rawAttr instanceof String) {
            try {
                Class<?> loaded = Class.forName((String) rawAttr);
                if (FullRealmDefinition.class.isAssignableFrom(loaded)) {
                    return (Class<? extends FullRealmDefinition>) loaded;
                }
            } catch (ClassNotFoundException e) {
                LogAPI.config("TargetUrlCache", "[T10] Classe de Realm non trouvée : " + rawAttr);
            }
        }
        return null;
    }

}
