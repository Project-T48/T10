package com.projectt48.T10.api;

import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.T10DbTargets;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.logFacility.LogAPI;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Public entry point of the T10 module: {@link #register()} makes a realm known to T10, and the
 * application runs its own server.
 */
public class RealmRegister {

    private static final List<RealmRegister> PENDING = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean defaultRealmRegistered = new AtomicBoolean(false);
    private static volatile RealmRegister instance;

    private final Map<String, AppConfig> realmConfigs = new HashMap<>();
    private static volatile T10DbTargets dbTargets = null;
    private static volatile Boolean lostSecretRepairSeed = null;
    private AppConfig initialiseApp;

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
     * Where T10's three databases are at the first start (T10DbTargets) — before the first register().
     * A seed: once the first start has recorded the structure, it prevails, and only the DevCenter's
     * structure screen moves a database. The one exception is a pool of the application
     * (DbTarget#of), handed over at every start.
     */
    public RealmRegister databases(T10DbTargets targets) {
        T10DbTargets previous;
        // Locks on the class, not the instance, to stay consistent with getDbTargets() which guards
        // the same static field
        synchronized (RealmRegister.class) {
            previous = RealmRegister.dbTargets;
            RealmRegister.dbTargets = Objects.requireNonNull(targets, "targets");
        }
        if (AppContext.isInitialized() && AppContext.get().getDatabases().anyResolved()
                && !Objects.equals(previous, targets)) {
            LogAPI.warn("RealmRegister", "[T10] databases(...) called after the databases were opened: no "
                    + "effect at this start. Call it before the first register(); after the first start, the "
                    + "DevCenter's structure screen moves the databases.");
        }
        return this;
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

    public RealmRegister appPref(AppConfig initialiseApp) {
        this.initialiseApp = initialiseApp;
        return this;
    }

    /** Where the host put T10's databases — none given when it said nothing. */
    public static T10DbTargets getDbTargets() {
        synchronized (RealmRegister.class) {
            return dbTargets != null ? dbTargets : T10DbTargets.none();
        }
    }

    public AppConfig getInitialiseApp() {
        if (initialiseApp == null) {
            // Same fallback realm as ensureDefaultRealmRegistered() above, reached when a caller
            // invokes register() without .appPref(...).
            initialiseApp = new AppConfig(T10.class).withTechnicalRealm();
        }
        return initialiseApp;
    }

    /** Internal dedup for the PENDING list — avoids adding the same RealmDefinition twice. */
    private synchronized void registerRealmConfigInternal() {
        AppConfig config = getInitialiseApp();
        String realmId = config.getRealmId();

        boolean alreadyPending = PENDING.stream()
                .anyMatch(init -> init.getRealmConfigs().containsKey(realmId));

        if (!alreadyPending) {
            this.realmConfigs.put(realmId, config);
            PENDING.add(this);
            instance = this;
            LogAPI.info("RealmRegister", "[T10] Realm registered: " + realmId + " (RealmDefinition: " + config.getRealmClass().getSimpleName() + ")");
        } else {
            LogAPI.info("RealmRegister", "[T10] Realm already registered in PENDING: " + realmId + " (duplicate ignored).");
        }
    }

    // ===== Registration =====

    /**
     * Registers the realm. T10 starts when its default realm registers — the one declared with
     * AppConfig#withDefaultRealm(String), which names T10's instance: a realm registered before it
     * waits, whatever the order.
     *
     * @throws IllegalStateException if two realms are declared default, or the instance is refused
     */
    public void register() {
        AppConfig declared = getInitialiseApp();
        if (declared.getInstance() != null) {
            String other = PENDING.stream()
                    .flatMap(module -> module.getRealmConfigs().values().stream())
                    .filter(config -> config.getInstance() != null && !config.getRealmId().equals(declared.getRealmId()))
                    .map(AppConfig::getRealmId)
                    .findFirst().orElse(null);
            if (other != null) {
                throw new IllegalStateException("[T10] Realm " + declared.getRealmId() + " refused: realm " + other
                        + " is already declared default. One application, one default realm, one instance — the "
                        + "other realms are registered without withDefaultRealm(String).");
            }
            // Before anything of T10's is read or written: its folder is the instance's.
            T10Instance.give(declared.getInstance());
        }
        registerRealmConfigInternal();
        if (!T10Instance.isGiven()) {
            LogAPI.info("RealmRegister", "[T10] Realm " + declared.getRealmId() + " waits: T10 starts when its default "
                    + "realm registers, declared with AppConfig#withDefaultRealm(\"<instance>\").");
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
            // The host has said where its databases are by now (databases(...) comes before
            // register): what administrators stored may be read (AppContext#applyStoredSettings).
            AppLifecycleObserver.databasesKnown();
            ServletRealmScanner.scanIfReady();
            RealmConfigValidator.validateRealms();
        } catch (SQLException e) {
            throw new RuntimeException("[T10] Application context initialization failed", e);
        }
    }
}
