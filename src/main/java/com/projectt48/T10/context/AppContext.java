package com.projectt48.T10.context;

import com.projectt48.T10.Service.*;
import com.projectt48.T10.enums.OidcPrompt;

import com.projectt48.T10.captcha.CaptchaConfigService;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.DatabaseTransferService;
import com.projectt48.T10.enums.CaptchaProvider;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.PasswordPolicyOverrideStore;
import com.projectt48.T10.security.UnguardedServlets;
import com.projectt48.T10.enums.SessionTimeout;
import com.projectt48.T10.realm.DefaultRealm;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.CaptchaConfig;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.RealmConfigOverride;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Global application context (App Scope). Initialized at startup, immutable at runtime.
 */
public class AppContext {

    private static volatile AppContext instance;

    // Central registry of configs by realm (key: realmId String). Insertion-ordered
    // (LinkedHashMap, not ConcurrentHashMap) — resolveCaptchaConfig()'s allRealm=true fallback
    // needs a deterministic "first realm that declares X" scan, which requires registration
    // order; all mutation goes through registerAppConfig() (synchronized on this), so plain
    // synchronizedMap (atomic per-call, not iteration-safe under concurrent mutation) is enough.
    private final Map<String, AppConfig> realmConfigs = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Map<Class<? extends FullRealmDefinition>, AppConfig> realmDefinitionConfigs = new ConcurrentHashMap<>();
    private final AccountDbManager dbManager;
    private final Key keyService;
    private final User userService;
    private final AccountVerifiedService userVerifiedService;
    private final com.projectt48.T10.Service.RegistrationSteps registrationSteps;
    private final com.projectt48.T10.Service.PendingOrders pendingOrders;
    private final UserSetting userSetting;
    private final RoleService roleService;
    private final WebAuthnService webAuthnService;
    private final OidcService oidcService;
    private final OidcProviderService oidcProviderService;
    private final DeviceTokenService deviceTokenService;
    private final DatabaseTransferService databaseTransferService;
    private final UserBlockService userBlockService;
    private final ApiTokenService apiTokenService;
    private final CaptchaConfigService captchaConfigService;
    private final RealmConfigOverrideService realmConfigOverrideService;
    private final String defaultRealmIdOverride;
    private  volatile String defaultRealmIdCache;

    /**
     * Multi-realm constructor with explicit defaultRealmId.
     */
    public AppContext(
            String defaultRealmId,
            Map<String, AppConfig> realmConfigs,
            AccountDbManager dbManager,
            Key keyService
    ) {
        this.dbManager = dbManager;
        this.keyService = keyService;
        this.defaultRealmIdOverride = (defaultRealmId != null && !defaultRealmId.isBlank()) ? defaultRealmId : null;

        this.realmConfigOverrideService = new RealmConfigOverrideService();

        if (realmConfigs != null && !realmConfigs.isEmpty()) {
            for (AppConfig config : realmConfigs.values()) {
                AppConfig merged = mergeRealmOverride(config);
                this.realmConfigs.put(merged.getRealmId(), merged);
                if (merged.getRealmClass() != null) {
                    this.realmDefinitionConfigs.put(merged.getRealmClass(), merged);
                    // Same contribution as registerAppConfig: this constructor is a second way in,
                    // and a realm arriving through it must declare its exemptions too.
                    UnguardedServlets.contribute(Definitions.of(merged.getRealmClass()), merged.getRealmId());
                }
            }
        }

        this.userService = new User(dbManager);
        this.userSetting = new UserSetting(dbManager);
        this.userVerifiedService = new AccountVerifiedService(dbManager);
        this.registrationSteps = new com.projectt48.T10.Service.RegistrationSteps(dbManager);
        this.pendingOrders = new com.projectt48.T10.Service.PendingOrders(dbManager);
        this.roleService = new RoleService(dbManager);
        this.webAuthnService = new WebAuthnService(dbManager);
        this.oidcService = new OidcService();
        this.oidcProviderService = new OidcProviderService(dbManager);
        this.deviceTokenService = new DeviceTokenService(dbManager);
        this.databaseTransferService = new DatabaseTransferService(dbManager);
        this.userBlockService = new UserBlockService(dbManager);
        this.apiTokenService = new ApiTokenService(dbManager, this.roleService);
        this.captchaConfigService = new CaptchaConfigService(dbManager);
    }

