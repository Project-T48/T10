package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.security.TabRealm;
import com.projectt48.T10.security.TargetUrlCache;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Realms {
    private Realms() {
    }

    public static Optional<AppConfig> getRealmConfig(String realmId) {
        if (realmId == null || realmId.isBlank() || !AppContext.get().isRealmRegistered(realmId)) {
            return Optional.empty();
        }
        return Optional.of(AppContext.get().getAllConfigs().get(realmId));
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
                .orElseThrow(() -> new IllegalArgumentException("[T10] Realm inconnu : " + realmId));
        TargetUrlCache.saveRequestedRealmClass(session, config.getRealmClass());
        // Chosen on purpose: the tab doing it follows it, whatever it followed before
        TabRealm.choose(session, config.getRealmId());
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
     * declares in code. Applies to registrations filed from now on; one already waiting keeps the
     * agreements it was filed with.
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

    public static AppConfig getCurrentRealmConfig(VaadinSession session) {
        return getCurrentRealmConfig(VaadinSessionBridge.toHttpSession(session));
    }

    public static String getCurrentRealmId(VaadinSession session) {
        return getCurrentRealmId(VaadinSessionBridge.toHttpSession(session));
    }

    public static void setRequestedRealm(String realmId, VaadinSession session) {
        setRequestedRealm(realmId, VaadinSessionBridge.toHttpSession(session));
    }

    public static void setReturnLocation(String realmId, String path, VaadinSession session) {
        setReturnLocation(realmId, path, VaadinSessionBridge.toHttpSession(session));
    }

    public static String consumeReturnLocation(String realmId, VaadinSession session) {
        return consumeReturnLocation(realmId, VaadinSessionBridge.toHttpSession(session));
    }
}
