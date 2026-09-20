package com.projectt48.T10.records;

import com.google.gson.annotations.JsonAdapter;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.functions.ClassTypeAdapter;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import org.jetbrains.annotations.Contract;

import java.util.Collections;
import java.util.Map;

public final class AppConfig {

    @JsonAdapter(ClassTypeAdapter.class)
    private final Class<? extends FullRealmDefinition> realmClass;


    private final String appName;
    private final boolean darkTheme;

    // Logical key -> translation file path/URL (same format as urlOrFileI18N(), loaded by the
    // same engine). Hosts register their own translation files here, distinct from T10's bundle,
    // read via Prefs.translate(realmId, fileKey, key, session).
    private final Map<String, String> translationFiles;

    private final boolean allowSelfRegistration;

    // Blocks all login on this realm — the realm still exists (getRealmId()/getRealmClass()
    // remain valid) but authenticate() always rejects (see RealmLoginDisabledException).
    // Independent of allowSelfRegistration: a realm can block registration while keeping login
    // open, or vice versa.
    private final boolean loginDisabled;

    // Marks this realm as the application's default realm: the fallback for an unknown realmId, and
    // the realm @AccountRealm resolves to when a page names none (DefaultRealm). An application
    // that registers realms of its own must mark exactly one — startup is refused otherwise
    // (AppLifecycleObserver.requireExplicitDefaultRealm).
    private final boolean defaultRealm;

    // Marks a realm that exists ONLY as a technical fallback (the internal T10 realm — see
    // AccountModuleInitializer#ensureDefaultRealmRegistered): what resolution falls back to before
    // any default realm exists, but it has no users, no admin bootstrap (see
    // AdminAccountBootstrap), and is hidden from every admin-facing realm list/selector. Distinct
    // from loginDisabled: a real host realm can be temporarily login-locked while still owning
    // accounts, whereas a technical realm is never meant to own any.
    private final boolean technicalRealm;

    // Address used for this realm's auto-created administrator (see AdminAccountBootstrap).
    // Host-supplied at registration so a real mailbox can be used instead of the derived
    // admin-<realmId>@t10.local placeholder. That derived form is realm-dependent, so leaving it
    // to the default gives every realm a DIFFERENT global identity — setting the same address on
    // several realms is what lets one person be administrator across all of them: confUser is a
    // single global identity keyed on email, and each realm still keeps its own password (see
    // UserDataBase#linkUserToRealm).
    private final String adminEmail;

    // Idle lifetime of an HTTP session authenticated on this realm (see SessionPolicy, which
    // applies it, and SessionTimeout for why the choices are a closed set). Each realm of a
    // session expires on its own timeout — see RealmIdleExpiry.
    private final SessionTimeout sessionTimeout;

    // CAPTCHA gate for this realm's anonymous-facing forms (see CaptchaVerifier#forConfig).
    // NONE/null keys = no captcha, DisabledCaptchaVerifier always passes — a realm that never
    // calls withCaptcha() must never start rejecting submissions. siteKey is sent to the
    // browser (public, embedded in the widget); secretKey never leaves the server.
    private final CaptchaProvider captchaProvider;
    private final String captchaSiteKey;
    private final String captchaSecretKey;

    // Registration-time directive rather than a setting: "this realm's code is the source of
    // truth". At registration, AppContext#registerAppConfig drops the persisted override
    // (RealmConfigOverrideService) BEFORE merging it, so the values below take effect and a fresh
    // override is seeded from them. See withDeleteOldConfig() for why this exists.
    private final boolean deleteOldConfig;

    // Whether a registration on this realm becomes an account only once somebody validates it (see
    // AccountVerifiedService). False — the default — keeps what a visitor has always seen: the
    // account exists at the end of the form. True means the host confirms the address its own way
    // (a message it sends, a check of its own) and calls Accounts#validateAccountRequest.
    //
    // Independent of the case that never asks: a registration on an address already known on
    // another realm always waits for the owner of that identity, on any realm.
    private final boolean verifyNewAccount;