    /**
     * Multi-realm constructor without an explicit defaultRealmId — the default realm is only
     * set if one of the supplied configs carries AppConfig.withDefaultRealm().
     */
    public AppContext(
            Map<String, AppConfig> realmConfigs,
            AccountDbManager dbManager,
            Key keyService
    ) {
        this(null, realmConfigs, dbManager, keyService);
    }

    public static synchronized void registerRealm(AppConfig config,
                                                  AccountDbManager dbManager,
                                                  Key keyService) {
        // First call creates the instance.
        if (instance == null) {
            instance = new AppContext(new HashMap<>(), dbManager, keyService);
        } else if (dbManager != instance.dbManager || keyService != instance.keyService) {
            // Every call after the first silently ignores its own dbManager/keyService — the
            // whole singleton is stuck with whichever won the race to be first. That's easy to
            // hit unintentionally (e.g. T10StartupListener's fallback init racing a host's own
            // .register() call) and gives no signal that a caller's real DB config was dropped.
            LogAPI.warn("AppContext", "[T10] registerRealm() appelé avec un dbManager/keyService différent de "
                    + "celui déjà en place — ignoré : AppContext reste sur la première "
                    + "configuration enregistrée. Vérifiez l'ordre d'initialisation.");
        }
        // Subsequent calls just add their realm.
        instance.registerAppConfig(config);
    }

    /**
     * Read-only access to the global application context.
     */
    public static AppContext get() {
        if (instance == null) {
            throw new IllegalStateException("AppContext n'est pas initialisé. Vérifiez votre démarrage applicatif.");
        }
        return instance;
    }

    public static boolean isInitialized() {
        return instance != null;
    }

    // registerAppConfig and resolveDefaultRealm share the same monitor: without it, a
    // registerAppConfig() nulling the cache to force a re-scan could race with a concurrent
    // resolveDefaultRealm() that's mid-scan on the old config set, which could then overwrite
    // the invalidation with a stale result — silently defeating the "two realms claim default"
    // check below instead of throwing it.
    public synchronized void registerAppConfig(AppConfig config) {
        if (config != null && config.getRealmId() != null) {
            // Declared "my code is the source of truth": drop the stored override BEFORE the merge
            // below, so this registration's own values win and are re-seeded. Without it, a realm
            // that gave up withDefaultRealm() in the host's code stayed default forever — the
            // override kept the old answer and the merge handed it straight back.
            // See AppConfig#withDeleteOldConfig.
            if (config.isDeleteOldConfig()) {
                realmConfigOverrideService.removeOverride(config.getRealmId());
                // The password rule an administrator tightened is configuration too, and stored the
                // same way. "The code is the source of truth for this realm" has to mean the rule
                // as well, or a realm would come back renamed and still carrying a policy its code
                // no longer describes.
                PasswordPolicyOverrideStore.remove(config.getRealmId());
                LogAPI.info("AppContext", "[T10] Realm [" + config.getRealmId() + "] : configuration persistée "
                        + "effacée à l'enregistrement (withDeleteOldConfig) — les valeurs du code font foi.");
            }
            // Persisted admin override (if any) takes priority over the value being registered
            // — see mergeRealmOverride. Also how admin edits (setRealmConfigOverride/
            // setDefaultRealm) take effect immediately: they write to the DB then re-run this.
            AppConfig merged = mergeRealmOverride(config);
            // Spend the directive here: the copy kept below is the one the admin screens
            // re-register after writing an override, and keeping it armed would delete every save
            // as it was made. See AppConfig#withDeleteOldConfigCleared.
            if (merged.isDeleteOldConfig()) {
                merged = merged.withDeleteOldConfigCleared();
            }
            this.realmConfigs.put(merged.getRealmId(), merged);
            if (merged.getRealmClass() != null) {
                this.realmDefinitionConfigs.put(merged.getRealmClass(), merged);
                // Realms declare their servlet exemptions here, as they register, rather than being
                // polled later: this is the one funnel both init paths go through, so the global
                // list is complete by the time ServletRealmScanner reads it. Polling at scan time
                // read whatever happened to be registered by then, which under Quarkus was nothing.
                UnguardedServlets.contribute(Definitions.of(merged.getRealmClass()), merged.getRealmId());
            }
            // No default-realm decision here; just invalidate the memoized cache since configs changed.
            this.defaultRealmIdCache = null;
        }
    }

