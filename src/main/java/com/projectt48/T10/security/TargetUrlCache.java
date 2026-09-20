package com.projectt48.T10.security;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.Location;
import com.vaadin.flow.router.RouteConfiguration;
import com.vaadin.flow.server.VaadinContext;
import com.vaadin.flow.server.VaadinService;
import com.vaadin.flow.server.VaadinServletContext;
import com.vaadin.flow.server.VaadinSession;
import com.vaadin.flow.server.startup.ApplicationRouteRegistry;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

public final class TargetUrlCache {

    private static final String ATTR_TARGET_PREFIX = "REDIRECT_TARGET_";
    private static final String ATTR_EXPIRED_PREFIX = "SESSION_EXPIRED_";
    private static final String ATTR_BLOCKED_PREFIX = "ACCOUNT_BLOCKED_";
    private static final String ATTR_OIDC_CALLBACK_FAILURE = "T10_OIDC_CALLBACK_FAILURE";
    private static final String ATTR_PENDING_ACCOUNT_REQUESTS = "T10_PENDING_ACCOUNT_REQUESTS";
    // Admin-block check cache (see SessionRules) — re-checked against the DB at most once per
    // this interval per (session, realm), instead of on every single request, unless a block was
    // set or lifted in this JVM since (UserBlockService#changeCount): the delay remains only for a
    // change made by another node on the same database.
    private static final String ATTR_BLOCK_CHECKED_AT_PREFIX = "BLOCK_CHECKED_AT_";
    private static final String ATTR_BLOCK_STATUS_PREFIX = "BLOCK_STATUS_";
    private static final String ATTR_BLOCK_GENERATION_PREFIX = "BLOCK_GENERATION_";
    private static final long BLOCK_CHECK_INTERVAL_MS = 60_000;
    // Stores the Class object directly rather than a String
    private static final String ATTR_REQUESTED_REALM_CLASS = "T10_REQUESTED_REALM_CLASS";
    // Captcha gate (see AccountSecurityFilter / CaptchaChallengeView) — one passed-flag per
    // (session, realm context), matching AppContext#resolveCaptchaConfig's semantics: switching
    // realm context always requires a fresh solve, even if two realms happen to share the same
    // resolved captcha config.
    private static final String ATTR_CAPTCHA_PASSED_PREFIX = "CAPTCHA_PASSED_";
    // Single in-flight challenge at a time per session — no per-realm prefix needed.
    private static final String ATTR_CAPTCHA_CHALLENGE_TARGET_REALM = "T10_CAPTCHA_CHALLENGE_TARGET_REALM";
    private static final String ATTR_CAPTCHA_CHALLENGE_CONFIG_REALM = "T10_CAPTCHA_CHALLENGE_CONFIG_REALM";

    private TargetUrlCache() {
    }

    // =========================================================
    //  COMMON CONFIG (VAADIN CONTEXT) — application-scoped, not a user session.
    //  Null outside Vaadin: callers fall back to AccountModuleInitializer#getInitialiseCommon.
    // =========================================================

    public static boolean setInitialiseCommon(@Nullable VaadinContext context, PrefInitialiseCommon config) {
        if (config == null) return false;
        VaadinService service = VaadinService.getCurrent();
        if (service != null && service.getContext() != null) {
            if (context == null) context = service.getContext();
            synchronized (TargetUrlCache.class) {
                PrefInitialiseCommon existing = context.getAttribute(PrefInitialiseCommon.class);
                if (existing != null) {
                    LogAPI.warn("TargetUrlCache", "[T10] PrefInitialiseCommon est déjà défini dans le contexte. Modification ignorée.");
                    return false;
                }
                context.setAttribute(PrefInitialiseCommon.class, config);
                LogAPI.info("TargetUrlCache", "[T10] PrefInitialiseCommon enregistré dans le VaadinContext commun.");
                return true;
            }
        }

        LogAPI.warn("TargetUrlCache", "[T10] VaadinService non disponible pour enregistrer PrefInitialiseCommon.");
        return false;
    }

    public static PrefInitialiseCommon getInitialiseCommon() {
        VaadinService service = VaadinService.getCurrent();

        if (service != null && service.getContext() != null) {
            return service.getContext().getAttribute(PrefInitialiseCommon.class);
        }

        return null;
    }