    // How long a request may be kept in confAccountBlobVerif. Not a retention hint: past this
    // delay the row MUST be gone — the sweep deletes it (AccountRequestPurge) and, until the sweep
    // runs, every read refuses it. Chosen from a closed set for the same reason as SessionTimeout.
    private final AutomaticDeleteVerifiedAccount accountRequestMaxKeep;

    /**
     * The realm and nothing else — every other setting takes its default and is opted into with a
     * wither: {@code new AppConfig(MonRealm.class).withAppName("…").withDarkTheme(true)}.
     * <p>
     * Defaults: appName "T10", light theme, self-registration open, login enabled, not the default
     * realm, no captcha, no technical flag, no admin email, {@link SessionTimeout#DEFAULT}, no
     * validation asked of a registration, {@link AutomaticDeleteVerifiedAccount#DEFAULT} as the
     * longest a request may be kept.
     */
    public AppConfig(Class<? extends FullRealmDefinition> realmClass) {
        this(realmClass, null, false, Collections.emptyMap(), true, false, false, CaptchaProvider.NONE, null, null, false, null, SessionTimeout.DEFAULT, false,
                false, AutomaticDeleteVerifiedAccount.DEFAULT);
    }

    private AppConfig(Class<? extends FullRealmDefinition> realmClass, String appName, boolean darkTheme,
                       Map<String, String> translationFiles, boolean allowSelfRegistration, boolean loginDisabled,
                       boolean defaultRealm, CaptchaProvider captchaProvider, String captchaSiteKey, String captchaSecretKey,
                       boolean technicalRealm, String adminEmail, SessionTimeout sessionTimeout, boolean deleteOldConfig,
                       boolean verifyNewAccount, AutomaticDeleteVerifiedAccount accountRequestMaxKeep) {
        if (realmClass == DefaultRealm.class) {
            // A placeholder, not a realm (see DefaultRealm): given an AppConfig of its own, "the
            // default realm" would become one more realm, and every page naming none could land on
            // that empty shell.
            throw new IllegalArgumentException("[T10] DefaultRealm n'est pas un realm : il désigne le realm "
                    + "par défaut de l'application dans @AccountRealm. Déclarez votre propre classe de realm.");
        }
        this.realmClass = (realmClass == null) ? T10.class : realmClass;
        this.appName = (appName != null && !appName.isBlank()) ? appName : "T10";
        this.darkTheme = darkTheme;
        this.translationFiles = (translationFiles != null) ? Map.copyOf(translationFiles) : Collections.emptyMap();
        this.technicalRealm = technicalRealm;
        // A technical realm owns no accounts, and the three things that follow from that are
        // enforced here rather than left to the caller to remember: no registration, no login, and
        // never the default realm. Chaining them by hand worked, but nothing stopped a realm from
        // being marked technical with login still open — a realm that accepts credentials and has
        // no administrator, which is the worst of both.
        //
        // Enforced in the constructor, so it holds whatever order the withers are called in AND
        // survives a persisted admin override: mergeRealmOverride rebuilds the config through those
        // same withers, so a stored "login enabled" on a technical realm normalises straight back.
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
        // A technical realm registers nobody, so nothing of its own is ever waiting — the value is
        // kept meaningful rather than special-cased, since the sweep reads it for any realm a row
        // names.
        this.verifyNewAccount = verifyNewAccount;
        // Never null: the sweep reads it to decide what to delete, and "no maximum" is not one of
        // the answers this setting may give.
        this.accountRequestMaxKeep = (accountRequestMaxKeep != null) ? accountRequestMaxKeep : AutomaticDeleteVerifiedAccount.DEFAULT;
    }

