package com.projectt48.T10.api;

import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.SharedConfig;
import com.projectt48.T10.functions.AdminAccountBootstrap;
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
    private static volatile SharedConfig sharedConfig = null;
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
            LogAPI.info("RealmRegister", "[T10] Realm interne T10 enregistré automatiquement.");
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

    public RealmRegister commonPref(SharedConfig sharedConfig) {
        SharedConfig previous;
        // Locks on the class, not the instance, to stay consistent with getSharedConfig() which
        // guards the same static field
        synchronized (RealmRegister.class) {
            previous = RealmRegister.sharedConfig;
            RealmRegister.sharedConfig = sharedConfig;
        }
        if (AppContext.isInitialized() && AppContext.get().getDatabases().comptes().isResolved()
                && !Objects.equals(previous, sharedConfig)) {
            LogAPI.warn("RealmRegister", "[T10] commonPref(...) appelé après l'ouverture de la base : sans "
                    + "effet jusqu'au prochain démarrage. Appelez-le avant le premier register().");
        }
        return this;
    }

    public RealmRegister appPref(AppConfig initialiseApp) {
        this.initialiseApp = initialiseApp;
        return this;
    }

    /**
     * The database the application described — the H2 default when it described none, including
     * when it supplied its own DataSource instead (SharedConfig#dataSource).
     */
    public DbConfig getDbConfig() {
        SharedConfig common = getSharedConfig();
        return (common != null && common.dbConfig() != null) ? common.dbConfig() : new DbConfig(DatabaseType.H2_LOCAL,null ,0,null ,null);
    }

    public static SharedConfig getSharedConfig() {
        synchronized (RealmRegister.class) {
            if (sharedConfig == null) {
                sharedConfig = new SharedConfig(
                        new DbConfig(DatabaseType.H2_LOCAL, null, 0, null, null)
                );
            }
            return sharedConfig;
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
            LogAPI.info("RealmRegister", "[T10] Realm enregistré : " + realmId + " (RealmDefinition: " + config.getRealmClass().getSimpleName() + ")");
        } else {
            LogAPI.info("RealmRegister", "[T10] Realm déjà enregistré dans PENDING : " + realmId + " (Doublon ignoré).");
        }
    }

    // ===== Registration =====

    /** Registers the realm. */
    public void register() {
        registerRealmConfigInternal();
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
            // The host has said where its databases are by now (commonPref comes before register):
            // what administrators stored may be read (AppContext#applyStoredSettings).
            if (AppContext.isInitialized()) {
                AppContext.get().applyStoredSettings();
            }
            ServletRealmScanner.scanIfReady();
            RealmConfigValidator.validateRealms();
        } catch (SQLException e) {
            throw new RuntimeException("[T10] Échec de l'initialisation du contexte applicatif", e);
        }
    }
}
