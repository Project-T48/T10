package com.projectt48.T10.api;

import com.projectt48.T10.Service.Key;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.AppLifecycleObserver;
import com.projectt48.T10.context.InternalQuarkusRunner;
import com.projectt48.T10.context.RealmConfigValidator;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import io.quarkus.runtime.Quarkus;

import java.net.URL;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Public entry point of the T10 module. Launches Quarkus in an isolated ClassLoader (internal
 * tests) or directly (IDE mode). Production deployment is handled outside this class.
 */
public class AccountModuleInitializer {

    private static final List<AccountModuleInitializer> PENDING = new CopyOnWriteArrayList<>();
    private static final AtomicBoolean quarkusStarted = new AtomicBoolean(false);
    private static final AtomicBoolean defaultRealmRegistered = new AtomicBoolean(false);
    private static volatile AccountModuleInitializer instance;

    private final Map<String, AppConfig> realmConfigs = new HashMap<>();
    private static volatile PrefInitialiseCommon initialiseCommon = null;
    private AppConfig initialiseApp;

    // --- Runtime state ---
    private Thread t10Thread;
    private volatile boolean running = false;

    // Auto-registers DefaultRealm when the class loads
    static {
        ensureDefaultRealmRegistered();

    }

    private static void ensureDefaultRealmRegistered() {
        if (defaultRealmRegistered.compareAndSet(false, true)) {
            AccountModuleInitializer defaultInit = new AccountModuleInitializer();
            // Internal T10 fallback realm (used by @AccountRealm, Definitions.idOf, etc.) —
            // not reachable for login or self-registration, purely a technical safety net.
            AppConfig defaultConfig = new AppConfig(T10.class)
                    .withSelfRegistrationDisabled()
                    .withLoginDisabled()
                    .withTechnicalRealm();
            defaultInit.realmConfigs.put(defaultConfig.getRealmId(), defaultConfig);

            PENDING.add(defaultInit);
            instance = defaultInit;
            LogAPI.info("AccountModuleInitializer", "[T10] DefaultRealm interne enregistré automatiquement.");
        }
    }

    // --- Getters & fluent setters ---
    public static AccountModuleInitializer getInstance() {
        return instance;
    }

    public static List<AccountModuleInitializer> getPending() {
        return PENDING;
    }

    public Map<String, AppConfig> getRealmConfigs() {
        return realmConfigs;
    }

    public boolean isRunning() {
        return running;
    }

    public AccountModuleInitializer commonPref(PrefInitialiseCommon initialiseCommon) {
        // Locks on the class, not the instance, to stay consistent with getInitialiseCommon()
        // which guards the same static field — otherwise concurrent realm registration at
        // startup could race a default init against an explicit config.
        synchronized (AccountModuleInitializer.class) {
            AccountModuleInitializer.initialiseCommon = initialiseCommon;
        }
        return this;
    }

    public AccountModuleInitializer appPref(AppConfig initialiseApp) {
        this.initialiseApp = initialiseApp;
        return this;
    }

    public AccountDbConfig getDbConfig() {
        PrefInitialiseCommon common = getInitialiseCommon();
        return common != null ? common.dbConfig() : new AccountDbConfig(DatabaseType.H2_LOCAL,null ,0,null ,null);
    }

    public static PrefInitialiseCommon getInitialiseCommon() {
        synchronized (AccountModuleInitializer.class) {
            if (initialiseCommon == null) {
                initialiseCommon = new PrefInitialiseCommon(
                        8050,
                        new AccountDbConfig(DatabaseType.H2_LOCAL, null, 0, null, null)
                );
            }
            return initialiseCommon;
        }
    }

