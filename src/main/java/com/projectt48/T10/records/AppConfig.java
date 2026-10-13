package com.projectt48.T10.records;

import com.google.gson.annotations.JsonAdapter;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.ClassTypeAdapter;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import jakarta.annotation.Nullable;
import org.jetbrains.annotations.Contract;

import java.util.Collections;
import java.util.Map;

public final class AppConfig {

    @JsonAdapter(ClassTypeAdapter.class)
    private final Class<? extends FullRealmDefinition> realmClass;

    private final String appName;
    private final boolean darkTheme;

    // Logical key -> translation file path/URL (same format as urlOrFileI18N(), loaded by the same
    // engine).
    private final Map<String, String> translationFiles;

    private final boolean allowSelfRegistration;

    // Blocks all login on this realm
    private final boolean loginDisabled;

    // Marks this realm as the application's default realm: the fallback for an unknown realmId, and
    // the realm @AccountRealm resolves to when a page names none (DefaultRealm).
    private final boolean defaultRealm;

    // Marks a realm that exists ONLY as a technical fallback (the internal T10 realm
    private final boolean technicalRealm;

    // Address used for this realm's auto-created administrator (see AdminAccountBootstrap).
    private final String adminEmail;

    // Idle lifetime of an HTTP session authenticated on this realm (see SessionPolicy, which
    // applies it, and SessionTimeout for why the choices are a closed set).
    private final SessionTimeout sessionTimeout;

    // CAPTCHA gate for this realm's anonymous-facing forms (see CaptchaVerifier#forConfig).
    private final CaptchaProvider captchaProvider;
    private final String captchaSiteKey;
    private final String captchaSecretKey;

    // Registration-time directive rather than a setting: "this realm's code is the source of
    // truth".
    private final boolean deleteOldConfig;

    // Whether a registration on this realm becomes an account only once somebody validates it (see
    // AccountVerifiedService).
    private final boolean verifyNewAccount;

    // How long a request may be kept in confAccountBlobVerif.
    private final AutomaticDeleteVerifiedAccount accountRequestMaxKeep;

    // How long the account's holder locks it from Mon compte → Connexions, the emergency lock (see
    // api.Connections#emergencyLock)
    private final BlockDuration emergencyLock;

    // The instance T10 is (T10Instance), named by the realm declared default in the code — and by it
    // only: an administrator who makes another realm the default does not move it.
    private final @Nullable String instance;

    /**
     * The realm and nothing else — every other setting takes its default and is opted into with a
     * wither: {@code new AppConfig(MonRealm.class).withAppName("…").withDarkTheme(true)}.
     */
    public AppConfig(Class<? extends FullRealmDefinition> realmClass) {
        this(realmClass, null, false, Collections.emptyMap(), true, false, false, CaptchaProvider.NONE, null, null, false, null, SessionTimeout.DEFAULT, false,
                false, AutomaticDeleteVerifiedAccount.DEFAULT, BlockDuration.ONE_DAY, null);
    }

    private AppConfig(Class<? extends FullRealmDefinition> realmClass, String appName, boolean darkTheme,
                       Map<String, String> translationFiles, boolean allowSelfRegistration, boolean loginDisabled,
                       boolean defaultRealm, CaptchaProvider captchaProvider, String captchaSiteKey, String captchaSecretKey,
                       boolean technicalRealm, String adminEmail, SessionTimeout sessionTimeout, boolean deleteOldConfig,
                       boolean verifyNewAccount, AutomaticDeleteVerifiedAccount accountRequestMaxKeep,
                       BlockDuration emergencyLock, @Nullable String instance) {
        if (realmClass == DefaultRealm.class) {
            // A placeholder, not a realm (see DefaultRealm): given an AppConfig of its own, "the
            // default realm" would become one more realm, and every page naming none could land on
            // that empty shell.
            throw new IllegalArgumentException("[T10] DefaultRealm is not a realm: it stands for the application's "
                    + "default realm in @AccountRealm. Declare your own realm class.");
        }
        this.realmClass = (realmClass == null) ? T10.class : realmClass;
        this.appName = (appName != null && !appName.isBlank()) ? appName : "T10";
        this.darkTheme = darkTheme;
        this.translationFiles = (translationFiles != null) ? Map.copyOf(translationFiles) : Collections.emptyMap();
        this.technicalRealm = technicalRealm;
        // A technical realm owns no accounts, and the three things that follow from that are
        // enforced here rather than left to the caller to remember: no registration, no login, and
        // never the default realm.
        this.allowSelfRegistration = allowSelfRegistration && !technicalRealm;
        this.loginDisabled = loginDisabled || technicalRealm;
        this.defaultRealm = defaultRealm && !technicalRealm;
        this.captchaProvider = (captchaProvider != null) ? captchaProvider : CaptchaProvider.NONE;
        this.captchaSiteKey = captchaSiteKey;
        this.captchaSecretKey = captchaSecretKey;
        this.adminEmail = (adminEmail != null && !adminEmail.isBlank()) ? adminEmail.trim().toLowerCase() : null;
        // Never null: every read site treats it as a value, and a null here would mean a session
        // with no expiry at all.
        this.sessionTimeout = (sessionTimeout != null) ? sessionTimeout : SessionTimeout.DEFAULT;
        this.deleteOldConfig = deleteOldConfig;
        // A technical realm registers nobody, so nothing of its own is ever waiting
        this.verifyNewAccount = verifyNewAccount;
        // Never null: the sweep reads it to decide what to delete, and "no maximum" is not one of
        // the answers this setting may give.
        this.accountRequestMaxKeep = (accountRequestMaxKeep != null) ? accountRequestMaxKeep : AutomaticDeleteVerifiedAccount.DEFAULT;
        if (emergencyLock == BlockDuration.UNBLOCK) {
            throw new IllegalArgumentException("[T10] Emergency lock refused: UNBLOCK locks nothing. "
                    + "Choose a BlockDuration (ONE_HOUR, ONE_DAY…, PERMANENT).");
        }
        this.emergencyLock = (emergencyLock != null) ? emergencyLock : BlockDuration.ONE_DAY;
        this.instance = (instance != null && !technicalRealm) ? T10Instance.requireValid(instance) : null;
    }