    /**
     * Merges a persisted admin override (see RealmConfigOverrideService) onto config's
     * appName/darkTheme/allowSelfRegistration/loginDisabled/defaultRealm fields, if one exists
     * for this realm — the override wins when present; config is returned unchanged otherwise.
     * <p>
     * If no override file exists yet for this realm, one is seeded now from config's own current
     * values (same shape as toOverride) — so the file exists from this realm's very first
     * registration onward, ready for an admin to edit, instead of only appearing after their
     * first edit via setRealmConfigOverride/setDefaultRealm. Seeding is a no-op on the merged
     * result: applying a freshly-seeded override back onto config always reproduces config
     * unchanged.
     */
    private AppConfig mergeRealmOverride(AppConfig config) {
        if (config == null) {
            return null;
        }
        Optional<RealmConfigOverride> existing = realmConfigOverrideService.getOverride(config.getRealmId());
        if (existing.isEmpty()) {
            realmConfigOverrideService.setOverride(toOverride(config, config.isDefaultRealm()));
            return config;
        }

        RealmConfigOverride override = existing.get();
        AppConfig merged = config.withAppName(override.appName()).withDarkTheme(override.darkTheme());
        merged = override.allowSelfRegistration() ? merged.withSelfRegistrationEnabled() : merged.withSelfRegistrationDisabled();
        merged = override.loginDisabled() ? merged.withLoginDisabled() : merged.withLoginEnabled();
        merged = override.defaultRealm() ? merged.withDefaultRealm() : merged.withDefaultRealmCleared();
        // Only when an administrator actually chose one. An override file written before this
        // setting existed carries no value, and applying the default on its behalf would silently
        // discard the host's own AppConfig.withSessionTimeout() — which is precisely the bug this
        // guard fixes: the host's setting appeared to do nothing until someone saved the form.
        if (override.hasSessionTimeout()) {
            merged = merged.withSessionTimeout(override.sessionTimeout());
        }
        return merged;
    }

    /**
     * Resolves the default realm by iterating registered configs for the one marked
     * {@link AppConfig#withDefaultRealm()}. Source of truth is the AppConfig itself
     * (immutable), not mutable state here — so the result is independent of registration order.
     *
     * @return the config marked as default, empty if none is
     * @throws IllegalStateException if two distinct configs claim this role
     */
    public synchronized Optional<AppConfig> resolveDefaultRealm() {
        String cached = this.defaultRealmIdCache;
        if (cached != null) {
            AppConfig cachedConfig = realmConfigs.get(cached);
            if (cachedConfig != null) {
                return Optional.of(cachedConfig);
            }
        }

        AppConfig found = (defaultRealmIdOverride != null) ? realmConfigs.get(defaultRealmIdOverride) : null;

        for (AppConfig config : realmConfigs.values()) {
            if (!config.isDefaultRealm()) {
                continue;
            }
            if (found != null && !found.getRealmId().equals(config.getRealmId())) {
                throw new IllegalStateException(
                        "[T10] Plusieurs realms revendiquent d'être le realm par défaut (withDefaultRealm()) : \""
                                + found.getRealmId() + "\" et \"" + config.getRealmId()
                                + "\". Un seul realm peut être marqué par défaut.");
            }
            found = config;
        }

        if (found == null) {
            return Optional.empty();
        }
        this.defaultRealmIdCache = found.getRealmId();
        return Optional.of(found);
    }

    /**
     * Gets a realm's config, falling back to the default realm if the requested key is null,
     * blank, or unknown. A missing default realm is handled at startup
     * (AppLifecycleObserver.requireExplicitDefaultRealm), not here.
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
                LogAPI.warn("AppContext", "[T10] Realm inconnu demandé : '" + realmId + "' — repli sur le realm par défaut '" + fallback.getRealmId() + "'.");
            }
            config = fallback;
        }

        if (config == null) {
            throw new IllegalStateException("Aucune AppConfig enregistrée pour le realm : " + realmId
                    + " — et aucun realm par défaut déclaré (AppConfig.withDefaultRealm()).");
        }

        return config;
    }

    /**
     * Resolves {@link DefaultRealm} — what {@code @AccountRealm} means when it names no realm — to
     * the application's default realm. Any other class, {@link T10} included, is taken at its word.
     * <p>
     * T10.class used to be that placeholder, so asking for T10's own internal realm by class
     * answered with the application's default realm instead: one class, two realms.
     * <p>
     * With no default realm yet (a request served while the application is still registering its
     * realms), resolves to T10's internal realm, the one realm that always exists. An application
     * that registers realms of its own does not start without a default one
     * (AppLifecycleObserver.requireExplicitDefaultRealm), so past startup only T10 running alone
     * gets here.
     */
    @SuppressWarnings("unchecked")
    public Class<? extends FullRealmDefinition> resolveAnnotationDefaultRealmClass(Class<? extends FullRealmDefinition> realmClass) {
        if (realmClass != DefaultRealm.class) {
            return realmClass;
        }

        // On extrait l'Optional pour éviter le conflit des wildcards '?'
        var defaultRealmOpt = resolveDefaultRealm();
        if (defaultRealmOpt.isPresent()) {
            return defaultRealmOpt.get().getRealmClass();
        }

        return T10.class;
    }

