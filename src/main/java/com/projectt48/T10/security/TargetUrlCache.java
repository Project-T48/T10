package com.projectt48.T10.security;

import com.google.gson.Gson;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.UserSessionContext;
import com.projectt48.T10.enums.RouteAccess;
import com.projectt48.T10.interfaces.AccountRealm;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.component.Component;
import com.vaadin.flow.router.RouteConfiguration;
import com.vaadin.flow.server.VaadinContext;
import com.vaadin.flow.server.VaadinService;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Optional;

public final class TargetUrlCache {

    private static final Gson GSON = new Gson();

    private static final String ATTR_TARGET_PREFIX = "REDIRECT_TARGET_";
    private static final String ATTR_EXPIRED_PREFIX = "SESSION_EXPIRED_";
    private static final String ATTR_BLOCKED_PREFIX = "ACCOUNT_BLOCKED_";
    // Admin-block check cache (see AccountSecurityFilter) — re-checked against the DB at most
    // once per this interval per (session, realm), instead of on every single navigation: a
    // freshly-blocked user is cut off within this window, not instantly, trading that small
    // delay for not hitting UserBlockService on every page view.
    private static final String ATTR_BLOCK_CHECKED_AT_PREFIX = "BLOCK_CHECKED_AT_";
    private static final String ATTR_BLOCK_STATUS_PREFIX = "BLOCK_STATUS_";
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
    //  Falls back to System Properties (loadFromSystemProperties) outside Vaadin.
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
            VaadinContext context = service.getContext();
            return context.getAttribute(PrefInitialiseCommon.class, TargetUrlCache::loadFromSystemProperties);
        }

        return loadFromSystemProperties();
    }

    private static PrefInitialiseCommon loadFromSystemProperties() {
        String commonJson = System.getProperty("t10.cfg.initialiseCommon");
        if (commonJson != null && !commonJson.isBlank()) {
            try {
                return GSON.fromJson(commonJson, PrefInitialiseCommon.class);
            } catch (Exception e) {
                LogAPI.warn("TargetUrlCache", "[T10] Échec de la désérialisation de PrefInitialiseCommon : " + e.getMessage());
            }
        }
        return null;
    }

    // =========================================================
    //  NAVIGATION & USER SESSION HANDLING
    //  Low-level: HttpSession only, deliberately no Vaadin types (VaadinSession, Location) —
    //  callers convert to String before calling.
    // =========================================================

    public static void saveLocation(HttpSession session, String realmId, String path) {
        if (session == null || path == null) return;
        session.setAttribute(ATTR_TARGET_PREFIX + realmId, path);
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
     */
    public static String consumeLocation(HttpSession session, String realmId, String defaultFallback) {
        if (session == null) return defaultFallback;

        String key = ATTR_TARGET_PREFIX + realmId;
        String target = (String) session.getAttribute(key);
        session.removeAttribute(key);

        if (target != null && resolvesToRoute(target)) {
            return target;
        }
        if (target != null) {
            LogAPI.config("TargetUrlCache", "[T10] Destination enregistrée [" + target + "] introuvable "
                    + "dans les routes : repli sur [" + defaultFallback + "].");
        }
        return defaultFallback;
    }

    /**
     * Whether this path leads to a registered route — the question every redirect T10 performs on
     * a visitor's behalf should be able to answer before performing it.
     * <p>
     * Goes through {@code getRoute} for the same reason {@link #defaultLandingPath()} does, and
     * answers false rather than throwing when there is no Vaadin context to ask (a host calling
     * this off a request thread): "I cannot tell" and "it does not exist" lead to the same safe
     * fallback here.
     */
    public static boolean resolvesToRoute(String path) {
        if (path == null) {
            return false;
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        try {
            return RouteConfiguration.forSessionScope().getRoute(normalized).isPresent();
        } catch (RuntimeException noVaadinContext) {
            return false;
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
        Optional<Class<? extends Component>> indexTarget;
        try {
            indexTarget = RouteConfiguration.forSessionScope().getRoute("");
        } catch (RuntimeException noVaadinContext) {
            // Asked from outside a Vaadin request (a host's own code, a servlet): T10's own always
            // reachable view is the only answer that cannot be wrong.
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
     * caused by an admin block (see AccountSecurityFilter) — a distinct message so the user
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
     * Whether realmId's admin-block status hasn't been checked against the DB in the last
     * BLOCK_CHECK_INTERVAL_MS for this session — true also on the very first check (nothing
     * cached yet).
     */
    public static boolean isBlockCheckStale(HttpSession session, String realmId) {
        if (session == null) return true;
        Long checkedAt = (Long) session.getAttribute(ATTR_BLOCK_CHECKED_AT_PREFIX + realmId);
        return checkedAt == null || (System.currentTimeMillis() - checkedAt) > BLOCK_CHECK_INTERVAL_MS;
    }

    public static boolean getCachedBlockStatus(HttpSession session, String realmId) {
        if (session == null) return false;
        return Boolean.TRUE.equals(session.getAttribute(ATTR_BLOCK_STATUS_PREFIX + realmId));
    }

    public static void cacheBlockStatus(HttpSession session, String realmId, boolean blocked) {
        if (session == null) return;
        session.setAttribute(ATTR_BLOCK_CHECKED_AT_PREFIX + realmId, System.currentTimeMillis());
        session.setAttribute(ATTR_BLOCK_STATUS_PREFIX + realmId, blocked);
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
     * Resolves the Realm config to apply via a deterministic fallback cascade.
     */
    public static AppConfig displayRequestRealmConfig(HttpSession session) {
        AppContext context = AppContext.get();

        // 1. try the class registered in session
        if (session != null) {
            Object rawAttr = session.getAttribute(ATTR_REQUESTED_REALM_CLASS);
            Class<? extends FullRealmDefinition> realmClass = resolveRealmClass(rawAttr);

            if (realmClass != null) {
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
            if (config != null) {
                return config;
            }
        }

        // 3. ultimate fallback: default realm
        String defaultRealm = context.getDefaultRealmId();
        return context.getConfig(defaultRealm);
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
