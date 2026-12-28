package com.projectt48.T10.context;

import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.exceptions.GlobalSettingRefusedException;
import com.projectt48.T10.exceptions.OidcVerificationException;
import com.projectt48.T10.enums.DefaultRealmRefusal;
import com.projectt48.T10.service.*;
import com.projectt48.T10.enums.OidcPrompt;

import com.projectt48.T10.spi.CaptchaComponent;
import com.projectt48.T10.spi.Extensions;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.OidcProviderDataBase;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.interfaces.PasswordPolicySupport;
import com.projectt48.T10.policy.EffectivePasswordPolicy;
import com.projectt48.T10.functions.RegistrationStepDeclarations;
import com.projectt48.T10.security.UnguardedServlets;
import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.policy.Password;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.records.OidcDiscovery;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.RealmConfigOverride;
import com.projectt48.T10.records.RealmDisplay;
import com.projectt48.T10.records.RealmIcon;
import com.projectt48.T10.records.RealmIconFile;
import com.projectt48.T10.records.RenewalPolicy;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Global application context (App Scope). */
public class AppContext {

    private static volatile AppContext instance;

    // Central registry of configs by realm (key: realmId String).
    private final Map<String, AppConfig> realmConfigs = Collections.synchronizedMap(new LinkedHashMap<>());
    /** The same, copied at each change rather than at each reading: several per request. */
    private volatile Map<String, AppConfig> allConfigs = Map.of();
    private final Map<Class<? extends FullRealmDefinition>, AppConfig> realmDefinitionConfigs = new ConcurrentHashMap<>();
    private final T10Databases databases;
    private final KeyService keyService;
    private final UserService userService;
    private final AccountVerifiedService userVerifiedService;
    private final com.projectt48.T10.service.RegistrationStepService registrationSteps;
    private final com.projectt48.T10.service.PendingOrderService pendingOrders;
    private final OidcLinkService oidcLinks;
    private final UserSettingService userSetting;
    private final RoleService roleService;
    private final WebAuthnService webAuthnService;
    private final OidcService oidcService;
    private final OidcProviderService oidcProviderService;
    private final DeviceTokenService deviceTokenService;
    // One per database, each on its own tables (DbStore#tables)
    private final Map<DbStore, DatabaseTransferService> databaseTransfers;
    private final UserBlockService userBlockService;
    private final ConnectionCutService connectionCutService;
    private final ApiTokenService apiTokenService;
    // Empty without a captcha component: no realm's captcha applies then (CaptchaComponent)
    private final Optional<CaptchaComponent.Rules> captchaRules;
    private final RealmConfigOverrideService realmConfigOverrideService;
    private final RealmIconFileService realmIconFileService;
    private final PasswordPolicyOverrideService passwordPolicyOverrideService;
    private final SecondFactorRenewalService secondFactorRenewalService;
    private final RestAccessService restAccessService;
    private final SessionRenewalService sessionRenewalService;
    private final DefaultRealmService defaultRealmService;
    private final BootstrapAdminService bootstrapAdminService;
    private final ConfigHistoryService configHistoryService;
    private final com.projectt48.T10.mail.MailService mailService;
    /**
     * Whether the settings stored in the configuration database have been applied to the realms
     * (applyStoredSettings).
     */
    private volatile boolean storedSettingsApplied;
    private boolean applyingStoredSettings;
    /** What the last reading of the stored settings failed on, and when: not tried again at once. */
    private DatabaseAccessException storedSettingsOutage;
    private long storedSettingsOutageAt;
    private static final long STORED_SETTINGS_RETRY_MS = 5_000;
    /**
     * Each realm as its class declared it, before any stored value: what a configId applies, and
     * what the configuration history compares the stored values with.
     */
    private final Map<String, AppConfig> declaredConfigs = new ConcurrentHashMap<>();
    /**
     * The default realm an administrator chose, in force since this start (DefaultRealmService) —
     * null when the code's declaration holds.
     */
    private volatile String chosenDefaultRealm;
    private final String defaultRealmIdOverride;
    private  volatile String defaultRealmIdCache;

    /** Multi-realm constructor on T10's three databases (T10Databases). */
    public AppContext(
            String defaultRealmId,
            Map<String, AppConfig> realmConfigs,
            T10Databases databases,
            KeyService keyService
    ) {
        this.databases = databases;
        this.keyService = keyService;
        this.defaultRealmIdOverride = (defaultRealmId != null && !defaultRealmId.isBlank()) ? defaultRealmId : null;

        DbManager accounts = databases.accounts();
        DbManager vault = databases.vault();
        DbManager configuration = databases.configuration();
        this.realmConfigOverrideService = new RealmConfigOverrideService(configuration);
        this.realmIconFileService = new RealmIconFileService(configuration);
        this.passwordPolicyOverrideService = new PasswordPolicyOverrideService(configuration);
        this.secondFactorRenewalService = new SecondFactorRenewalService(configuration, accounts, vault);
        this.restAccessService = new RestAccessService(configuration);
        this.defaultRealmService = new DefaultRealmService(configuration);
        this.bootstrapAdminService = new BootstrapAdminService(configuration);
        this.configHistoryService = new ConfigHistoryService(configuration);
        this.mailService = new com.projectt48.T10.mail.MailService(configuration, vault);
        this.userService = new UserService(accounts, vault);
        this.userSetting = new UserSettingService(accounts);
        this.userVerifiedService = new AccountVerifiedService(accounts, vault);
        this.registrationSteps = new com.projectt48.T10.service.RegistrationStepService(accounts);
        this.pendingOrders = new com.projectt48.T10.service.PendingOrderService(accounts);
        this.oidcLinks = new OidcLinkService(accounts);
        this.roleService = new RoleService(accounts);
        this.webAuthnService = new WebAuthnService(accounts);
        this.oidcService = new OidcService();
        this.oidcProviderService = new OidcProviderService(configuration, vault);
        this.deviceTokenService = new DeviceTokenService(accounts, vault);
        this.databaseTransfers = Map.of(
                T10Databases.ACCOUNTS, new DatabaseTransferService(accounts),
                T10Databases.VAULT, new DatabaseTransferService(vault),
                T10Databases.CONFIGURATION, new DatabaseTransferService(configuration));
        this.userBlockService = new UserBlockService(accounts);
        this.connectionCutService = new ConnectionCutService(accounts);
        this.apiTokenService = new ApiTokenService(accounts, vault, this.roleService);
        this.sessionRenewalService = new SessionRenewalService(accounts, vault, configuration);
        this.captchaRules = Extensions.captcha().map(component -> component.open(configuration, vault));

        // Registered as any other realm, once every service exists: this constructor is a second
        // way in, and a realm arriving through it must go through the same funnel.
        if (realmConfigs != null) {
            realmConfigs.values().forEach(this::registerAppConfig);
        }
    }

