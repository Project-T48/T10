package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.DefaultRealmRefusal;
import com.projectt48.T10.enums.HandOffStep;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.RealmDisplay;
import com.projectt48.T10.records.RealmIcon;
import com.projectt48.T10.internal.RealmIconFile;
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

    /** This realm's configuration as it applies — without the captcha's secret. */
    public static Optional<AppConfig> getRealmConfig(String realmId) {
        if (realmId == null || realmId.isBlank()) {
            return Optional.empty();
        }
        return AppContext.get().findConfig(realmId).map(AppConfig::withoutSecrets);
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
        return TargetUrlCache.displayRequestRealmConfig(session).withoutSecrets();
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
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmConfigOverride(realmId,
                current.getAppName(), current.isDarkTheme(), current.isSelfRegistrationAllowed(),
                !current.isLoginAllowed(), sessionTimeout));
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
     * Why the default realm cannot be changed from this realm, empty when it can (only from the
     * default realm).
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
     * @throws IllegalStateException when the target cannot be the default realm
     */
    public static void chooseDefaultRealmAtNextStart(String fromRealmId, String targetRealmId) {
        changeNextDefaultRealm(() -> AppContext.get().chooseDefaultRealmAtNextStart(fromRealmId, targetRealmId));
    }

    /** Cancels the default realm chosen for the next start (from the default realm only). */
    public static void cancelPendingDefaultRealm(String fromRealmId) {
        changeNextDefaultRealm(() -> AppContext.get().cancelPendingDefaultRealm(fromRealmId));
    }

    /** The default realm of the next start, changed — in the installation's configuration history. */
    private static void changeNextDefaultRealm(Runnable change) {
        String before = AppContext.get().pendingDefaultRealm().orElse(null);
        change.run();
        ConfigHistory.recordInstallation(ConfigChanges.of()
                .field("defaultRealm.nextStart", before, AppContext.get().pendingDefaultRealm().orElse(null)));
    }

    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmConfigOverride(realmId, appName,
                darkTheme, allowSelfRegistration, loginDisabled, sessionTimeout));
    }

    /**
     * The same, with registration validation: whether a registration waits for an administrator of
     * the realm, and the longest a waiting request is kept — what RealmSettingsSupport#accountVerificationRequired
     * declares in code.
     */
    public static void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                              boolean allowSelfRegistration, boolean loginDisabled,
                                              SessionTimeout sessionTimeout, boolean accountVerification,
                                              AutomaticDeleteVerifiedAccount accountRequestMaxKeep) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmConfigOverride(realmId, appName,
                darkTheme, allowSelfRegistration, loginDisabled, sessionTimeout, accountVerification,
                accountRequestMaxKeep));
    }

    /** What stands for this realm next to its name, empty when nothing does. */
    public static Optional<RealmIcon> getRealmIcon(String realmId) {
        Optional<String> icon = getRealmConfig(realmId).map(AppConfig::getIcon);
        if (icon.filter(RealmIcon::namesFile).isPresent()) {
            return AppContext.get().getRealmIconFileService().load(realmId)
                    .map(file -> new RealmIcon(file.dataAddress(), true));
        }
        return icon.flatMap(RealmIcon::parse);
    }

    /** Whether this realm's icon is an image sent from T10's screen. */
    public static boolean hasRealmIconFile(String realmId) {
        return getRealmConfig(realmId).map(AppConfig::getIcon).filter(RealmIcon::namesFile).isPresent();
    }

    /**
     * Replaces what stands for this realm next to its name, none for no text — stored over what its
     * class declares.
     *
     * @throws IllegalArgumentException for anything but the name of a Font Awesome icon or the
     * address of an image (RealmIcon#parse)
     */
    public static void setRealmIcon(String realmId, String icon) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmIcon(realmId, icon));
    }

    /**
     * Replaces how this realm's pages look to whoever chose nothing: the compact look, the accent colour —
     * stored over what its class declares. Its theme is set with the rest (setRealmConfigOverride).
     */
    public static void setRealmDisplay(String realmId, RealmDisplay display) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmDisplay(realmId, display));
    }

    /**
     * Replaces what the second factors set up on this realm from now on are computed with; those already
     * set up keep theirs (Otp#demandRenewalOfRealm has them set up again) — stored over what its class
     * declares.
     */
    public static void setOtpAlgorithm(String realmId, OtpAlgorithm algorithm) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setOtpAlgorithm(realmId, algorithm));
    }

    /**
     * Whether the sessions signed in to this realm outlive a restart of the application, where the container
     * keeps them and the stop lasted under two minutes — stored over what its class declares. Without it, a
     * stop signs everybody out.
     */
    public static void setSessionKeptOnRestart(String realmId, boolean kept) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setSessionKeptOnRestart(realmId, kept));
    }
    /**
     * Makes this image the realm's icon, in place of whatever was.
     *
     * @throws IllegalArgumentException empty, too large, or neither a PNG, a JPEG nor a WebP
     * (RealmIconFile#of)
     */
    public static void setRealmIconFile(String realmId, byte[] content) {
        RealmIconFile file = RealmIconFile.of(content);
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRealmIconFile(realmId, file));
    }

    public static void resetRealmConfigOverride(String realmId) {
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().resetRealmConfigOverride(realmId));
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
        ConfigHistory.changeRealm(realmId, () -> AppContext.get().setRestOpen(realmId, open));
    }

    /**
     * The page taking each browser step of this realm's REST clients (RestSupport#handOffPages) —
     * empty for a realm without a class.
     */
    public static Map<HandOffStep, String> handOffPages(String realmId) {
        return getRealmConfig(realmId)
                .map(AppConfig::getRealmClass)
                .map(Definitions::handOffPagesOf)
                .orElse(Map.of());
    }
}