    // =========================================================
    //  NAVIGATION & USER SESSION HANDLING
    //  Low-level: HttpSession only, deliberately no Vaadin types (VaadinSession, Location) in the
    //  signatures — callers convert to String before calling.
    // =========================================================

    /**
     * @param location a route path with its query string, as {@code Location#getPathWithQueryParameters}
     *                 gives it — the path alone loses what the page was asked to show
     */
    public static void saveLocation(HttpSession session, String realmId, String location) {
        if (session == null || location == null) return;
        session.setAttribute(ATTR_TARGET_PREFIX + realmId, location);
    }

    /**
     * The destination recorded for this realm, cleared as it is read, or {@code defaultFallback}
     * when there is none — <b>or when what was recorded no longer leads anywhere</b>.
     * <p>
     * That last case is not theoretical: the value is a path stored in a session that outlives
     * redeployments and route changes, and it is consumed at the one moment the visitor must not be
     * left stranded — right after they successfully logged in. A path that resolves to nothing
     * sends them to the "route not found" page instead of into the application, which reads as
     * "the login did nothing".
     * <p>
     * What comes back is what was recorded, query string included: navigate with it through
     * {@code new Location(...)}, never {@code UI.navigate(String)} — see Realms#consumeReturnLocation.
     */
    public static String consumeLocation(HttpSession session, String realmId, String defaultFallback) {
        if (session == null) return defaultFallback;

        String key = ATTR_TARGET_PREFIX + realmId;
        String target = (String) session.getAttribute(key);
        session.removeAttribute(key);

        if (target == null) {
            return defaultFallback;
        }
        return switch (checkRoute(target, session)) {
            case EXISTS -> target;
            // Nothing could be asked — no Vaadin context, and no route registry reachable from this
            // servlet context either. That is not a reason to throw the destination away: it was a
            // live address seconds earlier, recorded from a request the filter had just served. The
            // check exists to catch a path left over from a redeployment, not to punish the callers
            // that run outside a Vaadin request (the OIDC return is one, and it is the one caller
            // that ALWAYS has a destination worth keeping).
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
     * Whether this path leads to a registered route — the question every redirect T10 performs on
     * a visitor's behalf should be able to answer before performing it.
     * <p>
     * Goes through {@code getRoute} for the same reason {@link #defaultLandingPath()} does, and
     * answers false rather than throwing when there is no Vaadin context to ask (a host calling
     * this off a request thread): "I cannot tell" and "it does not exist" lead to the same safe
     * fallback here.
     * <p>
     * Only the path is resolved: {@code settings?code=setting} is the route {@code settings}.
     * Handed whole to {@code getRoute}, the query string would read as part of the route's name:
     * nothing would match, and a destination carrying one would quietly fall back to the default
     * page.
     */
    public static boolean resolvesToRoute(String location) {
        return checkRoute(location, null) == RouteCheck.EXISTS;
    }

    /**
     * The same question, answering {@link RouteCheck#UNKNOWN} when it cannot be asked instead of
     * folding that into "no".
     * <p>
     * The two are not the same thing, and the difference decides what a caller does: a path that
     * does not exist must be replaced, a path nobody could check must be kept. Conflated, every
     * OIDC return — a plain servlet, with no Vaadin session on its thread — read its recorded
     * destination as missing and sent the visitor to the default landing page instead.
     *
     * @param session the session being served, whose servlet context still leads to the application's
     *                route registry when no Vaadin request is in progress; {@code null} to ask only
     *                the Vaadin context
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
     * application registry reached through the servlet context the session belongs to — which is how
     * a servlet (the OIDC return) can ask at all.
     * <p>
     * The application registry is the one that actually holds the host's {@code @Route} views; the
     * session registry delegates to it. Empty when neither is reachable: a call off any request, or
     * a session that is not a servlet one.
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
     * <p>
     * The PRIVATE check matters most for the callers that are NOT a fresh, successful login (see
     * AccountSecurityFilter's role-check fallback and the login view's "back to index" button): a
     * visitor sent here is not guaranteed to satisfy what the index route itself requires. Sending
     * them there anyway would just move the failure one hop later. "homeAccount" (T10's own view)
     * is always PUBLIC, so it can never fail this same check.
     * <p>
     * Resolution goes through {@code getRoute}, deliberately NOT {@code isPathAvailable}: a host's
     * {@code @Route} views are registered in the APPLICATION registry, and while
     * SessionRouteRegistry delegates {@code getNavigationTarget} to that parent registry,
     * {@code isPathAvailable} short-circuits on {@code AbstractRouteRegistry} and reads only the
     * session-local configuration. It therefore answered false for a root route that plainly
     * existed, and every caller silently landed on "homeAccount".
     */
    public static String defaultLandingPath() {
        return defaultLandingPath(null);
    }

    /**
     * The same, for a caller that is not inside a Vaadin request but knows whose session it is
     * serving — the OIDC return. Without it, a host with a perfectly good public index route saw
     * every such visitor land on "homeAccount" instead, for want of anywhere to ask.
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
     * caused by an admin block (see SessionRules) — a distinct message so the user
     * understands why, instead of a generic "session expired."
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
     * How many registrations are waiting on this account's address (see AccountVerifiedService),
     * counted once at the login that opened this session — the one place where reading it costs a
     * query nobody pays twice.
     * <p>
     * Not per realm: the requests are the identity's, wherever they were filed, and one message
     * saying "2 demandes attendent" beats one per realm the session is logged into.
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

    /**
     * Reads and clears that count — shown once, on the first T10 page opened after the login. Zero
     * when there is nothing waiting, or when it has already been shown.
     */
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
     * translation key of the message to show. One-shot, like markSessionExpired — and not per realm,
     * since the return that failed may not even have named one.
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
        if (session == null) return;
        session.setAttribute(ATTR_BLOCK_CHECKED_AT_PREFIX + realmId, System.currentTimeMillis());
        session.setAttribute(ATTR_BLOCK_STATUS_PREFIX + realmId, blocked);
        session.setAttribute(ATTR_BLOCK_GENERATION_PREFIX + realmId, generation);
    }

    /**
     * Whether realmId's captcha gate has already been solved this session (see
     * AccountSecurityFilter). Never cleared except by session expiry — solving once is valid
     * for the rest of the session in that realm's context.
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
     * AppContext#resolveCaptchaConfig — can differ from targetRealmId for allRealm=true views
     * that borrowed another realm's config via the fallback chain).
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

    /**
     * Stores the Class object directly in the session (avoids Class.forName on every read).
     */
    public static void saveRequestedRealmClass(HttpSession session, Class<? extends FullRealmDefinition> realmClass) {
        if (session != null && realmClass != null) {
            session.setAttribute(ATTR_REQUESTED_REALM_CLASS, realmClass);
        }
    }

    /**
     * The realm this session was last sent to, read from the session alone — steps 1 and 3 of
     * {@link #displayRequestRealmConfig}, without its thread-local step.
     * <p>
     * For callers outside a navigation, such as the HTTP filter: UserSessionContext's thread-local
     * is set by the navigation guard and never cleared, so on a pooled thread it holds whatever
     * realm a previous request — possibly another visitor's — left there.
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
     * Resolves the Realm config to apply via a deterministic fallback cascade.
     * <p>
     * T10's internal realm is never the answer while the application has a default realm: it owns
     * no accounts and refuses every login, so a session left on it could sign in nowhere. It can
     * still be recorded while no default realm exists yet (see
     * AppContext#resolveAnnotationDefaultRealmClass) — and honouring that record once one does
     * would keep the session there. Treating T10.class as the default-realm placeholder used to
     * hide this; now that it means the internal realm, the cascade skips it explicitly.
     */
    public static AppConfig displayRequestRealmConfig(HttpSession session) {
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

        // 3. ultimate fallback: the default realm — or, before one exists, the internal realm
        return context.getConfigByRealmClass(DefaultRealm.class);
    }

    // =========================================================
    //  PRIVATE UTILITY METHODS
    // =========================================================

    /**
     * Extracts and validates the Realm class stored in session (backward-compatible String / Class).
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

    public static String urlOrFileI18N() {
        return "account";
    }
}