    /**
     * Multi-realm constructor without an explicit defaultRealmId — the default realm is only set if
     * one of the supplied configs carries RealmSettingsSupport#instance().
     */
    public AppContext(
            Map<String, AppConfig> realmConfigs,
            T10Databases databases,
            KeyService keyService
    ) {
        this(null, realmConfigs, databases, keyService);
    }

    public static synchronized void registerRealm(AppConfig config,
                                                  T10Databases databases,
                                                  KeyService keyService) {
        // First call creates the instance.
        if (instance == null) {
            instance = new AppContext(null, new HashMap<>(), databases, keyService);
        } else if (!databases.equals(instance.databases) || keyService != instance.keyService) {
            // Every call after the first silently ignores its own databases/keyService
            LogAPI.warn("AppContext", "[T10] registerRealm() called with databases/keyService different from "
                    + "the ones already in place — ignored: AppContext stays on the first "
                    + "registered configuration. Check the initialization order.");
        }
        // Subsequent calls just add their realm.
        instance.registerAppConfig(config);
    }

    /** Read-only access to the global application context. */
    public static AppContext get() {
        if (instance == null) {
            throw new IllegalStateException("AppContext is not initialized. Check your application startup.");
        }
        return instance;
    }

    /** The mail of the realms that send some — always there, answering that nothing is available without a server. */
    public com.projectt48.T10.mail.MailService getMailService() {
        return mailService;
    }

    public static boolean isInitialized() {
        return instance != null;
    }

    // registerAppConfig and resolveDefaultRealm share the same monitor: without it, a
    // registerAppConfig() nulling the cache to force a re-scan could race with a concurrent
    // resolveDefaultRealm() that's mid-scan on the old config set, which could then overwrite the
    // invalidation with a stale result
    public synchronized void registerAppConfig(AppConfig config) {
        if (config != null && config.getRealmId() != null) {
            if (config.getRealmClass() != null) {
                // Before anything is kept: a step the completion screen cannot show must fail the
                // registration, not lock the realm's accounts out at runtime.
                RegistrationStepDeclarations.check(config.getRealmId(),
                        Definitions.of(config.getRealmClass()).registrationSteps());
            }
            this.declaredConfigs.put(config.getRealmId(), config);
            AppConfig merged;
            if (storedSettingsApplied) {
                // What the class imposes first (configId), then the stored values over it.
                applyDeclaredConfiguration(config);
                merged = mergeRealmOverride(config);
            } else {
                // The code's values until the stored settings can be read (applyStoredSettings).
                merged = config;
            }
            keep(merged);
            if (merged.getRealmClass() != null) {
                // Realms declare their servlet exemptions here, as they register, rather than being
                // polled later: this is the one funnel both init paths go through, so the global
                // list is complete by the time ServletRealmScanner reads it.
                UnguardedServlets.contribute(Definitions.of(merged.getRealmClass()), merged.getRealmId());
            }
        }
    }

    /** Makes this the live configuration of its realm. */
    private void keep(AppConfig merged) {
        synchronized (this.realmConfigs) {
            this.realmConfigs.put(merged.getRealmId(), merged);
            this.allConfigs = Collections.unmodifiableMap(new LinkedHashMap<>(this.realmConfigs));
        }
        if (merged.getRealmClass() != null) {
            this.realmDefinitionConfigs.put(merged.getRealmClass(), merged);
        }
        // No default-realm decision here
        this.defaultRealmIdCache = null;
    }

    /** The realm's stored values just changed: its declaration with them over it becomes live. */
    private void refresh(String realmId) {
        AppConfig declared = declaredConfigs.getOrDefault(realmId, getConfig(realmId));
        keep(mergeRealmOverride(declared));
    }

    /**
     * What the realm's class imposes, decided once the stored values can be read. At the realm's
     * first start in this instance, its values in force are recorded (configId null). A configId
     * never applied to it here replaces what is stored with the class's values — once, recorded in
     * the configuration history with the fields it changed. Anything else: the stored values stand.
     */
    private void applyDeclaredConfiguration(AppConfig declared) {
        if (declared.isTechnicalRealm()) {
            return;
        }
        String realmId = declared.getRealmId();
        String configId = declared.getConfigId();
        String application = RealmRegister.getApplicationName();
        if (!configHistoryService.hasHistory(realmId)) {
            configHistoryService.recordCode(realmId, null, application,
                    ConfigChanges.between(Map.of(), settingsInForce(declared)).list());
        }
        if (configId == null || configHistoryService.wasApplied(realmId, configId)) {
            return;
        }
        Map<String, Object> before = settingsInForce(declared);
        forgetStoredSettings(realmId);
        configHistoryService.recordCode(realmId, configId, application,
                ConfigChanges.between(before, settingsDeclared(declared)).list());
        LogAPI.info("AppContext", "[T10] Realm [" + realmId + "]: configuration " + configId
                + " of its class applied — the values in code replace the stored ones, once"
                + (application != null ? " (application " + application + ")." : "."));
    }

    /**
     * The values this realm has now, by field — the stored ones over its class's: what the
     * configuration history compares before and after a change.
     */
    public synchronized Map<String, Object> settingsInForce(String realmId) {
        applyStoredSettings();
        return settingsInForce(declaredConfigs.getOrDefault(realmId, getConfig(realmId)));
    }