    /**
     * Returns a NEW instance (AppConfig is immutable) with this translation-files map — other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withTranslationFiles(Map<String, String> translationFiles) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /** Returns a NEW instance with self-registration disabled — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationDisabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, false, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with self-registration re-enabled — reverse of
     * withSelfRegistrationDisabled(), needed so an admin-editable override (see
     * RealmConfigOverrideService) can toggle this back on after disabling it.
     */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationEnabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, true, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with login fully disabled on this realm — the realm still exists
     * (getRealmId()/getRealmClass() remain usable), but authenticate() always rejects (see
     * RealmLoginDisabledException).
     */
    @Contract(pure = true)
    public AppConfig withLoginDisabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, true, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with login re-enabled — reverse of withLoginDisabled(), needed so an
     * admin-editable override (see RealmConfigOverrideService) can toggle this back on.
     */
    @Contract(pure = true)
    public AppConfig withLoginEnabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, false, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance marked as the application's default realm, naming T10's instance —
     * other fields unchanged (docs/PLAN-STRUCTURE-BASES.md, decision 41).
     *
     * <p>The instance is mandatory and one per application: one realm is declared default, the others
     * name none. T10 starts when it registers — realms registered before wait — in the folder
     * {@code <T10 root>/<instance>/}, on databases that carry it. Applications that give the same
     * instance are the same T10, sharing its folder and its databases; two deployments of one
     * application that must stay apart read it from their own configuration.
     *
     * @param instance lowercase letters and digits, a letter first, 16 characters at most
     * @throws IllegalArgumentException if it is missing, or not an identifier
     */
    @Contract(pure = true)
    public AppConfig withDefaultRealm(String instance) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, true,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock,
                T10Instance.requireValid(instance));
    }

    /**
     * Returns a NEW instance marked as the default realm, its instance unchanged — T10's own: an
     * administrator's choice of default realm (AppContext#setDefaultRealm). An application declares
     * its default realm with {@link #withDefaultRealm(String)}.
     */
    @Contract(pure = true)
    public AppConfig withDefaultRealmMarked() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, true,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with the default-realm flag cleared, its instance unchanged — reverse
     * of withDefaultRealmMarked(), needed so AppContext#setDefaultRealm can atomically move the flag
     * off the previous default realm before setting it on the new one (see
     * RealmConfigOverrideService).
     */
    @Contract(pure = true)
    public AppConfig withDefaultRealmCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, false,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /** Returns a NEW instance with a new display name — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withAppName(String appName) {
        return new AppConfig(this.realmClass, appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /** Returns a NEW instance with the dark-theme default flipped — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withDarkTheme(boolean darkTheme) {
        return new AppConfig(this.realmClass, this.appName, darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with a CAPTCHA gate configured on this realm's anonymous-facing forms
     * (see CaptchaVerifier#forConfig) — other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withCaptcha(CaptchaProvider provider, String siteKey, String secretKey) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                provider, siteKey, secretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance marked as a purely technical realm — see the technicalRealm field
     * comment.
     */
    @Contract(pure = true)
    public AppConfig withTechnicalRealm() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, true, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Whether this realm exists only as a technical fallback and must never own accounts — see the
     * technicalRealm field comment.
     */
    public boolean isTechnicalRealm() {
        return technicalRealm;
    }

    /**
     * Returns a NEW instance whose auto-created administrator uses this address — other fields
     * unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAdminEmail(String adminEmail) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Host-configured administrator address, or {@code null} when the realm never set one — in
     * which case AdminAccountBootstrap derives its per-realm default.
     */
    public String getAdminEmail() {
        return adminEmail;
    }

    /** Returns a NEW instance with this idle session lifetime — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withSessionTimeout(SessionTimeout sessionTimeout) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /** Never null — see the sessionTimeout field comment. */
    public SessionTimeout getSessionTimeout() {
        return sessionTimeout;
    }

    /**
     * Returns a NEW instance where a registration becomes an account only once validated, kept at
     * most {@code maxKeep} — other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAccountVerification(AutomaticDeleteVerifiedAccount maxKeep) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                true, maxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance that asks for no validation — what a realm does by default — other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAccountVerificationCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                false, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Returns a NEW instance with this longest-kept delay for account requests — other fields
     * unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAccountRequestMaxKeep(AutomaticDeleteVerifiedAccount maxKeep) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                this.verifyNewAccount, maxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Whether a registration on this realm waits for a validation — see withAccountVerification().
     */
    public boolean isAccountVerificationRequired() {
        return verifyNewAccount;
    }

    /**
     * Returns a NEW instance whose emergency lock (Mon compte → Connexions) blocks the account for
     * {@code duration} — {@link BlockDuration#ONE_DAY} when never set — other fields unchanged.
     *
     * @throws IllegalArgumentException for {@link BlockDuration#UNBLOCK}, which would lock nothing
     */
    @Contract(pure = true)
    public AppConfig withEmergencyLock(BlockDuration duration) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                this.verifyNewAccount, this.accountRequestMaxKeep, duration, this.instance);
    }

    /**
     * How long the emergency lock blocks the account — never null, nor UNBLOCK: a copy restored
     * from an older version, without it, reads the default.
     */
    public BlockDuration getEmergencyLock() {
        return (emergencyLock != null) ? emergencyLock : BlockDuration.ONE_DAY;
    }

    /** Never null — the longest an account request may stay in the table. */
    public AutomaticDeleteVerifiedAccount getAccountRequestMaxKeep() {
        return accountRequestMaxKeep;
    }

    /**
     * Returns a NEW instance that DISCARDS this realm's persisted configuration at registration —
     * other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withDeleteOldConfig() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, true, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /** Returns a NEW instance with the directive consumed — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withDeleteOldConfigCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, false, this.verifyNewAccount, this.accountRequestMaxKeep, this.emergencyLock, this.instance);
    }

    /**
     * Whether registration must drop this realm's persisted override before merging it — see
     * {@link #withDeleteOldConfig()}.
     */
    public boolean isDeleteOldConfig() {
        return deleteOldConfig;
    }

    /**
     * Realm identifier — derived from realmClass via RealmDefinitions (cached, collision-guarded),
     * never stored separately to avoid desync.
     */
    public String getRealmId() {
        return Definitions.idOf(realmClass);
    }

    public Class<? extends FullRealmDefinition> getRealmClass() {
        return realmClass;
    }

    public String getAppName() {
        return appName;
    }

    public boolean isDarkTheme() {
        return darkTheme;
    }

    public Map<String, String> getTranslationFiles() {
        return translationFiles;
    }

    public boolean isSelfRegistrationAllowed() {
        return allowSelfRegistration;
    }

    /** Whether login is allowed on this realm. */
    public boolean isLoginAllowed() {
        return !loginDisabled;
    }

    /**
     * Whether this realm is the application's default realm: declared with withDefaultRealm(String),
     * or chosen by an administrator since.
     */
    public boolean isDefaultRealm() {
        return defaultRealm;
    }

    /**
     * The instance this realm names — the realm declared default in the code (withDefaultRealm(String)),
     * null for every other.
     */
    public @Nullable String getInstance() {
        return instance;
    }

    /**
     * CAPTCHA provider configured for this realm (see withCaptcha) — never null, NONE if never
     * configured.
     */
    public CaptchaProvider getCaptchaProvider() {
        return captchaProvider;
    }

    /** Whether a captcha stands in front of this realm: a provider other than NONE. */
    public boolean hasCaptcha() {
        return captchaProvider != CaptchaProvider.NONE;
    }

    /**
     * Public site key sent to the browser to render the captcha widget — null if no captcha is
     * configured.
     */
    public String getCaptchaSiteKey() {
        return captchaSiteKey;
    }

    /**
     * Private key used server-side only (CaptchaVerifier#forConfig) — never sent to the browser,
     * null if no captcha is configured.
     */
    public String getCaptchaSecretKey() {
        return captchaSecretKey;
    }
}