    /**
     * Strict resolution by RealmDefinition — no silent fallback to a different realm, except
     * DefaultRealm, which is first resolved via {@link #resolveAnnotationDefaultRealmClass}. Used
     * by @AccountRealm to find the config matching the view's declared RealmDefinition.
     */
    public AppConfig getConfigByRealmClass(Class<? extends FullRealmDefinition> realmClass) {
        Class<? extends FullRealmDefinition> resolvedClass = resolveAnnotationDefaultRealmClass(realmClass);
        AppConfig config = realmDefinitionConfigs.get(resolvedClass);
        if (config == null) {
            throw new IllegalStateException(
                    "Aucun module enregistré pour la RealmDefinition [" + resolvedClass.getName() + "]. "
                            + "Avez-vous appelé .realmDefinition(" + resolvedClass.getSimpleName()
                            + ".class) au démarrage du module correspondant ?"
            );
        }
        return config;
    }

    /**
     * Read-only snapshot of all registered realm configs, in registration order. A snapshot
     * (not a live view) since realmConfigs is a plain synchronizedMap now (see field
     * declaration) — iterating a live view outside this class's monitor would risk
     * ConcurrentModificationException against a racing registerAppConfig().
     */
    public synchronized Map<String, AppConfig> getAllConfigs() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(realmConfigs));
    }


    public boolean isRealmRegistered(String realmId) {
        return realmConfigs.containsKey(realmId);
    }

    /**
     * Default realm id, or null if no config is marked via AppConfig.withDefaultRealm() — see
     * {@link #resolveDefaultRealm()}.
     */
    public String getDefaultRealmId() {
        return resolveDefaultRealm().map(AppConfig::getRealmId).orElse(null);
    }

    /**
     * Resolves which realm's captcha configuration a view should use, given its own bound
     * realmConfig and its {@code @AccountRealm.allRealm()} value. A persisted admin override
     * (see CaptchaConfigService/setCaptchaConfig), if any exists for the realm being considered,
     * always takes precedence over that realm's static AppConfig#withCaptcha() value — see
     * effectiveCaptchaConfig.
     * <p>
     * allRealm=false (a view bound to one specific realm, the common case): realmConfig's own
     * (possibly overridden) captcha setting is used as-is — NONE means no captcha for this view,
     * no fallback.
     * <p>
     * allRealm=true (a view not bound to a single realm, e.g. an admin panel spanning every
     * realm): NONE on realmConfig is ignored; falls back in order to (1) the default realm's
     * config if its captcha isn't NONE, (2) the first registered realm (registration order)
     * with TURNSTILE, (3) the first registered realm with ALTCHA, (4) realmConfig itself
     * (i.e. no captcha) if none of the above found anything.
     * <p>
     * The returned config is meant to be passed identically to both a CaptchaWidget (rendering)
     * and CaptchaVerifier.forConfig (verification) for the same submission — resolving twice
     * independently could pick different realms between render and verify.
     */
    public AppConfig resolveCaptchaConfig(AppConfig realmConfig, boolean allRealm) {
        // Not synchronized. Every navigation and every password login asks this, and it reads the
        // database: behind this context's monitor they all queued, one after the other, for as long as
        // the database took to answer — the whole application, with a pool waiting on connections. Only
        // the scan below reads the registered realms, and it does so from a snapshot.
        if (!allRealm) {
            return effectiveCaptchaConfig(realmConfig);
        }

        Optional<AppConfig> defaultRealm = resolveDefaultRealm().map(this::effectiveCaptchaConfig);
        if (defaultRealm.isPresent() && hasCaptcha(defaultRealm.get())) {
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
     * Merges a persisted admin override (see CaptchaConfigService) onto config's static captcha
     * fields, if one exists for this realm — the override wins when present; config is returned
     * unchanged (same instance) otherwise, so a realm nobody has ever edited via the admin
     * system behaves exactly as before this table existed.
     */
    private AppConfig effectiveCaptchaConfig(AppConfig config) {
        if (config == null) {
            return null;
        }
        return captchaConfigService.getConfig(config.getRealmId())
                .map(override -> config.withCaptcha(override.provider(), override.siteKey(), override.secretKey()))
                .orElse(config);
    }

    private static boolean hasCaptcha(AppConfig config) {
        return config.getCaptchaProvider() != null && config.getCaptchaProvider() != CaptchaProvider.NONE;
    }

    /**
     * Admin-facing: sets (upserts) realmId's persisted captcha override — takes effect
     * immediately on the next resolveCaptchaConfig() call, no restart required. See
     * CaptchaConfigService#setConfig.
     */
    public void setCaptchaConfig(String realmId, CaptchaProvider provider, String siteKey, String secretKey) {
        captchaConfigService.setConfig(realmId, provider, siteKey, secretKey);
    }

    /**
     * Admin-facing: removes realmId's persisted captcha override — the realm reverts to its
     * static AppConfig#withCaptcha() value. See CaptchaConfigService#removeConfig.
     */
    public void resetCaptchaConfig(String realmId) {
        captchaConfigService.removeConfig(realmId);
    }

    public Optional<CaptchaConfig> getCaptchaConfigOverride(String realmId) {
        return captchaConfigService.getConfig(realmId);
    }

    /**
     * Admin-facing: sets (upserts) realmId's persisted appName/darkTheme/allowSelfRegistration/
     * loginDisabled override and immediately refreshes the live registered AppConfig (no
     * restart required) — see RealmConfigOverrideService/mergeRealmOverride. defaultRealm is NOT
     * settable here — it's preserved from realmId's current effective value; see setDefaultRealm
     * for its atomic single-owner handling.
     */
    public synchronized void setRealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                                     boolean allowSelfRegistration, boolean loginDisabled,
                                                     SessionTimeout sessionTimeout) {
        AppConfig current = getConfig(realmId);
        SessionTimeout effective = (sessionTimeout != null) ? sessionTimeout : current.getSessionTimeout();
        realmConfigOverrideService.setOverride(new RealmConfigOverride(
                realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, current.isDefaultRealm(),
                effective.getMinutes()));
        // registerAppConfig re-runs mergeRealmOverride, so the new timeout is live on the
        // registered AppConfig immediately — RealmIdleExpiry reads it on the next request.
        registerAppConfig(current);
    }

    /**
     * Admin-facing: removes what the panel stored for realmId — its configuration override, and the
     * password rule an administrator tightened (PasswordPolicyOverrideStore): the scope
     * AppConfig#withDeleteOldConfig documents, which Realms#resetRealmConfigOverride promised and this
     * did not keep for the password rule.
     * <p>
     * The password rule reverts at once. The other values revert to the host's static AppConfig at next
     * registration only: this does NOT retroactively update the live registered AppConfig — the host
     * would need to re-register this realm (e.g. restart) to see the static value again, since
     * mergeRealmOverride only runs at registration time, not on removal.
     */
    public synchronized void resetRealmConfigOverride(String realmId) {
        realmConfigOverrideService.removeOverride(realmId);
        PasswordPolicyOverrideStore.remove(realmId);
    }

    public Optional<RealmConfigOverride> getRealmConfigOverride(String realmId) {
        return realmConfigOverrideService.getOverride(realmId);
    }

    /**
     * Admin-facing: atomically moves the default-realm flag to realmId, clearing it from
     * whichever realm currently holds it (if any and different) first — see AppConfig's
     * defaultRealm field javadoc for why only one realm may hold it at a time
     * (resolveDefaultRealm() throws otherwise). Both realms' persisted overrides and live
     * registered AppConfig are updated; takes effect immediately, no restart required.
     */
    public synchronized void setDefaultRealm(String realmId) {
        AppConfig target = getConfig(realmId);
        if (target.isTechnicalRealm()) {
            // A technical realm (see AppConfig#isTechnicalRealm) has login disabled and owns no
            // accounts — as default realm it would become the fallback target for every unknown
            // realmId, sending users to a realm nobody can ever authenticate on.
            throw new IllegalArgumentException("[T10] Le realm technique interne [" + realmId
                    + "] ne peut pas être défini comme realm par défaut : la connexion y est impossible.");
        }

        Optional<AppConfig> currentDefault = resolveDefaultRealm();
        if (currentDefault.isPresent() && !currentDefault.get().getRealmId().equals(realmId)) {
            AppConfig previous = currentDefault.get();
            realmConfigOverrideService.setOverride(toOverride(previous, false));
            registerAppConfig(previous);
        }

        AppConfig newDefault = getConfig(realmId);
        realmConfigOverrideService.setOverride(toOverride(newDefault, true));
        registerAppConfig(newDefault);
    }

    /**
     * Snapshots config's current effective non-captcha values into a RealmConfigOverride with
     * defaultRealm forced to the given value — used by setDefaultRealm to flip only that one bit
     * without disturbing whatever appName/darkTheme/etc. the realm already has (whether from a
     * prior admin edit or the host's own static AppConfig).
     */
    private static RealmConfigOverride toOverride(AppConfig config, boolean defaultRealm) {
        return new RealmConfigOverride(config.getRealmId(), config.getAppName(), config.isDarkTheme(),
                config.isSelfRegistrationAllowed(), !config.isLoginAllowed(), defaultRealm,
                config.getSessionTimeout().getMinutes());
    }

    public AccountDbManager getDbManager() {
        return dbManager;
    }

    public User getUserService() {
        return userService;
    }

    public Key getKeyService() {
        return keyService;
    }

    public  UserSetting getUserSettingService() {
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

    public ApiTokenService getApiTokenService() {
        return apiTokenService;
    }

    /** Backup and H2→PostgreSQL migration of T10's data — see DatabaseTransferService. */
    public DatabaseTransferService getDatabaseTransferService() {
        return databaseTransferService;
    }

    /**
     * Registers an OIDC provider for this realm — call at host startup (same time as realm
     * registration) or from an admin flow (see formOidcConnector), before any
     * Oidc.buildOidcAuthorizationUrl()/handleOidcCallback() for this (realmId, providerId).
     * Persisted (see OidcProviderService) — idempotent across restarts: updates the existing
     * row if (realmId, providerId) is already registered, inserts otherwise.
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
     * issuerUrl's /.well-known/openid-configuration (see OidcService#discoverProvider) instead
     * of requiring them typed by hand, then registers the result exactly like
     * registerOidcProvider(). Same call-time requirement (host startup, before any
     * Oidc.buildOidcAuthorizationUrl()/handleOidcCallback() for this realmId/providerId) —
     * this does a blocking network call, it is not meant to run on a request thread.
     *
     * @throws com.projectt48.T10.interfaces.OidcVerificationException if discovery fails (see
     *         OidcService#discoverProvider)
     */
    public void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName, String issuerUrl,
                                                 String clientId, String clientSecret, List<String> scopes,
                                                 boolean requireEmailVerified) {
        registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, OidcPrompt.DEFAULT);
    }

    /** Same as the overload without prompt, with what the provider is asked at each sign-in (OidcPrompt). */
    public void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName, String issuerUrl,
                                                 String clientId, String clientSecret, List<String> scopes,
                                                 boolean requireEmailVerified, OidcPrompt prompt) {
        OidcProviderConfig config = getOidcService().discoverProvider(providerId, displayName, issuerUrl, clientId,
                clientSecret, scopes, requireEmailVerified, prompt);
        registerOidcProvider(realmId, config);
    }

    /**
     * Unregisters an OIDC provider from this realm — deletes its persisted row (see
     * OidcProviderService/OidcProviderDataBase#remove), including its clientSecret vault entry.
     * No-op if (realmId, providerId) isn't registered.
     */
    public void unregisterOidcProvider(String realmId, String providerId) {
        oidcProviderService.removeProvider(realmId, providerId);
    }

    public Optional<OidcProviderConfig> getOidcProvider(String realmId, String providerId) {
        return oidcProviderService.getProvider(realmId, providerId);
    }

    /**
     * All OIDC providers registered for this realm — used by login screens to render one
     * button per configured provider (see Oidc#listOidcProviders).
     */
    public List<OidcProviderConfig> getOidcProviders(String realmId) {
        return oidcProviderService.getAllForRealm(realmId);
    }

    public AccountVerifiedService getUserVerifiedService() {
        return userVerifiedService;
    }

    /** What a realm asks of an account beyond the account itself — see Service.RegistrationSteps. */
    public com.projectt48.T10.Service.RegistrationSteps getRegistrationSteps() {
        return registrationSteps;
    }

    /** What an account asked to have done at its next connection — see Service.PendingOrders. */
    public com.projectt48.T10.Service.PendingOrders getPendingOrders() {
        return pendingOrders;
    }
}