    /** The values this realm has now: the stored ones over its class's — read only, nothing written. */
    private Map<String, Object> settingsInForce(AppConfig declared) {
        String realmId = declared.getRealmId();
        AppConfig realm = realmConfigOverrideService.getOverride(realmId)
                .map(override -> withOverride(declared, override))
                .orElse(declared);
        PasswordPolicySupport password = passwordPolicyOverrideService.load(realmId)
                .filter(override -> !override.isEmpty())
                .<PasswordPolicySupport>map(override -> new EffectivePasswordPolicy(declaredPolicy(declared), override))
                .orElse(declaredPolicy(declared));
        boolean rest = restAccessService.stored(realmId).orElse(declaredRestCapable(declared));
        return settingsOf(realm, password, rest, TransferLimit.maxBytes(realmId),
                sessionRenewalService.stored(realmId).orElse(declaredRenewal(declared)));
    }

    /** The values the realm's class declares. */
    private static Map<String, Object> settingsDeclared(AppConfig declared) {
        return settingsOf(declared, declaredPolicy(declared), declaredRestCapable(declared), TransferLimit.DEFAULT_BYTES,
                declaredRenewal(declared));
    }

    private static PasswordPolicySupport declaredPolicy(AppConfig declared) {
        return declared.getRealmClass() != null ? Definitions.of(declared.getRealmClass()) : new PasswordPolicySupport() {
        };
    }

    /** What a configId replaces, by field — the names the configuration history shows. */
    private static Map<String, Object> settingsOf(AppConfig realm, PasswordPolicySupport password, boolean rest,
                                                  long uploadMaxBytes, RenewalPolicy renewal) {
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("appName", realm.getAppName());
        settings.put("icon", realm.getIcon());
        settings.put("darkTheme", realm.isDarkTheme());
        settings.put("compactDisplay", realm.getDisplay().compact());
        settings.put("accent", realm.getDisplay().accent());
        settings.put("selfRegistration", realm.isSelfRegistrationAllowed());
        settings.put("login", realm.isLoginAllowed());
        settings.put("sessionTimeout", realm.getSessionTimeout());
        settings.put("otpAlgorithm", realm.getOtpAlgorithm());
        settings.put("accountVerification", realm.isAccountVerificationRequired());
        settings.put("accountRequestMaxKeep", realm.getAccountRequestMaxKeep());
        settings.put("password.minLength", Password.effectiveMinLength(password));
        settings.put("password.uppercase", password.passwordRequiresUppercase());
        settings.put("password.lowercase", password.passwordRequiresLowercase());
        settings.put("password.digit", password.passwordRequiresDigit());
        settings.put("password.hashLevel", password.passwordHashLevel());
        settings.put("password.rotation", password.passwordRotation());
        settings.put("rest", rest);
        settings.put("uploadMaxBytes", uploadMaxBytes);
        settings.put("restRenewal", renewal.enabled());
        settings.put("restRenewal.requireOtp", renewal.requireOtp());
        settings.put("restRenewal.days", renewal.days());
        settings.put("restRenewal.idleHours", renewal.idleHours());
        return settings;
    }

    /**
     * Applies the settings administrators stored in the configuration database to every realm
     * registered so far, then to each one as it registers — once, at the first moment the host's
     * database target is known: the end of RealmRegister#register, the last startup observer under
     * Quarkus, the first request, an administrator's first change.
     */
    public void applyStoredSettings() {
        // Read on every request once applied (ServletSecurityFilter): the volatile read alone, no
        // lock.
        if (storedSettingsApplied) {
            return;
        }
        applyStoredSettingsOnce();
    }

    private synchronized void applyStoredSettingsOnce() {
        // What follows asks for the settings itself, on this thread: not again.
        if (storedSettingsApplied || applyingStoredSettings) {
            return;
        }
        if (storedSettingsOutage != null
                && System.currentTimeMillis() - storedSettingsOutageAt < STORED_SETTINGS_RETRY_MS) {
            // Each request waiting its turn for a database out of reach would only pile them up.
            throw storedSettingsOutage;
        }
        applyingStoredSettings = true;
        try {
            settleChosenDefaultRealm();
            for (AppConfig live : List.copyOf(realmConfigs.values())) {
                AppConfig declared = declaredConfigs.getOrDefault(live.getRealmId(), live);
                applyDeclaredConfiguration(declared);
                keep(mergeRealmOverride(declared));
            }
            this.defaultRealmIdCache = null;
            // Only once read: a database silent just then is asked again at the next request, rather than
            // leaving open until a restart what an administrator closed.
            storedSettingsApplied = true;
            storedSettingsOutage = null;
        } catch (DatabaseAccessException outage) {
            storedSettingsOutage = outage;
            storedSettingsOutageAt = System.currentTimeMillis();
            throw outage;
        } finally {
            applyingStoredSettings = false;
        }
    }

    /**
     * The configuration database was just replaced by a restore (PendingRestore): what was read
     * from it is read again — at startup, before the first request in the ordinary case, but a
     * request may have applied the settings first.
     */
    public synchronized void reloadStoredSettings() {
        passwordPolicyOverrideService.forgetCache();
        secondFactorRenewalService.forgetCache();
        realmIconFileService.forgetCache();
        sessionRenewalService.forgetCache();
        storedSettingsApplied = false;
        applyStoredSettingsOnce();
    }

    /** Drops what administrators stored for this realm, for a configId applied: its code decides again. */
    private void forgetStoredSettings(String realmId) {
        realmConfigOverrideService.removeOverride(realmId);
        realmIconFileService.remove(realmId);
        // The password rule an administrator tightened is configuration too, and stored the same
        // way.
        passwordPolicyOverrideService.remove(realmId);
        restAccessService.forget(realmId);
        sessionRenewalService.forget(realmId);
        TransferLimit.forget(realmId);
    }

    /**
     * Merges a persisted admin override (see RealmConfigOverrideService) onto config's
     * appName/darkTheme/allowSelfRegistration/loginDisabled fields, if one exists for
     * this realm — the override wins when present; config is returned unchanged otherwise.
     */
    private AppConfig mergeRealmOverride(AppConfig config) {
        if (config == null) {
            return null;
        }
        // Settled here, the one place both ways in pass at the moment the stored settings apply.
        restAccessService.settle(config.getRealmId(), declaredRestCapable(config));
        sessionRenewalService.settle(config.getRealmId(), declaredRenewal(config));
        Optional<RealmConfigOverride> existing = realmConfigOverrideService.getOverride(config.getRealmId());
        if (existing.isEmpty()) {
            realmConfigOverrideService.setOverride(toOverride(config, config.isDefaultRealm()));
            return config;
        }
        return withOverride(config, existing.get());
    }

