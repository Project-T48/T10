package com.projectt48.T10.records;

import com.google.gson.annotations.JsonAdapter;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.ClassTypeAdapter;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.RealmSettingsSupport;
import jakarta.annotation.Nullable;
import org.jetbrains.annotations.Contract;

import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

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

    // The identifier of the class's values (RealmSettingsSupport#configId): applied once per realm and
    // instance, recorded in the configuration history (ConfigHistoryService) — null when none.
    private final @Nullable String configId;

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

    // What stands for the realm next to its name (RealmIcon), null when nothing does.
    private final @Nullable String icon;

    // How its pages look to whoever chose nothing.
    private final RealmDisplay display;

    // What the codes of its new second factors are computed with (OtpAlgorithm).
    private final OtpAlgorithm otpAlgorithm;

    // Whether its sessions outlive a short restart (internal.ServerStart).
    private final boolean sessionKeptOnRestart;

    /**
     * The realm as its class declares it (RealmSettingsSupport) — the one way a realm is declared:
     * the host writes its realm class, T10 builds this. The with…() below are T10's own, to apply
     * what administrators stored and for its tests; a host has nothing to give them to.
     */
    public AppConfig(Class<? extends FullRealmDefinition> realmClass) {
        this(realmClass, declaredBy(realmClass));
    }

    private AppConfig(Class<? extends FullRealmDefinition> realmClass, RealmSettingsSupport declared) {
        this(new Draft(realmClass, declared));
    }

    /** Every value on its way to a configuration: what the constructor checks, and what copy() changes. */
    private static final class Draft {
        private Class<? extends FullRealmDefinition> realmClass;
        private String appName;
        private boolean darkTheme;
        private Map<String, String> translationFiles;
        private boolean allowSelfRegistration;
        private boolean loginDisabled;
        private boolean defaultRealm;
        private CaptchaProvider captchaProvider = CaptchaProvider.NONE;
        private String captchaSiteKey;
        private String captchaSecretKey;
        private boolean technicalRealm;
        private String adminEmail;
        private SessionTimeout sessionTimeout;
        private String configId;
        private boolean verifyNewAccount;
        private AutomaticDeleteVerifiedAccount accountRequestMaxKeep;
        private BlockDuration emergencyLock;
        private @Nullable String instance;
        private @Nullable String icon;
        private RealmDisplay display;
        private OtpAlgorithm otpAlgorithm;
        private boolean sessionKeptOnRestart;
        private Draft(Class<? extends FullRealmDefinition> realmClass, RealmSettingsSupport declared) {
            this.realmClass = realmClass;
            this.appName = declared.appName();
            this.darkTheme = declared.darkTheme();
            this.translationFiles = declared.translationFiles();
            this.allowSelfRegistration = declared.selfRegistrationAllowed();
            this.loginDisabled = !declared.loginAllowed();
            this.defaultRealm = declared.instance() != null;
            CaptchaSettings captcha = declared.captcha();
            if (captcha != null) {
                this.captchaProvider = captcha.provider();
                this.captchaSiteKey = captcha.siteKey();
                this.captchaSecretKey = captcha.secretKey();
            }
            this.technicalRealm = declared.technicalRealm();
            this.adminEmail = declared.adminEmail();
            this.sessionTimeout = declared.sessionTimeout();
            this.configId = declared.configId();
            this.verifyNewAccount = declared.accountVerificationRequired();
            this.accountRequestMaxKeep = declared.accountRequestMaxKeep();
            this.emergencyLock = declared.emergencyLock();
            this.instance = declared.instance();
            this.icon = declared.icon();
            this.display = new RealmDisplay(declared.compactDisplay(), declared.accent());
            this.otpAlgorithm = declared.otpAlgorithm();
            this.sessionKeptOnRestart = declared.sessionKeptOnRestart();
        }

        private Draft(AppConfig from) {
            this.realmClass = from.realmClass;
            this.appName = from.appName;
            this.darkTheme = from.darkTheme;
            this.translationFiles = from.translationFiles;
            this.allowSelfRegistration = from.allowSelfRegistration;
            this.loginDisabled = from.loginDisabled;
            this.defaultRealm = from.defaultRealm;
            this.captchaProvider = from.captchaProvider;
            this.captchaSiteKey = from.captchaSiteKey;
            this.captchaSecretKey = from.captchaSecretKey;
            this.technicalRealm = from.technicalRealm;
            this.adminEmail = from.adminEmail;
            this.sessionTimeout = from.sessionTimeout;
            this.configId = from.configId;
            this.verifyNewAccount = from.verifyNewAccount;
            this.accountRequestMaxKeep = from.accountRequestMaxKeep;
            this.emergencyLock = from.emergencyLock;
            this.instance = from.instance;
            this.icon = from.icon;
            this.display = from.display;
            this.otpAlgorithm = from.otpAlgorithm;
            this.sessionKeptOnRestart = from.sessionKeptOnRestart;
        }
    }

    /** A NEW instance, this one with what {@code change} says — checked as any other. */
    private AppConfig copy(Consumer<Draft> change) {
        Draft draft = new Draft(this);
        change.accept(draft);
        return new AppConfig(draft);
    }

    /** What the class declares; T10's own realm stands for a missing class. */
    private static RealmSettingsSupport declaredBy(Class<? extends FullRealmDefinition> realmClass) {
        if (realmClass == DefaultRealm.class) {
            // Refused before it is instantiated, with the message of the constructor below.
            return new RealmSettingsSupport() {
            };
        }
        return Definitions.of(realmClass == null ? T10.class : realmClass);
    }

    private AppConfig(Draft draft) {
        if (draft.realmClass == DefaultRealm.class) {
            // A placeholder, not a realm (see DefaultRealm): given an AppConfig of its own, "the
            // default realm" would become one more realm, and every page naming none could land on
            // that empty shell.
            throw new IllegalArgumentException("[T10] DefaultRealm is not a realm: it stands for the application's "
                    + "default realm in @AccountRealm. Declare your own realm class.");
        }
        this.realmClass = (draft.realmClass == null) ? T10.class : draft.realmClass;
        this.appName = (draft.appName != null && !draft.appName.isBlank()) ? draft.appName : "T10";
        this.darkTheme = draft.darkTheme;
        this.translationFiles = (draft.translationFiles != null) ? Map.copyOf(draft.translationFiles) : Collections.emptyMap();
        this.technicalRealm = draft.technicalRealm;
        // A technical realm owns no accounts, and the three things that follow from that are
        // enforced here rather than left to the caller to remember: no registration, no login, and
        // never the default realm.
        this.allowSelfRegistration = draft.allowSelfRegistration && !draft.technicalRealm;
        this.loginDisabled = draft.loginDisabled || draft.technicalRealm;
        this.defaultRealm = draft.defaultRealm && !draft.technicalRealm;
        this.captchaProvider = (draft.captchaProvider != null) ? draft.captchaProvider : CaptchaProvider.NONE;
        this.captchaSiteKey = draft.captchaSiteKey;
        this.captchaSecretKey = draft.captchaSecretKey;
        this.adminEmail = (draft.adminEmail != null && !draft.adminEmail.isBlank()) ? draft.adminEmail.trim().toLowerCase(Locale.ROOT) : null;
        // Never null: every read site treats it as a value, and a null here would mean a session
        // with no expiry at all.
        this.sessionTimeout = (draft.sessionTimeout != null) ? draft.sessionTimeout : SessionTimeout.DEFAULT;
        if (draft.configId != null && draft.configId.isBlank()) {
            throw new IllegalArgumentException("[T10] configId() refused on realm " + this.realmClass.getSimpleName()
                    + ": an identifier is never blank. Return null to declare none.");
        }
        this.configId = draft.configId;
        // A technical realm registers nobody, so nothing of its own is ever waiting
        this.verifyNewAccount = draft.verifyNewAccount;
        // Never null: the sweep reads it to decide what to delete, and "no maximum" is not one of
        // the answers this setting may give.
        this.accountRequestMaxKeep = (draft.accountRequestMaxKeep != null) ? draft.accountRequestMaxKeep : AutomaticDeleteVerifiedAccount.DEFAULT;
        if (draft.emergencyLock == BlockDuration.UNBLOCK) {
            throw new IllegalArgumentException("[T10] Emergency lock refused: UNBLOCK locks nothing. "
                    + "Choose a BlockDuration (ONE_HOUR, ONE_DAY…, PERMANENT).");
        }
        this.emergencyLock = (draft.emergencyLock != null) ? draft.emergencyLock : BlockDuration.ONE_DAY;
        this.instance = (draft.instance != null && !draft.technicalRealm) ? T10Instance.requireValid(draft.instance) : null;
        if (draft.icon != null && !draft.icon.isBlank() && !RealmIcon.isStorable(draft.icon)) {
            throw new IllegalArgumentException("[T10] icon() refused on realm " + this.realmClass.getSimpleName()
                    + ": the name of a Font Awesome icon, or the address of an image (a path, or https).");
        }
        this.icon = (draft.icon != null && !draft.icon.isBlank()) ? draft.icon.trim() : null;
        this.display = draft.display;
        // Never null: what a realm that chose nothing asks of an authenticator application.
        this.otpAlgorithm = (draft.otpAlgorithm != null) ? draft.otpAlgorithm : OtpAlgorithm.SHA1;
        this.sessionKeptOnRestart = draft.sessionKeptOnRestart;
    }

    /**
     * Returns a NEW instance (AppConfig is immutable) with this translation-files map — other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withTranslationFiles(Map<String, String> translationFiles) {
        return copy(draft -> draft.translationFiles = translationFiles);
    }

    /** Returns a NEW instance with self-registration disabled — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationDisabled() {
        return copy(draft -> draft.allowSelfRegistration = false);
    }

    /**
     * Returns a NEW instance with self-registration re-enabled — reverse of
     * withSelfRegistrationDisabled(), needed so an admin-editable override (see
     * RealmConfigOverrideService) can toggle this back on after disabling it.
     */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationEnabled() {
        return copy(draft -> draft.allowSelfRegistration = true);
    }

    /**
     * Returns a NEW instance with login fully disabled on this realm — the realm still exists
     * (getRealmId()/getRealmClass() remain usable), but authenticate() always rejects (see
     * RealmLoginDisabledException).
     */
    @Contract(pure = true)
    public AppConfig withLoginDisabled() {
        return copy(draft -> draft.loginDisabled = true);
    }

    /**
     * Returns a NEW instance with login re-enabled — reverse of withLoginDisabled(), needed so an
     * admin-editable override (see RealmConfigOverrideService) can toggle this back on.
     */
    @Contract(pure = true)
    public AppConfig withLoginEnabled() {
        return copy(draft -> draft.loginDisabled = false);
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
        return copy(draft -> {
            draft.defaultRealm = true;
            draft.instance = T10Instance.requireValid(instance);
        });
    }

    /** Returns a NEW instance with a new display name — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withAppName(String appName) {
        return copy(draft -> draft.appName = appName);
    }

    /** Returns a NEW instance with the dark-theme default flipped — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withDarkTheme(boolean darkTheme) {
        return copy(draft -> draft.darkTheme = darkTheme);
    }

    /**
     * Returns a NEW instance with a CAPTCHA gate configured on this realm's anonymous-facing forms
     * (see CaptchaVerifier#forConfig) — other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withCaptcha(CaptchaProvider provider, String siteKey, String secretKey) {
        return copy(draft -> {
            draft.captchaProvider = provider;
            draft.captchaSiteKey = siteKey;
            draft.captchaSecretKey = secretKey;
        });
    }

    /**
     * Returns a NEW instance marked as a purely technical realm — see the technicalRealm field
     * comment.
     */
    @Contract(pure = true)
    public AppConfig withTechnicalRealm() {
        return copy(draft -> draft.technicalRealm = true);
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
        return copy(draft -> draft.adminEmail = adminEmail);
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
        return copy(draft -> draft.sessionTimeout = sessionTimeout);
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
        return copy(draft -> {
            draft.verifyNewAccount = true;
            draft.accountRequestMaxKeep = maxKeep;
        });
    }

    /**
     * Returns a NEW instance that asks for no validation — what a realm does by default — other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAccountVerificationCleared() {
        return copy(draft -> draft.verifyNewAccount = false);
    }

    /**
     * Returns a NEW instance with this longest-kept delay for account requests — other fields
     * unchanged.
     */
    @Contract(pure = true)
    public AppConfig withAccountRequestMaxKeep(AutomaticDeleteVerifiedAccount maxKeep) {
        return copy(draft -> draft.accountRequestMaxKeep = maxKeep);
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
        return copy(draft -> draft.emergencyLock = duration);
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

    /** Returns a NEW instance with this configuration identifier — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withConfigId(@Nullable String configId) {
        return copy(draft -> draft.configId = configId);
    }

    /** The identifier of the class's values (RealmSettingsSupport#configId), null when none. */
    public @Nullable String getConfigId() {
        return configId;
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

    /** Returns a NEW instance with this icon, none for a blank one — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withIcon(@Nullable String icon) {
        return copy(draft -> draft.icon = icon);
    }

    /** Returns a NEW instance with this look — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withDisplay(RealmDisplay display) {
        return copy(draft -> draft.display = display);
    }

    /** How this realm's pages look to whoever chose nothing. */
    public RealmDisplay getDisplay() {
        return display;
    }

    /** Returns a NEW instance whose new second factors use this algorithm — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withOtpAlgorithm(OtpAlgorithm algorithm) {
        return copy(draft -> draft.otpAlgorithm = algorithm);
    }

    /** What a second factor set up from now on uses — never null; those already set up keep theirs. */
    public OtpAlgorithm getOtpAlgorithm() {
        return (otpAlgorithm != null) ? otpAlgorithm : OtpAlgorithm.SHA1;
    }

    /** Returns a NEW instance whose sessions outlive a short restart, or not — other fields unchanged. */
    @Contract(pure = true)
    public AppConfig withSessionKeptOnRestart(boolean kept) {
        return copy(draft -> draft.sessionKeptOnRestart = kept);
    }

    /** Whether a session signed in to this realm outlives a restart of under two minutes. */
    public boolean isSessionKeptOnRestart() {
        return sessionKeptOnRestart;
    }

    /** What stands for the realm next to its name, null when nothing does. */
    public @Nullable String getIcon() {
        return icon;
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

    /** This configuration without its captcha secret: what api.Realms and api.Captcha hand over. */
    public AppConfig withoutSecrets() {
        return captchaSecretKey == null ? this : copy(draft -> draft.captchaSecretKey = null);
    }

    /**
     * Private key used server-side only (CaptchaVerifier#forConfig) — never sent to the browser,
     * null if no captcha is configured.
     */
    public String getCaptchaSecretKey() {
        return captchaSecretKey;
    }
}
