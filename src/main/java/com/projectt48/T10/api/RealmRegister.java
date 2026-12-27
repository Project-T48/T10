package com.projectt48.T10.api;

import com.projectt48.T10.mail.MailSeed;
import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.KeyServerSupport;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.KeyServerHealth;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.T10.records.T10DbTargets;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.logFacility.LogAPI;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Public entry point of the T10 module: {@link #register()} makes the realms declared (their classes)
 * known to T10, and the
 * application runs its own server.
 */
public class RealmRegister {

    private static final List<RealmRegister> PENDING = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean defaultRealmRegistered = new AtomicBoolean(false);
    private static volatile RealmRegister instance;

    private final Map<String, AppConfig> realmConfigs = new HashMap<>();
    private static volatile T10DbTargets dbTargets = null;
    private static volatile Boolean lostSecretRepairSeed = null;
    private static volatile String applicationName = null;
    private static volatile KeyServerSupport keyServerSupport = null;
    private final List<AppConfig> declared = new ArrayList<>();

    // Auto-registers T10's internal realm when the class loads
    static {
        ensureDefaultRealmRegistered();

    }

    private static void ensureDefaultRealmRegistered() {
        if (defaultRealmRegistered.compareAndSet(false, true)) {
            RealmRegister defaultInit = new RealmRegister();
            // Internal T10 realm: the one realm that always exists, which resolution falls back to
            // before the application has declared its default realm
            AppConfig defaultConfig = new AppConfig(T10.class).withTechnicalRealm();
            defaultInit.realmConfigs.put(defaultConfig.getRealmId(), defaultConfig);

            PENDING.add(defaultInit);
            instance = defaultInit;
            LogAPI.info("RealmRegister", "[T10] T10 internal realm registered automatically.");
        }
    }

    // --- Getters & fluent setters ---
    public static RealmRegister getInstance() {
        return instance;
    }

    public static List<RealmRegister> getPending() {
        return PENDING;
    }

    public Map<String, AppConfig> getRealmConfigs() {
        return realmConfigs;
    }

    /**
     * Whether T10 repairs the rows naming a secret its vault lost (docs/04-EXPLOITATION.md): an
     * account's password or second factor, an OIDC provider's secret, a captcha key marked lost; a
     * rescue key, a trusted device, an API token, a request waiting deleted. Off unless said here.
     * A seed: recorded at the first start that finds nothing recorded, then the DevCenter's
     * « Current database system » screen alone changes it.
     */
    public RealmRegister repairLostSecrets(boolean enabled) {
        synchronized (RealmRegister.class) {
            RealmRegister.lostSecretRepairSeed = enabled;
        }
        return this;
    }

    /** What the application's code said of the repair of lost secrets — null when it said nothing. */
    public static Boolean getLostSecretRepairSeed() {
        synchronized (RealmRegister.class) {
            return lostSecretRepairSeed;
        }
    }

    /**
     * Declares a realm by its class, which carries everything it starts with (RealmSettingsSupport).
     * One call per realm, as many as the application has; the one whose class gives an instance()
     * is the default realm.
     */
    public RealmRegister realm(Class<? extends FullRealmDefinition> realmClass) {
        AppConfig config = new AppConfig(Objects.requireNonNull(realmClass, "realmClass"));
        this.declared.removeIf(existing -> existing.getRealmId().equals(config.getRealmId()));
        this.declared.add(config);
        return this;
    }

    /** Declares these realms, in this order — see {@link #realm(Class)}. */
    @SafeVarargs
    public final RealmRegister realms(Class<? extends FullRealmDefinition>... realmClasses) {
        for (Class<? extends FullRealmDefinition> realmClass : realmClasses) {
            realm(realmClass);
        }
        return this;
    }

    /**
     * What the default realm declares for the whole application, taken before anything of T10's
     * opens: where the databases are, and its name in the configuration history.
     */
    static void takeFromDefaultRealm(FullRealmDefinition definition) {
        T10DbTargets targets = definition.databases();
        String name = definition.application();
        // Locks on the class, not the instance, as the getters below guard the same static fields
        synchronized (RealmRegister.class) {
            RealmRegister.dbTargets = targets;
            RealmRegister.applicationName = (name == null || name.isBlank()) ? null : name.strip();
            RealmRegister.keyServerSupport = definition instanceof KeyServerSupport support ? support : null;
        }
    }

    /** The key server the default realm gives (KeyServerSupport#keyServer), null when none. */
    public static KeyServerSettings getKeyServerSeed() {
        KeyServerSupport support = keyServerSupport;
        return support == null ? null : support.keyServer();
    }

    /** What the application says of the key server it carries, null when nothing. */
    public static KeyServerHealth getKeyServerHealth() {
        KeyServerSupport support = keyServerSupport;
        return support == null ? null : support.keyServerHealth();
    }

    /** The name the default realm gives the application (application()), null when none. */
    public static String getApplicationName() {
        synchronized (RealmRegister.class) {
            return applicationName;
        }
    }

    /** Where the default realm puts T10's databases (databases()) — none given when it said nothing. */
    public static T10DbTargets getDbTargets() {
        synchronized (RealmRegister.class) {
            return dbTargets != null ? dbTargets : T10DbTargets.none();
        }
    }

    /** The application and its databases are one, as its instance is: said by the default realm. */
    private static void refuseDefaultRealmDeclarations(AppConfig config) {
        FullRealmDefinition definition = Definitions.of(config.getRealmClass());
        if (definition.application() != null || definition.databases() != null) {
            throw new IllegalStateException("[T10] Realm " + config.getRealmId() + " refused: application() and "
                    + "databases() belong to the default realm, the one giving instance() — the other realm "
                    + "classes return null.");
        }
        if (definition instanceof KeyServerSupport) {
            throw new IllegalStateException("[T10] Realm " + config.getRealmId() + " refused: KeyServerSupport belongs to "
                    + "the default realm, the one giving instance() — the vault is the whole installation's.");
        }
    }

    /** The realms this call declares — T10's own realm when it declares none. */
    private List<AppConfig> declared() {
        if (this.declared.isEmpty()) {
            // Same fallback realm as ensureDefaultRealmRegistered() above.
            return List.of(new AppConfig(T10.class).withTechnicalRealm());
        }
        return List.copyOf(this.declared);
    }

    /** Internal dedup for the PENDING list — avoids adding the same RealmDefinition twice. */
    private synchronized void registerRealmConfigsInternal(List<AppConfig> configs) {
        boolean added = false;
        for (AppConfig config : configs) {
            String realmId = config.getRealmId();
            boolean alreadyPending = PENDING.stream()
                    .anyMatch(init -> init.getRealmConfigs().containsKey(realmId));
            if (alreadyPending) {
                LogAPI.info("RealmRegister", "[T10] Realm already registered in PENDING: " + realmId + " (duplicate ignored).");
                continue;
            }
            this.realmConfigs.put(realmId, config);
            added = true;
            LogAPI.info("RealmRegister", "[T10] Realm registered: " + realmId + " (RealmDefinition: " + config.getRealmClass().getSimpleName() + ")");
        }
        if (added && !PENDING.contains(this)) {
            PENDING.add(this);
            instance = this;
        }
    }

    // ===== Registration =====

    /**
     * Registers the realms declared. T10 starts when its default realm registers — the one whose
     * class gives an instance(), which names T10's instance: a realm registered before it waits,
     * whatever the order.
     *
     * @throws IllegalStateException if two realms are declared default, the instance is refused, or
     *                               another realm declares what the default realm alone declares
     */
    public void register() {
        List<AppConfig> declared = declared();
        List<String> defaults = declared.stream()
                .filter(config -> config.getInstance() != null)
                .map(AppConfig::getRealmId)
                .toList();
        if (defaults.size() > 1) {
            throw new IllegalStateException("[T10] Realms " + defaults + " refused: each gives an instance(). One "
                    + "application, one default realm, one instance — the other realm classes return null.");
        }
        for (AppConfig config : declared) {
            if (config.getInstance() == null) {
                refuseDefaultRealmDeclarations(config);
                continue;
            }
            String other = PENDING.stream()
                    .flatMap(module -> module.getRealmConfigs().values().stream())
                    .filter(pending -> pending.getInstance() != null && !pending.getRealmId().equals(config.getRealmId()))
                    .map(AppConfig::getRealmId)
                    .findFirst().orElse(null);
            if (other != null) {
                throw new IllegalStateException("[T10] Realm " + config.getRealmId() + " refused: realm " + other
                        + " is already declared default. One application, one default realm, one instance — the "
                        + "other realm classes return null from instance().");
            }
            // Before anything of T10's is read or written: its folder is the instance's.
            T10Instance.give(config.getInstance());
            takeFromDefaultRealm(Definitions.of(config.getRealmClass()));
        }
        registerRealmConfigsInternal(declared);
        if (!T10Instance.isGiven()) {
            LogAPI.info("RealmRegister", "[T10] Realm(s) " + declared.stream().map(AppConfig::getRealmId).toList()
                    + " wait: T10 starts when its default realm registers, the one whose class gives an instance().");
            return;
        }
        AppLifecycleObserver.persistRealmConfigs(PENDING);

        try {
            if (!AppContext.isInitialized()) {
                AppLifecycleObserver.initialize();
            } else if (!this.realmConfigs.isEmpty()) {

                T10Databases databases = AppContext.get().getDatabases();
                KeyService keyService = AppContext.get().getKeyService();
                for (AppConfig config : this.realmConfigs.values()) {
                    AppContext.registerRealm(config, databases, keyService);
                }
                AdminAccountBootstrap.ensureAdminAccounts();
            }
            // The default realm has said where the databases are by now: what administrators stored
            // may be read (AppContext#applyStoredSettings).
            AppLifecycleObserver.databasesKnown();
            MailSeed.settle();
            ServletRealmScanner.scanIfReady();
            RealmConfigValidator.validateRealms();
        } catch (SQLException e) {
            throw new RuntimeException("[T10] Application context initialization failed", e);
        }
    }
}