    /** config with what an administrator stored over it — nothing read or written. */
    private static AppConfig withOverride(AppConfig config, RealmConfigOverride override) {
        AppConfig merged = config.withAppName(override.appName()).withDarkTheme(override.darkTheme())
                .withDisplay(override.displayOver(config.getDisplay()));
        // A row written before the icon could be set here leaves the code's declaration in place.
        if (override.hasIcon()) {
            merged = merged.withIcon(override.icon());
        }
        merged = override.allowSelfRegistration() ? merged.withSelfRegistrationEnabled() : merged.withSelfRegistrationDisabled();
        merged = override.loginDisabled() ? merged.withLoginDisabled() : merged.withLoginEnabled();
        // Same for the second factor's algorithm: never set here, the code's declaration holds.
        if (override.otpAlgorithm() != null) {
            merged = merged.withOtpAlgorithm(OtpAlgorithm.ofName(override.otpAlgorithm()));
        }
        // Not the default realm: the code declares it, and an administrator's choice applies at a
        // start, for the whole installation (resolveDefaultRealm) — never a flag of each realm's
        // override, which two realms could hold at once, or none.
        // Only when an administrator actually chose one.
        if (override.hasSessionTimeout()) {
            merged = merged.withSessionTimeout(override.sessionTimeout());
        }
        // Same for registration validation: a file written before it could be set here leaves the
        // code's declaration in place.
        if (override.hasAccountRequestMaxKeep()) {
            merged = merged.withAccountRequestMaxKeep(override.accountRequestMaxKeep());
        }
        if (override.hasAccountVerification()) {
            merged = override.isAccountVerificationRequired()
                    ? merged.withAccountVerification(merged.getAccountRequestMaxKeep())
                    : merged.withAccountVerificationCleared();
        }
        return merged;
    }

    /**
     * The default realm: the one an administrator chose for this start, while it is registered and
     * may be (refusalAsDefault) — otherwise the one the code declares with
     * RealmSettingsSupport#instance(). One rule, so there is never none while the code
     * declares one, and never two.
     *
     * @return the default realm, empty if the code declares none
     * @throws IllegalStateException if two distinct configs claim this role in code
     */
    public synchronized Optional<AppConfig> resolveDefaultRealm() {
        String cached = this.defaultRealmIdCache;
        if (cached != null) {
            AppConfig cachedConfig = realmConfigs.get(cached);
            if (cachedConfig != null) {
                return Optional.of(cachedConfig);
            }
        }
        Optional<AppConfig> declared = declaredDefaultRealm();
        String chosen = this.chosenDefaultRealm;
        AppConfig found = declared.orElse(null);
        if (chosen != null && declared.isPresent() && refusalAsDefault(chosen).isEmpty()) {
            found = realmConfigs.get(chosen);
        }
        if (found == null) {
            return Optional.empty();
        }
        this.defaultRealmIdCache = found.getRealmId();
        return Optional.of(found);
    }

    /**
     * The realm the code declares as the default (RealmSettingsSupport#instance()).
     *
     * @throws IllegalStateException if two distinct configs claim this role
     */
    private synchronized Optional<AppConfig> declaredDefaultRealm() {
        AppConfig found = (defaultRealmIdOverride != null) ? realmConfigs.get(defaultRealmIdOverride) : null;

        for (AppConfig config : realmConfigs.values()) {
            if (!config.isDefaultRealm()) {
                continue;
            }
            if (found != null && !found.getRealmId().equals(config.getRealmId())) {
                throw new IllegalStateException(
                        "[T10] Several realms claim to be the default realm (instance()): \""
                                + found.getRealmId() + "\" and \"" + config.getRealmId()
                                + "\". Only one realm can be marked as default.");
            }
            found = config;
        }

        return Optional.ofNullable(found);
    }

    /**
     * Gets a realm's config, falling back to the default realm if the requested key is null, blank,
     * or unknown.
     */
    public @Nonnull AppConfig getConfig(String realmId) {
        AppConfig config = null;
        boolean requestedRealmMissing = false;

        if (realmId != null && !realmId.isBlank()) {
            config = realmConfigs.get(realmId);
            requestedRealmMissing = (config == null);
        }
        if (config == null) {
            AppConfig fallback = resolveDefaultRealm().orElse(null);
            if (fallback != null && requestedRealmMissing) {
                LogAPI.warn("AppContext", "[T10] Unknown realm requested: '" + realmId + "' — falling back to the default realm '" + fallback.getRealmId() + "'.");
            }
            config = fallback;
        }

        if (config == null) {
            throw new IllegalStateException("No AppConfig registered for realm: " + realmId
                    + " — and no default realm declared (a realm class giving an instance()).");
        }

        return config;
    }

    /**
     * Resolves {@link DefaultRealm} — what {@code @AccountRealm} means when it names no realm — to
     * the application's default realm.
     */
    @SuppressWarnings("unchecked")
    public Class<? extends FullRealmDefinition> resolveAnnotationDefaultRealmClass(Class<? extends FullRealmDefinition> realmClass) {
        if (realmClass != DefaultRealm.class) {
            return realmClass;
        }

        // Bound to a variable first: inlined, the wildcard types would not unify.
        var defaultRealmOpt = resolveDefaultRealm();
        if (defaultRealmOpt.isPresent()) {
            return defaultRealmOpt.get().getRealmClass();
        }

        return T10.class;
    }

    /**
     * Strict resolution by RealmDefinition — no silent fallback to a different realm, except
     * DefaultRealm, which is first resolved via {@link #resolveAnnotationDefaultRealmClass}.
     */
    public AppConfig getConfigByRealmClass(Class<? extends FullRealmDefinition> realmClass) {
        Class<? extends FullRealmDefinition> resolvedClass = resolveAnnotationDefaultRealmClass(realmClass);
        AppConfig config = realmDefinitionConfigs.get(resolvedClass);
        if (config == null) {
            throw new IllegalStateException(
                    "No module registered for RealmDefinition [" + resolvedClass.getName() + "]. "
                            + "Did you call .realmDefinition(" + resolvedClass.getSimpleName()
                            + ".class) at the startup of the matching module?"
            );
        }
        return config;
    }

