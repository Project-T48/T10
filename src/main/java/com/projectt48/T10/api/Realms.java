package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.T10.spi.Extensions;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;

// =====================================================================
public final class Realms {
    private Realms() {
    }

    public static Optional<AppConfig> getRealmConfig(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return Optional.empty();
        }
        return AppContext.get().findConfig(realmId);
    }

    public static List<String> getAllRealmIds() {
        return List.copyOf(AppContext.get().getAllConfigs().keySet());
    }

    public static boolean isRealmRegistered(String realmId) {
        return realmId != null && !realmId.isBlank() && AppContext.get().isRealmRegistered(realmId);
    }

    public static void validateConfiguration() {
        RealmConfigValidator.validateAll();
    }

    public static boolean isSelfRegistrationAllowed(String realmId) {
        return AppContext.get().getConfig(realmId).isSelfRegistrationAllowed();
    }

    public static AppConfig getCurrentRealmConfig(HttpSession session) {
        return TargetUrlCache.displayRequestRealmConfig(session);
    }

    public static String getCurrentRealmId(HttpSession session) {
        return getCurrentRealmConfig(session).getRealmId();
    }

    public static void setRequestedRealm(String realmId, HttpSession session) {
        AppConfig config = getRealmConfig(realmId)
                .orElseThrow(() -> new IllegalArgumentException("[T10] Unknown realm: " + realmId));
        TargetUrlCache.saveRequestedRealmClass(session, config.getRealmClass());
        // Chosen on purpose: the tab doing it follows it, whatever it followed before
        Extensions.frontEnd().ifPresent(frontEnd -> frontEnd.realmChosen(session, config.getRealmId()));
    }

    public static void setReturnLocation(String realmId, String path, HttpSession session) {
        TargetUrlCache.saveLocation(session, realmId, path);
    }

    /**
     * Where to send somebody who has just logged in: the page they were heading for, or the
     * application's landing page.
     */
    public static String consumeReturnLocation(String realmId, HttpSession session) {
        return TargetUrlCache.consumeLocation(session, realmId, TargetUrlCache.defaultLandingPath(session));
    }

    public static String defaultLandingPath() {
        return TargetUrlCache.defaultLandingPath();
    }

    public static void setSessionTimeout(String realmId, SessionTimeout sessionTimeout) {
        AppConfig current = AppContext.get().getConfig(realmId);
        AppContext.get().setRealmConfigOverride(realmId, current.getAppName(), current.isDarkTheme(),
                current.isSelfRegistrationAllowed(), !current.isLoginAllowed(), sessionTimeout);
    }

    public static SessionTimeout getSessionTimeout(String realmId) {
        return AppContext.get().getConfig(realmId).getSessionTimeout();
    }

    public static String getDefaultRealmId() {
        return AppContext.get().getDefaultRealmId();
    }

    public static void setDefaultRealm(String realmId) {
        AppContext.get().setDefaultRealm(realmId);
    }

    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout) {
        AppContext.get().setRealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration,
                loginDisabled, sessionTimeout);
    }

    /**
     * The same, with registration validation: whether a registration waits for an administrator of
     * the realm, and the longest a waiting request is kept — what AppConfig#withAccountVerification
     * declares in code.
     */
    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout, boolean accountVerification,
                                              AutomaticDeleteVerifiedAccount accountRequestMaxKeep) {
        AppContext.get().setRealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration,
                loginDisabled, sessionTimeout, accountVerification, accountRequestMaxKeep);
    }

    public static void resetRealmConfigOverride(String realmId) {
        AppContext.get().resetRealmConfigOverride(realmId);
    }

    /** Whether T10-rest is installed: without it, no realm is reached by REST, open or not. */
    public static boolean isRestInstalled() {
        return Extensions.restFront().isPresent();
    }

    /** Whether REST clients may reach this realm — RestSupport#restCapable, then T10's screen. */
    public static boolean isRestOpen(String realmId) {
        return AppContext.get().isRestOpen(realmId);
    }

    /**
     * Opens or closes this realm to REST clients; what is set here prevails over the realm's code,
     * restarts included.
     *
     * @throws IllegalArgumentException for a technical realm
     */
    public static void setRestOpen(String realmId, boolean open) {
        AppContext.get().setRestOpen(realmId, open);
    }

    /**
     * The page taking each browser step of this realm's REST clients (RestSupport#handOffPages) —
     * empty for a realm without a class.
     */
    public static Map<HandOffStep, String> handOffPages(String realmId) {
        return getRealmConfig(realmId)
                .map(AppConfig::getRealmClass)
                .map(realmClass -> Definitions.of(realmClass).handOffPages())
                .map(pages -> pages == null ? Map.<HandOffStep, String>of() : Map.copyOf(pages))
                .orElse(Map.of());
    }
}
