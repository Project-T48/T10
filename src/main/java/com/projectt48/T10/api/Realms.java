package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.DefaultRealmRefusal;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.AdminAuditLogger;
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
        auditRealmSave(realmId);
    }

    public static SessionTimeout getSessionTimeout(String realmId) {
        return AppContext.get().getConfig(realmId).getSessionTimeout();
    }

    public static String getDefaultRealmId() {
        return AppContext.get().getDefaultRealmId();
    }

    /**
     * The rule for what belongs to the whole installation rather than to a realm — the databases,
     * the default realm, the limits the default realm sets for them: changed only from the default
     * realm. Screens of another realm show these read-only; the calls refuse
     * (GlobalSettingRefusedException).
     */
    public static boolean ownsGlobalSettings(String realmId) {
        return AppContext.get().ownsGlobalSettings(realmId);
    }

    /**
     * Whether this realm is declared withDeleteOldConfig(): what administrators store for it is
     * erased at every start — a change made on its screens lasts until the next start only.
     */
    public static boolean isResetAtStart(String realmId) {
        return AppContext.get().isResetAtStart(realmId);
    }

    /**
     * Why the default realm cannot be changed from this realm, empty when it can (only from the
     * default realm, never while the declared default realm is withDeleteOldConfig()).
     */
    public static Optional<DefaultRealmRefusal> defaultRealmRefusal(String fromRealmId) {
        return AppContext.get().defaultRealmRefusal(fromRealmId);
    }

    /** Why this realm cannot become the default realm, empty when it can. */
    public static Optional<DefaultRealmRefusal> refusalAsDefault(String targetRealmId) {
        return AppContext.get().refusalAsDefault(targetRealmId);
    }

    /** The realms that could be the default realm from the next start, the current one included. */
    public static List<String> defaultRealmCandidates() {
        return AppContext.get().defaultRealmCandidates();
    }

    /** The realm chosen to be the default realm from the next start, if one is. */
    public static Optional<String> pendingDefaultRealm() {
        return AppContext.get().pendingDefaultRealm();
    }

    /**
     * Chooses the default realm for the next start of T10 — never now. Choosing the current one
     * cancels a pending choice.
     *
     * @throws com.projectt48.T10.exceptions.GlobalSettingRefusedException when fromRealmId is not
     *         the default realm
     * @throws IllegalStateException when the declared default realm is withDeleteOldConfig(), or the
     *         target cannot be the default realm
     */
    public static void chooseDefaultRealmAtNextStart(String fromRealmId, String targetRealmId) {
        AppContext.get().chooseDefaultRealmAtNextStart(fromRealmId, targetRealmId);
        AdminAuditLogger.record(fromRealmId, "realm.defaultRealm.choose", "nextStart=" + targetRealmId);
    }

    /** Cancels the default realm chosen for the next start (from the default realm only). */
    public static void cancelPendingDefaultRealm(String fromRealmId) {
        Optional<String> pending = AppContext.get().pendingDefaultRealm();
        AppContext.get().cancelPendingDefaultRealm(fromRealmId);
        AdminAuditLogger.record(fromRealmId, "realm.defaultRealm.cancel", "pending=" + pending.orElse("-"));
    }

    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout) {
        AppContext.get().setRealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration,
                loginDisabled, sessionTimeout);
        auditRealmSave(realmId);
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
        auditRealmSave(realmId);
    }

    /** The realm's settings as saved, in the audit trail. */
    private static void auditRealmSave(String realmId) {
        AppConfig saved = AppContext.get().getConfig(realmId);
        AdminAuditLogger.record(realmId, "realm.save", "appName=" + saved.getAppName()
                + ", darkTheme=" + saved.isDarkTheme()
                + ", selfRegistration=" + saved.isSelfRegistrationAllowed()
                + ", loginEnabled=" + saved.isLoginAllowed()
                + ", sessionTimeout=" + saved.getSessionTimeout().getMinutes() + "min"
                + ", accountVerification=" + saved.isAccountVerificationRequired()
                + ", accountRequestMaxKeep=" + saved.getAccountRequestMaxKeep().getMinutes() + "min");
    }

    public static void resetRealmConfigOverride(String realmId) {
        AppContext.get().resetRealmConfigOverride(realmId);
        AdminAuditLogger.record(realmId, "realm.reset", "reverted to the values in code");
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
        AdminAuditLogger.record(realmId, "realm.rest", "restOpen=" + open);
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