    /** Read-only snapshot of all registered realm configs, in registration order. */
    /** Every realm's live configuration, in registration order — as it is now, unmoved by what changes later. */
    public Map<String, AppConfig> getAllConfigs() {
        return allConfigs;
    }

    public boolean isRealmRegistered(String realmId) {
        return realmConfigs.containsKey(realmId);
    }

    /** One realm's config, read without copying the map — empty when it is not registered. */
    public Optional<AppConfig> findConfig(String realmId) {
        return Optional.ofNullable(realmConfigs.get(realmId));
    }

    /**
     * Default realm id, or null if no config is marked via RealmSettingsSupport#instance() — see
     * {@link #resolveDefaultRealm()}.
     */
    public String getDefaultRealmId() {
        return resolveDefaultRealm().map(AppConfig::getRealmId).orElse(null);
    }

    /**
     * Resolves which realm's captcha configuration a view should use, given its own bound
     * realmConfig and its {@code @AccountRealm.allRealm()} value.
     */
    public AppConfig resolveCaptchaConfig(AppConfig realmConfig, boolean allRealm) {
        // Not synchronized.
        if (!allRealm) {
            return effectiveCaptchaConfig(realmConfig);
        }

        Optional<AppConfig> defaultRealm = resolveDefaultRealm().map(this::effectiveCaptchaConfig);
        if (defaultRealm.isPresent() && defaultRealm.get().hasCaptcha()) {
            return defaultRealm.get();
        }

        Map<String, AppConfig> registered = getAllConfigs();
        for (AppConfig config : registered.values()) {
            AppConfig effective = effectiveCaptchaConfig(config);
            if (effective.getCaptchaProvider() == CaptchaProvider.TURNSTILE) {
                return effective;
            }
        }
        for (AppConfig config : registered.values()) {
            AppConfig effective = effectiveCaptchaConfig(config);
            if (effective.getCaptchaProvider() == CaptchaProvider.ALTCHA) {
                return effective;
            }
        }
        return effectiveCaptchaConfig(realmConfig);
    }

    /**
     * The captcha in front of this realm, as the captcha component settles it (CaptchaComponent):
     * none at all when no component is installed — a captcha nobody can be shown would only lock
     * the forms it stands in front of.
     */
    private AppConfig effectiveCaptchaConfig(AppConfig config) {
        if (config == null) {
            return null;
        }
        return captchaRules.map(rules -> rules.effective(config))
                .orElseGet(() -> config.hasCaptcha() ? config.withCaptcha(CaptchaProvider.NONE, null, null) : config);
    }

    /** Whether a captcha component is installed: without it, no realm's captcha applies. */
    public boolean hasCaptchaComponent() {
        return captchaRules.isPresent();
    }