    public AppConfig getInitialiseApp() {
        if (initialiseApp == null) {
            // Same fallback realm as ensureDefaultRealmRegistered() above, reached when a
            // caller invokes register()/run() without .appPref(...).
            initialiseApp = new AppConfig(T10.class)
                    .withSelfRegistrationDisabled()
                    .withLoginDisabled()
                    .withTechnicalRealm();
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

    // ===== Main launch entry point =====

    /**
     * Starts T10 with Quarkus (isolated classloader if a T10 jar is found on the classpath,
     * otherwise direct/IDE-mode launch). Internal T10 tests only: this reflective Quarkus
     * bootstrap assumes a real Maven project directory on disk and does not work from an
     * installed dependency jar. Requires -Dt10.testMode=true explicitly; a host integrating T10
     * must use {@link #register()} and run its own server instead.
     */
    public void run(String... args) {
        if (!Boolean.getBoolean("t10.testMode")) {
            throw new IllegalStateException(
                    "[T10] run() est réservé aux tests internes de T10 (nécessite -Dt10.testMode=true). "
                            + "Il ne fonctionne pas pour un hôte tiers consommant T10 comme dépendance "
                            + "(bootstrap réflexif de Quarkus incompatible avec un jar installé). "
                            + "Utilisez register() et gérez votre propre serveur.");
        }

        registerRealmConfigInternal();

        if (quarkusStarted.compareAndSet(false, true)) {
            AppLifecycleObserver.applySystemProperties(getInitialiseCommon(), PENDING);
            runInSameJvm(args);
        } else {
            LogAPI.info("AccountModuleInitializer", "[T10] Quarkus déjà actif — Realm pris en charge par AppLifecycleObserver.");
        }
    }

    /**
     * Registers the Realm without starting Quarkus.
     */
    public void register() {
        registerRealmConfigInternal();

        // Written on every register() so a Quarkus dev-mode reload can rebuild the realms: the
        // reload resets every static (PENDING included) and never re-runs the host's own
        // register(), but system properties outlive the classloader. See
        // AppLifecycleObserver#persistRealmConfigs.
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
            // Second chance for the servlet invariant. Under Quarkus, T10 initialises on a
            // PLATFORM_BEFORE StartupEvent that can fire before this call, and a scan run there had
            // no realm to read exemptions from, so it stood down. The realms exist now — and the
            // scan is a pure check, so running it again simply lets whichever of the two orderings
            // happened be the one that produces the verdict.
            ServletRealmScanner.scanIfReady();

            // Per-realm configuration invariants, checked here rather than left to an optional
            // Realms.validateConfiguration(): a realm that contradicts itself is wrong the moment
            // it is registered, and throwing from inside register() puts the host's own call in
            // the stack trace. The global "exactly one default realm" question is NOT asked here —
            // the next register() may be the one declaring it; T10StartupListener asks it once
            // every startup observer has run. See RealmConfigValidator.
            RealmConfigValidator.validateRealms();
        } catch (SQLException e) {
            throw new RuntimeException("[T10] Échec de l'initialisation du contexte applicatif", e);
        }
    }

    // ===== Launch: isolated ClassLoader or direct (IDE fallback) =====

    private void runInSameJvm(String... args) {
        t10Thread = new Thread(() -> {
            try {
                URL t10JarUrl = AppLifecycleObserver.findT10JarUrl();

                if (t10JarUrl != null) {
                    LogAPI.info("AccountModuleInitializer", "[T10] ClassLoader isolé depuis : " + t10JarUrl);
                    AppLifecycleObserver.launchInIsolatedClassLoader(t10JarUrl, args);
                } else {
                    LogAPI.info("AccountModuleInitializer", "[T10] Aucun JAR isolé trouvé — lancement direct (mode IDE).");
                    launchQuarkusDirect(args);
                }

                running = true;
            } catch (Exception e) {
                LogAPI.error("AccountModuleInitializer", "[T10] Échec du démarrage", e);
                quarkusStarted.set(false);
                throw new RuntimeException("[T10] Échec du démarrage", e);
            }
        }, "T10-Quarkus-Thread");

        t10Thread.setDaemon(false);
        t10Thread.start();

        Runtime.getRuntime().addShutdownHook(new Thread(this::stop));
        LogAPI.info("AccountModuleInitializer", "[T10] Module démarré sur le port " + getInitialiseCommon().internalPortPortQuarkus());
    }

    private void launchQuarkusDirect(String... args) {
        System.setProperty("quarkus.launcher.disabled", "true");
        System.setProperty("quarkus.http.port", String.valueOf(TargetUrlCache.getInitialiseCommon().internalPortPortQuarkus()));
        Quarkus.run(InternalQuarkusRunner.class, (exitCode, throwable) -> {
            if (throwable != null) {
                LogAPI.error("AccountModuleInitializer", "[T10] Quarkus a planté", throwable);
            }
        }, args);
    }

    public synchronized void stop() {
        running = false;
        AppLifecycleObserver.stop(new AtomicBoolean(false), quarkusStarted, t10Thread);
        LogAPI.info("AccountModuleInitializer", "[T10] Module arrêté avec succès.");
    }
}