    /**
     * Returns a NEW instance (AppConfig is immutable) with this translation-files map — other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withTranslationFiles(Map<String, String> translationFiles) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with self-registration disabled — other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationDisabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, false, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with self-registration re-enabled — reverse of
     * withSelfRegistrationDisabled(), needed so an admin-editable override (see
     * RealmConfigOverrideService) can toggle this back on after disabling it. Other fields
     * unchanged.
     */
    @Contract(pure = true)
    public AppConfig withSelfRegistrationEnabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, true, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with login fully disabled on this realm — the realm still exists
     * (getRealmId()/getRealmClass() remain usable), but authenticate() always rejects (see
     * RealmLoginDisabledException). Other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withLoginDisabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, true, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with login re-enabled — reverse of withLoginDisabled(), needed so
     * an admin-editable override (see RealmConfigOverrideService) can toggle this back on. Other
     * fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withLoginEnabled() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, false, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance marked as the host AppContext's default realm — other fields
     * unchanged. See the defaultRealm field comment above for why this must be explicit.
     * AppContext.registerAppConfig() throws IllegalStateException at registration (not here) if
     * two distinct realms both claim default.
     */
    @Contract(pure = true)
    public AppConfig withDefaultRealm() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, true,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with the default-realm flag cleared — reverse of withDefaultRealm(),
     * needed so AppContext#setDefaultRealm can atomically move the flag off the previous default
     * realm before setting it on the new one (see RealmConfigOverrideService). Other fields
     * unchanged.
     */
    @Contract(pure = true)
    public AppConfig withDefaultRealmCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, false,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with a new display name — other fields unchanged. Blank/null falls
     * back to "T10", same rule as the constructor.
     */
    @Contract(pure = true)
    public AppConfig withAppName(String appName) {
        return new AppConfig(this.realmClass, appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with the dark-theme default flipped — other fields unchanged.
     */
    @Contract(pure = true)
    public AppConfig withDarkTheme(boolean darkTheme) {
        return new AppConfig(this.realmClass, this.appName, darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with a CAPTCHA gate configured on this realm's anonymous-facing
     * forms (see CaptchaVerifier#forConfig) — other fields unchanged. provider == NONE (or
     * this method never called) means DisabledCaptchaVerifier, which always passes.
     */
    @Contract(pure = true)
    public AppConfig withCaptcha(CaptchaProvider provider, String siteKey, String secretKey) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                provider, siteKey, secretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance marked as a purely technical realm — see the technicalRealm field
     * comment. Other fields unchanged.
     * <p>
     * A realm that owns no accounts. T10's own internal fallback realm is one; so is a module that
     * ships screens and translations without ever holding a user — its administrators authenticate
     * on a host realm and reach those screens through {@code @AccountRealm(anyRealm = true)}.
     * libertyDbConnect-ui's console realm is exactly that shape, and it is a legitimate one.
     * <p>
     * <b>The marker carries its own consequences</b>, rather than trusting the caller to chain
     * them. On this realm:
     * <ul>
     *   <li>self-registration is off — no account can be created;</li>
     *   <li>login is off — {@code authenticate()} always rejects (RealmLoginDisabledException);</li>
     *   <li>it can never be the default realm — {@code withDefaultRealm()} has no effect here, and
     *       AppContext#setDefaultRealm refuses it from the panel.</li>
     * </ul>
     * They are applied in the constructor, so no order of withers and no persisted admin override
     * can reopen one of them. Add {@code withSelfRegistrationDisabled()} and
     * {@code withLoginDisabled()} alongside if you like — they are now redundant, not wrong.
     * <p>
     * Two further effects, which are the point of the flag: no bootstrap administrator is created
     * for this realm (AdminAccountBootstrap skips it), and it appears in no admin-facing realm list
     * or selector. Marking a realm that DOES hold accounts this way is the mistake to avoid — it
     * would lock its users out and lose it its administrator.
     */
    @Contract(pure = true)
    public AppConfig withTechnicalRealm() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, true, this.adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Whether this realm exists only as a technical fallback and must never own accounts — see
     * the technicalRealm field comment.
     */
    public boolean isTechnicalRealm() {
        return technicalRealm;
    }

    /**
     * Returns a NEW instance whose auto-created administrator uses this address — other fields
     * unchanged. Normalized (trimmed, lowercased) like every other email in T10, since confUser
     * treats it as the unique global identity.
     * <p>
     * THE WAY TO GET ONE ADMINISTRATOR ACROSS SEVERAL REALMS. Without it the address is derived
     * per realm ({@code admin-<realmId>@t10.local}), so every realm produces a DIFFERENT global
     * identity and the same person can never be admin on more than one. Passing the same address
     * to several realms makes them share one confUser identity, admin on each — each realm still
     * keeping its own password, as passwords are per-realm links.
     */
    @Contract(pure = true)
    public AppConfig withAdminEmail(String adminEmail) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, adminEmail, this.sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Host-configured administrator address, or {@code null} when the realm never set one — in
     * which case AdminAccountBootstrap derives its per-realm default.
     */
    public String getAdminEmail() {
        return adminEmail;
    }

    /**
     * Returns a NEW instance with this idle session lifetime — other fields unchanged.
     * <p>
     * Programmatic counterpart of the realm configuration screen's picker: a host that wants a
     * short-lived session on a sensitive realm sets it here at register() time, and an admin can
     * still change it later from the panel (the persisted override wins, see
     * AppContext#mergeRealmOverride). null resets to {@link SessionTimeout#DEFAULT}.
     */
    @Contract(pure = true)
    public AppConfig withSessionTimeout(SessionTimeout sessionTimeout) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, sessionTimeout, this.deleteOldConfig, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /** Never null — see the sessionTimeout field comment. */
    public SessionTimeout getSessionTimeout() {
        return sessionTimeout;
    }

    /**
     * Returns a NEW instance where a registration becomes an account only once validated, kept at
     * most {@code maxKeep} — other fields unchanged.
     * <p>
     * For a realm that confirms the address itself: the visitor is told their account is waiting
     * (see Accounts#registerAccount, which answers with the request rather than an account), the
     * host confirms the address its own way, then calls Accounts#validateAccountRequest. Nothing in
     * T10 sends that confirmation — T10 has no mailer, and inventing one would be a second thing to
     * configure and to get wrong.
     * <p>
     * {@code maxKeep} is not a hint: past that delay the request is deleted, whether it was
     * validated, refused, or never looked at, and it can no longer become an account. null keeps
     * {@link AutomaticDeleteVerifiedAccount#DEFAULT}.
     */
    @Contract(pure = true)
    public AppConfig withAccountVerification(AutomaticDeleteVerifiedAccount maxKeep) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                true, maxKeep);
    }

    /**
     * Returns a NEW instance that asks for no validation — what a realm does by default — other
     * fields unchanged. The delay of {@link #withAccountRequestMaxKeep} still applies: a
     * registration on an address known elsewhere waits for its owner whatever this says, and that
     * request is kept no longer than the delay.
     */
    @Contract(pure = true)
    public AppConfig withAccountVerificationCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                false, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with this longest-kept delay for account requests — other fields
     * unchanged. See the field comment: past it, deletion is not optional.
     */
    @Contract(pure = true)
    public AppConfig withAccountRequestMaxKeep(AutomaticDeleteVerifiedAccount maxKeep) {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, this.deleteOldConfig,
                this.verifyNewAccount, maxKeep);
    }

    /** Whether a registration on this realm waits for a validation — see withAccountVerification(). */
    public boolean isAccountVerificationRequired() {
        return verifyNewAccount;
    }

    /** Never null — the longest an account request may stay in the table. */
    public AutomaticDeleteVerifiedAccount getAccountRequestMaxKeep() {
        return accountRequestMaxKeep;
    }

    /**
     * Returns a NEW instance that DISCARDS this realm's persisted configuration at registration —
     * other fields unchanged.
     * <p>
     * Answers the one trap of the override system: a persisted override always wins over the
     * host's static AppConfig (see AppContext#mergeRealmOverride), and an override is seeded on a
     * realm's very first registration. So changing the startup code afterwards looks like it does
     * nothing — dropping {@code withDefaultRealm()} from the code leaves the realm default,
     * renaming it leaves the old name, and no amount of rebuilding changes that. This wither makes
     * the code win again: the stored override is removed before it can be merged, then re-seeded
     * from these values.
     * <p>
     * <b>It applies on every registration, not once.</b> While this call is in the host's startup
     * code, each boot discards what an administrator changed from the configuration screen for the
     * fields the override carries — appName, dark theme, self-registration, login-disabled,
     * default-realm, session timeout. That is the point (code is the source of truth for this
     * realm), and it is the reason to take it back out once the update it was added for has been
     * applied.
     * <p>
     * Scope: that realm's configuration override, and the password rule an administrator tightened
     * from the panel (PasswordPolicyOverrideStore) — both are "configuration of this realm", and
     * leaving the second behind would bring a realm back renamed but still carrying a rule its code
     * no longer describes. Captcha keys live in a separate store an administrator types secrets
     * into (CaptchaConfigService — reset with {@code Captcha.resetConfig}), and accounts, roles and
     * tokens are data, not configuration; none of them are affected. {@link
     * com.projectt48.T10.api.Realms#resetRealmConfigOverride} is the same erasure as a runtime
     * call, for a host that would rather do it once by hand than declare it.
     */
    @Contract(pure = true)
    public AppConfig withDeleteOldConfig() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, true, this.verifyNewAccount, this.accountRequestMaxKeep);
    }

    /**
     * Returns a NEW instance with the directive consumed — other fields unchanged.
     * <p>
     * AppContext#registerAppConfig calls this on the copy it keeps, and that is not a detail: the
     * admin screens re-register the LIVE config right after writing an override
     * (setRealmConfigOverride, setDefaultRealm), so a live copy that still carried the directive
     * would erase each save the instant it was made — an administrator clicking Save and seeing
     * nothing change. The directive belongs to the host's declaration, and is spent once per
     * registration coming from it.
     */
    @Contract(pure = true)
    public AppConfig withDeleteOldConfigCleared() {
        return new AppConfig(this.realmClass, this.appName, this.darkTheme, this.translationFiles, this.allowSelfRegistration, this.loginDisabled, this.defaultRealm,
                this.captchaProvider, this.captchaSiteKey, this.captchaSecretKey, this.technicalRealm, this.adminEmail, this.sessionTimeout, false, this.verifyNewAccount, this.accountRequestMaxKeep);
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

    /**
     * Whether login is allowed on this realm. False for the default internal T10 realm (see
     * AccountModuleInitializer) — it still exists as an @AccountRealm fallback, but no
     * login/registration is possible there.
     */
    public boolean isLoginAllowed() {
        return !loginDisabled;
    }

    /**
     * Whether this realm was explicitly marked as the host AppContext's default realm via
     * withDefaultRealm(). See the defaultRealm field comment above.
     */
    public boolean isDefaultRealm() {
        return defaultRealm;
    }

    /**
     * CAPTCHA provider configured for this realm (see withCaptcha) — never null, NONE if never
     * configured.
     */
    public CaptchaProvider getCaptchaProvider() {
        return captchaProvider;
    }

    /**
     * Public site key sent to the browser to render the captcha widget — null if no captcha is
     * configured.
     */
    public String getCaptchaSiteKey() {
        return captchaSiteKey;
    }

    /**
     * Private key used server-side only (CaptchaVerifier#forConfig) — never sent to the
     * browser, null if no captcha is configured.
     */
    public String getCaptchaSecretKey() {
        return captchaSecretKey;
    }
}