    /**
     * Admin-facing: sets (upserts) realmId's persisted captcha override — takes effect immediately
     * on the next resolveCaptchaConfig() call, no restart required.
     *
     * @throws IllegalStateException when no captcha component is installed
     */
    public void setCaptchaConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        requireAltchaKeyUnderRule(realmId, provider, secretKey);
        captchaRules.orElseThrow(() -> new IllegalStateException("[T10] No captcha component installed (T10-vaadin):"
                        + " a captcha recorded for realm " + realmId + " would never apply."))
                .store(realmId, provider, siteKey, secretKey);
    }

    /**
     * An ALTCHA key is T10's own HMAC key, chosen by whoever configures it: held to the realm's
     * password rule like any secret typed here. Turnstile's comes from Cloudflare and is left as is.
     *
     * @throws IllegalArgumentException if it falls short of realmId's rule
     */
    static void requireAltchaKeyUnderRule(String realmId, CaptchaProvider provider, String secretKey) {
        if (provider == CaptchaProvider.ALTCHA && !Password.isValid(realmId, secretKey)) {
            throw new IllegalArgumentException("[T10] The ALTCHA secret key of realm " + realmId
                    + " does not satisfy the realm's password rule (" + Password.ruleSummary(Password.policyOf(realmId))
                    + ").");
        }
    }

    /**
     * Admin-facing: removes realmId's persisted captcha override — the realm reverts to its static
     * RealmSettingsSupport#captcha() value.
     */
    public void resetCaptchaConfig(String realmId) {
        captchaRules.ifPresent(rules -> rules.reset(realmId));
    }

    public Optional<CaptchaConfig> getCaptchaConfigOverride(String realmId) {
        return captchaRules.flatMap(rules -> rules.stored(realmId));
    }

    /**
     * Admin-facing: sets (upserts) realmId's persisted appName/darkTheme/allowSelfRegistration/
     * loginDisabled override and immediately refreshes the live registered AppConfig (no restart
     * required) — see RealmConfigOverrideService/mergeRealmOverride.
     */
    public synchronized void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                                     boolean allowSelfRegistration, boolean loginDisabled,
                                                     SessionTimeout sessionTimeout) {
        AppConfig current = getConfig(realmId);
        setRealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, sessionTimeout,
                current.isAccountVerificationRequired(), current.getAccountRequestMaxKeep());
    }

    /**
     * The same, with registration validation: whether a registration waits for an administrator of
     * the realm (RealmSettingsSupport#accountVerificationRequired), and the longest a waiting request is kept.
     */
    public synchronized void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                                     boolean allowSelfRegistration, boolean loginDisabled,
                                                     SessionTimeout sessionTimeout, boolean accountVerification,
                                                     AutomaticDeleteVerifiedAccount accountRequestMaxKeep) {
        applyStoredSettings();
        AppConfig current = getConfig(realmId);
        SessionTimeout effective = (sessionTimeout != null) ? sessionTimeout : current.getSessionTimeout();
        AutomaticDeleteVerifiedAccount maxKeep = (accountRequestMaxKeep != null)
                ? accountRequestMaxKeep : current.getAccountRequestMaxKeep();
        // Their own calls set the icon and the look (setRealmIcon, setRealmDisplay): kept as stored.
        Optional<RealmConfigOverride> stored = realmConfigOverrideService.getOverride(realmId);
        realmConfigOverrideService.setOverride(new RealmConfigOverride(
                realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, current.isDefaultRealm(),
                effective.getMinutes(), RealmConfigOverride.accountVerificationOf(accountVerification),
                (int) maxKeep.getMinutes(),
                stored.map(RealmConfigOverride::icon).orElse(null),
                stored.map(RealmConfigOverride::compactDisplay).orElse(null),
                stored.map(RealmConfigOverride::accent).orElse(null),
                stored.map(RealmConfigOverride::otpAlgorithm).orElse(null)));
        // Live on the registered AppConfig immediately.
        refresh(realmId);
    }

    /**
     * Admin-facing: what stands for this realm next to its name, none for no text — stored over what
     * its class declares, and live at once.
     *
     * @throws IllegalArgumentException for anything RealmIcon#parse refuses
     */
    public synchronized void setRealmIcon(String realmId, @Nullable String icon) {
        applyStoredSettings();
        String value = (icon == null || icon.isBlank()) ? RealmConfigOverride.NO_ICON : icon.trim();
        if (!value.equals(RealmConfigOverride.NO_ICON) && RealmIcon.parse(value).isEmpty()) {
            throw new IllegalArgumentException("[T10] Icon refused on realm " + realmId
                    + ": the name of a Font Awesome icon, or the address of an image (a path, or https).");
        }
        storeIcon(realmId, value);
        realmIconFileService.remove(realmId);
    }

    /**
     * Admin-facing: the image sent for this realm stands for it from now on, in place of whatever
     * did — live at once.
     */
    public synchronized void setRealmIconFile(String realmId, RealmIconFile file) {
        applyStoredSettings();
        getConfig(realmId);
        realmIconFileService.save(realmId, file);
        storeIcon(realmId, file.marker());
    }

    /** What this realm's stored settings call its icon. */
    private void storeIcon(String realmId, String value) {
        realmConfigOverrideService.setOverride(storedOrLive(realmId).withIcon(value));
        refresh(realmId);
    }

    private RealmConfigOverride storedOrLive(String realmId) {
        AppConfig current = getConfig(realmId);
        return realmConfigOverrideService.getOverride(realmId)
                .orElseGet(() -> toOverride(current, current.isDefaultRealm()));
    }

    /**
     * Admin-facing: how this realm's pages look to whoever chose nothing — stored over what its class
     * declares, and live at once.
     */
    public synchronized void setRealmDisplay(String realmId, RealmDisplay display) {
        applyStoredSettings();
        realmConfigOverrideService.setOverride(storedOrLive(realmId).withDisplay(display));
        refresh(realmId);
    }

    /**
     * Admin-facing: what the second factors set up on this realm from now on are computed with — stored
     * over what its class declares, and live at once.
     */
    public synchronized void setOtpAlgorithm(String realmId, OtpAlgorithm algorithm) {
        applyStoredSettings();
        realmConfigOverrideService.setOverride(storedOrLive(realmId).withOtpAlgorithm(algorithm));
        refresh(realmId);
    }

    /**
     * Admin-facing: removes what the panel stored for realmId — its configuration override, the
     * password rule an administrator tightened (PasswordPolicyOverrideService), the REST opening and
     * the upload bound: the realm's class decides again, now.
     */
    public synchronized void resetRealmConfigOverride(String realmId) {
        applyStoredSettings();
        forgetStoredSettings(realmId);
        // The REST opening is read on every call, not at a restart.
        restAccessService.settle(realmId, declaredRestCapable(getConfig(realmId)));
        sessionRenewalService.settle(realmId, declaredRenewal(getConfig(realmId)));
        refresh(realmId);
    }

    /** Whether REST clients may reach this realm (T10-rest): never a technical realm. */
    public boolean isRestOpen(String realmId) {
        applyStoredSettings();
        AppConfig config = realmConfigs.get(realmId);
        return config != null && !config.isTechnicalRealm() && restAccessService.isOpen(realmId);
    }

    /**
     * T10's screen: opens or closes this realm to REST clients — kept over what its code declares,
     * restarts included.
     *
     * @throws IllegalArgumentException for a technical realm, which no client logs into
     */
    public synchronized void setRestOpen(String realmId, boolean open) {
        applyStoredSettings();
        if (getConfig(realmId).isTechnicalRealm()) {
            throw new IllegalArgumentException("[T10] The technical realm [" + realmId
                    + "] cannot be opened to REST clients: login is impossible there.");
        }
        restAccessService.set(realmId, open);
        LogAPI.info("AppContext", "[T10] Realm [" + realmId + "] " + (open ? "opened to" : "closed to")
                + " REST clients.");
    }

    /** What this realm's code says about renewing REST sessions by token — off for a technical realm. */
    private static RenewalPolicy declaredRenewal(AppConfig config) {
        if (config.isTechnicalRealm() || config.getRealmClass() == null) {
            return RenewalPolicy.DISABLED;
        }
        RenewalPolicy declared = Definitions.of(config.getRealmClass()).sessionRenewal();
        return declared != null ? declared : RenewalPolicy.DISABLED;
    }

    /** What this realm's code says about REST — never for a technical realm. */
    private static boolean declaredRestCapable(AppConfig config) {
        return !config.isTechnicalRealm() && config.getRealmClass() != null
                && Definitions.of(config.getRealmClass()).restCapable();
    }

    /**
     * At the start, when the stored settings apply: the default realm an administrator chose for
     * this start becomes the one in force.
     */
    private void settleChosenDefaultRealm() {
        this.chosenDefaultRealm = defaultRealmService.takePending().orElse(null);
        this.defaultRealmIdCache = null;
    }

    /**
     * The rule for what belongs to the whole installation rather than to a realm (the databases,
     * the default realm, the limits the default realm sets for them): changed only from the default
     * realm.
     */
    public boolean ownsGlobalSettings(String realmId) {
        return realmId != null && realmId.equals(getDefaultRealmId());
    }

    /**
     * Refuses a change to what belongs to the whole installation asked from another realm than the
     * default realm.
     *
     * @param what what is refused, for the message
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public void requireGlobalSettingsOwner(String fromRealmId, String what) {
        if (!ownsGlobalSettings(fromRealmId)) {
            throw new GlobalSettingRefusedException(what, fromRealmId, getDefaultRealmId());
        }
    }

    /**
     * Why the default realm cannot be changed from this realm, empty when it can: only from the
     * default realm.
     */
    public synchronized Optional<DefaultRealmRefusal> defaultRealmRefusal(String fromRealmId) {
        applyStoredSettings();
        if (!ownsGlobalSettings(fromRealmId)) {
            return Optional.of(DefaultRealmRefusal.NOT_FROM_DEFAULT_REALM);
        }
        return Optional.empty();
    }

    /**
     * Why this realm cannot become the default realm, empty when it can: a registered realm people
     * log into.
     */
    public synchronized Optional<DefaultRealmRefusal> refusalAsDefault(String targetRealmId) {
        AppConfig target = targetRealmId == null ? null : realmConfigs.get(targetRealmId);
        if (target == null || target.isTechnicalRealm()) {
            return Optional.of(DefaultRealmRefusal.NOT_ELIGIBLE);
        }
        return Optional.empty();
    }

    /** The realms that could be the default realm from the next start, the current one included. */
    public synchronized List<String> defaultRealmCandidates() {
        return realmConfigs.keySet().stream()
                .filter(realmId -> refusalAsDefault(realmId).isEmpty())
                .sorted()
                .toList();
    }

    /** The realm chosen to be the default realm from the next start, if one is. */
    public Optional<String> pendingDefaultRealm() {
        applyStoredSettings();
        return defaultRealmService.pending();
    }

    /**
     * Chooses the default realm for the next start — never now: what the default realm owns (the
     * databases, the installation's settings) does not change hands while T10 runs. Choosing the
     * current default realm cancels a pending choice.
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     * @throws IllegalStateException when the target cannot be the default realm (refusalAsDefault)
     */
    public synchronized void chooseDefaultRealmAtNextStart(String fromRealmId, String targetRealmId) {
        if (defaultRealmRefusal(fromRealmId).isPresent()) {
            throw new GlobalSettingRefusedException("Changing the default realm", fromRealmId,
                    getDefaultRealmId());
        }
        Optional<DefaultRealmRefusal> asDefault = refusalAsDefault(targetRealmId);
        if (asDefault.isPresent()) {
            throw new IllegalStateException("[T10] Realm [" + targetRealmId
                    + "] cannot become the default realm: " + asDefault.get() + ".");
        }
        if (targetRealmId.equals(getDefaultRealmId())) {
            defaultRealmService.cancel();
            return;
        }
        defaultRealmService.choose(targetRealmId);
        LogAPI.info("AppContext", "[T10] Realm [" + targetRealmId
                + "] chosen as the default realm from the next start (asked from [" + fromRealmId + "]).");
    }

    /**
     * Cancels the default realm chosen for the next start.
     *
     * @throws GlobalSettingRefusedException when fromRealmId is not the default realm
     */
    public synchronized void cancelPendingDefaultRealm(String fromRealmId) {
        applyStoredSettings();
        requireGlobalSettingsOwner(fromRealmId, "Changing the default realm");
        defaultRealmService.cancel();
    }

    /**
     * Snapshots config's current effective non-captcha values into a RealmConfigOverride (its
     * defaultRealm bit is only a record: the default realm is DefaultRealmService's, never merged).
     */
    private static RealmConfigOverride toOverride(AppConfig config, boolean defaultRealm) {
        return new RealmConfigOverride(config.getRealmId(), config.getAppName(), config.isDarkTheme(),
                config.isSelfRegistrationAllowed(), !config.isLoginAllowed(), defaultRealm,
                config.getSessionTimeout().getMinutes(),
                RealmConfigOverride.accountVerificationOf(config.isAccountVerificationRequired()),
                (int) config.getAccountRequestMaxKeep().getMinutes(), config.getIcon(),
                config.getDisplay().compact(), config.getDisplay().accent(), config.getOtpAlgorithm().name());
    }

    /** T10's three databases: accounts, vault, configuration. */
    public T10Databases getDatabases() {
        return databases;
    }

    public UserService getUserService() {
        return userService;
    }

    public KeyService getKeyService() {
        return keyService;
    }

    public  UserSettingService getUserSettingService() {
        return userSetting;
    }

    public RoleService getRoleService() {
        return roleService;
    }

    public WebAuthnService getWebAuthnService() {
        return webAuthnService;
    }

    public OidcService getOidcService() {
        return oidcService;
    }

    public DeviceTokenService getDeviceTokenService() {
        return deviceTokenService;
    }

    public UserBlockService getUserBlockService() {
        return userBlockService;
    }

    public ConnectionCutService getConnectionCutService() {
        return connectionCutService;
    }

    /** The renewal lineages of REST sessions, and how long each realm lets them last. */
    public SessionRenewalService getSessionRenewalService() {
        return sessionRenewalService;
    }

    public ApiTokenService getApiTokenService() {
        return apiTokenService;
    }

    /**
     * The password rules administrators added, in the configuration database: reached only once its
     * target is known, so asking for it applies the stored settings first (applyStoredSettings).
     */
    public SecondFactorRenewalService getSecondFactorRenewalService() {
        return secondFactorRenewalService;
    }

    public PasswordPolicyOverrideService getPasswordPolicyOverrideService() {
        applyStoredSettings();
        return passwordPolicyOverrideService;
    }

    /**
     * The address of the installation's auto-created administrator — read once the default realm is
     * settled, which the first address is derived from.
     */
    public BootstrapAdminService getBootstrapAdminService() {
        applyStoredSettings();
        return bootstrapAdminService;
    }

    /** The configuration history: every change of a realm's or the installation's configuration. */
    public ConfigHistoryService getConfigHistoryService() {
        return configHistoryService;
    }

    /** The images sent for the realms — same condition as the password rules. */
    public RealmIconFileService getRealmIconFileService() {
        applyStoredSettings();
        return realmIconFileService;
    }

    /** The realm settings administrators stored — same condition as the password rules. */
    public RealmConfigOverrideService getRealmConfigOverrideService() {
        applyStoredSettings();
        return realmConfigOverrideService;
    }

    /**
     * Backup and H2→PostgreSQL migration of one of T10's databases — see DatabaseTransferService.
     */
    public DatabaseTransferService getDatabaseTransferService(DbStore store) {
        return Objects.requireNonNull(databaseTransfers.get(store), "[T10] Unknown database: " + store);
    }

    /**
     * Registers an OIDC provider for this realm — call at host startup (same time as realm
     * registration) or from an admin flow (see formOidcConnector), before any
     * Oidc.buildOidcAuthorizationUrl()/handleOidcCallback() for this (realmId, providerId).
     */
    public void registerOidcProvider(String realmId, OidcProviderConfig config) {
        if (oidcProviderService.getProvider(realmId, config.providerId()).isPresent()) {
            oidcProviderService.updateProvider(realmId, config);
        } else {
            oidcProviderService.addProvider(realmId, config);
        }
    }

    /**
     * Generic OIDC connector: resolves authorization_endpoint/token_endpoint/jwks_uri via
     * issuerUrl's /.well-known/openid-configuration (see OidcService#discoverProvider) instead of
     * requiring them typed by hand, then registers the result exactly like registerOidcProvider().
     *
     * @throws OidcVerificationException if discovery fails (see
     * OidcService#discoverProvider)
     */
    public void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName, String issuerUrl,
                                                 String clientId, String clientSecret, List<String> scopes,
                                                 boolean requireEmailVerified) {
        registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, OidcPrompt.DEFAULT);
    }

    /**
     * Same as the overload without prompt, with what the provider is asked at each sign-in
     * (OidcPrompt).
     */
    public void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName, String issuerUrl,
                                                 String clientId, String clientSecret, List<String> scopes,
                                                 boolean requireEmailVerified, OidcPrompt prompt) {
        registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, prompt, false);
    }

    /**
     * Same, saying whether signing out of T10 also ends the provider's own session (see
     * OidcProviderConfig#withLogoutAtProvider).
     */
    public void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName, String issuerUrl,
                                                 String clientId, String clientSecret, List<String> scopes,
                                                 boolean requireEmailVerified, OidcPrompt prompt,
                                                 boolean logoutAtProvider) {
        OidcProviderConfig config = getOidcService().discoverProvider(providerId, displayName, issuerUrl, clientId,
                clientSecret, scopes, requireEmailVerified, prompt);
        registerOidcProvider(realmId, config.withLogoutAtProvider(logoutAtProvider));
    }

    /** Providers already asked again in this run — see completeOidcDiscovery. */
    private final Set<String> oidcRediscoveryTried = ConcurrentHashMap.newKeySet();

    /**
     * A provider registered before T10 read what its discovery says beyond the endpoints, completed
     * by asking it again — once per run: an issuer that does not answer is used as before
     * (OidcDiscovery#LEGACY) and asked again at the next start, not at every sign-in.
     */
    public OidcProviderConfig completeOidcDiscovery(String realmId, OidcProviderConfig config) {
        if (config.discovery() != null || !oidcRediscoveryTried.add(realmId + "/" + config.providerId())) {
            return config;
        }
        try {
            OidcDiscovery discovery = getOidcService().rediscover(config);
            oidcProviderService.updateDiscovery(realmId, config.providerId(), discovery);
            LogAPI.info("AppContext", "[T10] OIDC provider " + realmId + "/" + config.providerId()
                    + " discovered again: secret sent as " + discovery.tokenEndpointAuthMethod()
                    + ", ID tokens signed with " + discovery.idTokenSigningAlgorithms() + ".");
            return config.withDiscovery(discovery);
        } catch (RuntimeException unreachable) {
            LogAPI.warn("AppContext", "[T10] OIDC provider " + realmId + "/" + config.providerId()
                    + " could not be discovered again, used as before until the next start: " + unreachable.getMessage());
            return config;
        }
    }

    /**
     * Unregisters an OIDC provider from this realm — deletes its persisted row (see
     * OidcProviderService/OidcProviderDataBase#remove), including its clientSecret vault entry.
     */
    public void unregisterOidcProvider(String realmId, String providerId) {
        oidcProviderService.removeProvider(realmId, providerId);
    }

    public Optional<OidcProviderConfig> getOidcProvider(String realmId, String providerId) {
        return oidcProviderService.getProvider(realmId, providerId);
    }

    /**
     * All OIDC providers registered for this realm — used by login screens to render one button per
     * configured provider (see Oidc#listOidcProviders).
     */
    public List<OidcProviderConfig> getOidcProviders(String realmId) {
        return oidcProviderService.getAllForRealm(realmId);
    }

    /**
     * This realm's OIDC providers whose client secret the vault lost: listed for the administrator
     * to enter it again, never used to sign in.
     */
    public Set<String> getOidcLostSecrets(String realmId) {
        return oidcProviderService.lostSecrets(realmId);
    }

    /** The providers of this realm that may sign somebody in: those whose secret the vault gives. */
    public List<OidcProviderConfig> getUsableOidcProviders(String realmId) {
        return oidcProviderService.listStored(realmId).stream().filter(OidcProviderDataBase.Stored::usable)
                .map(OidcProviderDataBase.Stored::config).toList();
    }

    /** One provider with the state of its secret, read once. */
    public Optional<OidcProviderDataBase.Stored> findOidcProvider(String realmId, String providerId) {
        return oidcProviderService.findStored(realmId, providerId);
    }

    public AccountVerifiedService getAccountVerifiedService() {
        return userVerifiedService;
    }

    /**
     * What a realm asks of an account beyond the account itself — see
     * service.RegistrationStepService.
     */
    public com.projectt48.T10.service.RegistrationStepService getRegistrationStepService() {
        return registrationSteps;
    }

    /**
     * What an account asked to have done at its next connection — see service.PendingOrderService.
     */
    public com.projectt48.T10.service.PendingOrderService getPendingOrderService() {
        return pendingOrders;
    }

    /** Which account of a realm a provider's identity signs in to — see service.OidcLinkService. */
    public OidcLinkService getOidcLinkService() {
        return oidcLinks;
    }
}