package com.projectt48.T10.api;

import com.projectt48.T10.Service.Key;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.logFacility.LogAPI;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Public entry point of the T10 module: {@link #register()} makes a realm known to T10, and the
 * application runs its own server. Under Quarkus, T10 itself is started by the application's
 * Quarkus, through its CDI startup observer (T10StartupListener).
 * <p>
 * T10 has no way to start a server of its own. It had one, {@code run()}, for its own tests;
 * nothing called it any more, and it put a Quarkus launcher, an isolated classloader and a
 * test-only system property in the jar every application ships.
 */
public class RealmRegister {

    private static final List<RealmRegister> PENDING = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean defaultRealmRegistered = new AtomicBoolean(false);
    private static volatile RealmRegister instance;

    private final Map<String, AppConfig> realmConfigs = new HashMap<>();
    private static volatile PrefInitialiseCommon initialiseCommon = null;
    private AppConfig initialiseApp;

    // Auto-registers T10's internal realm when the class loads
    static {
        ensureDefaultRealmRegistered();

    }

    private static void ensureDefaultRealmRegistered() {
        if (defaultRealmRegistered.compareAndSet(false, true)) {
            RealmRegister defaultInit = new RealmRegister();
            // Internal T10 realm: the one realm that always exists, which resolution falls back to
            // before the application has declared its default realm — not reachable for login or
            // self-registration, purely a technical safety net.
            AppConfig defaultConfig = new AppConfig(T10.class).withTechnicalRealm();
            defaultInit.realmConfigs.put(defaultConfig.getRealmId(), defaultConfig);

            PENDING.add(defaultInit);
            instance = defaultInit;
            LogAPI.info("AccountModuleInitializer", "[T10] Realm interne T10 enregistré automatiquement.");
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

    public RealmRegister commonPref(PrefInitialiseCommon initialiseCommon) {
        PrefInitialiseCommon previous;
        // Locks on the class, not the instance, to stay consistent with getInitialiseCommon()
        // which guards the same static field — otherwise concurrent realm registration at
        // startup could race a default init against an explicit config.
        synchronized (RealmRegister.class) {
            previous = RealmRegister.initialiseCommon;
            RealmRegister.initialiseCommon = initialiseCommon;
        }
        if (AppContext.isInitialized() && AppContext.get().getDbManager().isResolved()
                && !Objects.equals(previous, initialiseCommon)) {
            LogAPI.warn("AccountModuleInitializer", "[T10] commonPref(...) appelé après l'ouverture de la base : sans "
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
     * when it supplied its own DataSource instead (PrefInitialiseCommon#dataSource).
     */
    public AccountDbConfig getDbConfig() {
        PrefInitialiseCommon common = getInitialiseCommon();
        return (common != null && common.dbConfig() != null) ? common.dbConfig() : new AccountDbConfig(DatabaseType.H2_LOCAL,null ,0,null ,null);
    }

    public static PrefInitialiseCommon getInitialiseCommon() {
        synchronized (RealmRegister.class) {
            if (initialiseCommon == null) {
                initialiseCommon = new PrefInitialiseCommon(
                        new AccountDbConfig(DatabaseType.H2_LOCAL, null, 0, null, null)
                );
            }
            return initialiseCommon;
        }
    }

    public AppConfig getInitialiseApp() {
        if (initialiseApp == null) {
            // Same fallback realm as ensureDefaultRealmRegistered() above, reached when a
            // caller invokes register() without .appPref(...).
            initialiseApp = new AppConfig(T10.class).withTechnicalRealm();
        }
        return initialiseApp;
    }

    /**
     * Internal dedup for the PENDING list — avoids adding the same RealmDefinition twice.
     */
    private synchronized void registerRealmConfigInternal() {
        AppConfig config = getInitialiseApp();
        String realmId = config.getRealmId();

        boolean alreadyPending = PENDING.stream()
                .anyMatch(init -> init.getRealmConfigs().containsKey(realmId));

        if (!alreadyPending) {
            this.realmConfigs.put(realmId, config);
            PENDING.add(this);
            instance = this;
            LogAPI.info("AccountModuleInitializer", "[T10] Realm enregistré : " + realmId + " (RealmDefinition: " + config.getRealmClass().getSimpleName() + ")");
        } else {
            LogAPI.info("AccountModuleInitializer", "[T10] Realm déjà enregistré dans PENDING : " + realmId + " (Doublon ignoré).");
        }
    }

    // ===== Registration =====

    /**
     * Registers the realm. The only way in: the application runs its own server, and T10 never
     * starts one.
     */
    public void register() {
        registerRealmConfigInternal();
        AppLifecycleObserver.persistRealmConfigs(PENDING);

        try {
            if (!AppContext.isInitialized()) {
                AppLifecycleObserver.initialize();
            } else if (!this.realmConfigs.isEmpty()) {

                AccountDbManager dbManager = AppContext.get().getDbManager();
                Key keyService = AppContext.get().getKeyService();
                for (AppConfig config : this.realmConfigs.values()) {
                    AppContext.registerRealm(config, dbManager, keyService);
                }
                AdminAccountBootstrap.ensureAdminAccounts();
            }
            ServletRealmScanner.scanIfReady();
            RealmConfigValidator.validateRealms();
        } catch (SQLException e) {
            throw new RuntimeException("[T10] Échec de l'initialisation du contexte applicatif", e);
        }
    }
}
