package com.projectt48.T10.context;

import com.google.gson.Gson;
import com.projectt48.T10.Service.Key;
import com.projectt48.T10.api.AccountModuleInitializer;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.T10Version;
import com.vaadin.flow.server.Constants;
import com.vaadin.flow.server.InitParameters;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.security.TargetUrlCache;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;

import java.io.File;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

public class AppLifecycleObserver {

    private static final Gson GSON = new Gson();

    private AppLifecycleObserver() {
        // utility class
    }

    public static void launchInIsolatedClassLoader(URL jarUrl, String... args) throws Exception {
        List<URL> urls = new ArrayList<>();
        urls.add(jarUrl);

        // Combines java.class.path + jdk.module.path (see classpathAndModulePathEntries): a
        // --module-path launch (common for this JPMS project) leaves java.class.path empty,
        // which was causing real quarkus/vaadin jars to be missed here.
        classpathAndModulePathEntries().forEach(path -> {
            String lower = path.toLowerCase(Locale.ROOT);
            if (path.endsWith(".jar") && (lower.contains("quarkus") || lower.contains("vaadin"))) {
                try {
                    urls.add(new File(path).toURI().toURL());
                } catch (Exception ignored) {
                }
            }
        });

        URLClassLoader isolatedClassLoader = new URLClassLoader(
                urls.toArray(new URL[0]),
                null // no parent → full isolation
        );

        Thread.currentThread().setContextClassLoader(isolatedClassLoader);
        System.setProperty("quarkus.launcher.disabled", "true");

        Class<?> runnerClass = isolatedClassLoader.loadClass("com.projectt48.T10.context.InternalQuarkusRunner");
        Class<?> quarkusClass = isolatedClassLoader.loadClass("io.quarkus.runtime.Quarkus");
        Method runMethod = quarkusClass.getMethod("run", Class.class, String[].class);

        try {
            runMethod.invoke(null, runnerClass, args);
        } catch (InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            LogAPI.error("AppLifecycleObserver", "[T10] Erreur Quarkus", cause);
            throw ite;
        }
    }

    // ===== Clean shutdown =====

    public static void stop(AtomicBoolean running,
                            AtomicBoolean quarkusStarted,
                            Thread t10Thread) {
        if (running != null) {
            running.set(false);
        }
        if (quarkusStarted != null) {
            quarkusStarted.set(false);
        }
        if (t10Thread != null && t10Thread.isAlive()) {
            LogAPI.info("AppLifecycleObserver", "[T10] Arrêt du thread Quarkus...");
            t10Thread.interrupt();
        }
    }

    /**
     * Makes the idle session timeout actually fire.
     * <p>
     * Vaadin keeps every UI alive with a heartbeat request — five minutes apart by default
     * ({@code DEFAULT_HEARTBEAT_INTERVAL = 300}). Each of those requests touches the HTTP session,
     * so {@code maxInactiveInterval} is refreshed before it can ever elapse: with a tab left open,
     * a session configured to expire after thirty minutes never expired at all. The timeout
     * SessionPolicy computes was correct and simply unreachable.
     * <p>
     * {@code closeIdleSessions} (Vaadin default: <b>false</b>) is what changes that — Vaadin then
     * closes a session whose UIs have been idle beyond the timeout, instead of heartbeating it
     * forever. Set here rather than left to the host because an authentication library whose idle
     * logout silently does nothing is worse than one that has none.
     * <p>
     * A host that has already expressed a choice keeps it: this only fills the gap.
     * <p>
     * Consequence worth knowing: closing happens on a heartbeat, so a session is dropped at the
     * first beat AFTER the timeout elapses — up to one heartbeat interval late.
     */
    // Package-private plutot que private : le comportement testable est le respect du choix de
    // l'hote, et il n'y a pas d'autre prise dessus depuis un test.
    static void enableIdleSessionClosing() {
        String property = Constants.VAADIN_PREFIX + InitParameters.SERVLET_PARAMETER_CLOSE_IDLE_SESSIONS;
        if (System.getProperty(property) != null) {
            return;
        }
        System.setProperty(property, "true");
        LogAPI.info("AppLifecycleObserver", "[T10] " + property
                + "=true : les sessions inactives sont réellement fermées (sinon le battement Vaadin"
                + " les maintiendrait en vie indéfiniment).");
    }

    public static void applySystemProperties(@Nonnull PrefInitialiseCommon initialiseCommon,
                                             List<AccountModuleInitializer> PENDING) {
        PrefInitialiseCommon safeCommon = new PrefInitialiseCommon(
                initialiseCommon.internalPortPortQuarkus() >= 0
                        ? initialiseCommon.internalPortPortQuarkus() : 8050,
                initialiseCommon.dbConfig() != null && initialiseCommon.dbConfig().type() != null
                        ? initialiseCommon.dbConfig() : new AccountDbConfig(DatabaseType.H2_LOCAL, null, 0, null, null)
        );

        System.setProperty("quarkus.http.port", String.valueOf(safeCommon.internalPortPortQuarkus()));

        PrefInitialiseCommon systemPropsCommon = new PrefInitialiseCommon(
                safeCommon.internalPortPortQuarkus(),
                encryptDbConfigPassword(safeCommon.dbConfig())
        );
        System.setProperty("t10.cfg.initialiseCommon", GSON.toJson(systemPropsCommon));

        persistRealmConfigs(PENDING);
    }

    /**
     * Writes the registered realms to system properties, so {@link #initialize()} can rebuild them
     * from there rather than from the in-memory PENDING list.
     * <p>
     * This is what survives a <b>Quarkus dev-mode reload</b>. A reload builds a fresh application
     * classloader: every static is reset, PENDING comes back empty, and the host's own
     * {@code register()} call does not run again because it lives in the host's startup code, not
     * in a CDI bean. System properties belong to the JVM rather than the classloader, so they are
     * still there — {@code initialize()} then takes its System-Properties branch and the realms
     * come back.
     * <p>
     * Called from {@code register()} as well as {@code run()}: the branch existed but only the
     * test-only path fed it, so in production a reload simply lost every realm and every
     * configuration ("Aucune configuration T10 trouvée").
     * <p>
     * Deliberately separate from {@link #applySystemProperties}: that one also sets
     * {@code quarkus.http.port}, which a host running its own server must never have decided for
     * it.
     */
    public static void persistRealmConfigs(List<AccountModuleInitializer> pending) {
        List<AppConfig> allPendingConfigs = pending.stream()
                .flatMap(module -> module.getRealmConfigs().values().stream())
                .toList();

        System.setProperty("t10.cfg.realmCount", String.valueOf(allPendingConfigs.size()));
        for (int i = 0; i < allPendingConfigs.size(); i++) {
            AppConfig cfg = allPendingConfigs.get(i);
            System.setProperty("t10.cfg.initialiseApp." + i, GSON.toJson(cfg));
        }
    }

    /**
     * Encrypts an AccountDbConfig's password before external serialization (System Property).
     */
    private static AccountDbConfig encryptDbConfigPassword(AccountDbConfig dbConfig) {
        if (dbConfig == null || dbConfig.password() == null) {
            return dbConfig;
        }
        return dbConfig.withPassword(SecretCipher.encrypt(dbConfig.password()));
    }

    /**
     * Decrypts an AccountDbConfig's password at the point of use. Safe to call on an
     * already-plaintext config too: SecretCipher.decrypt() returns the value unchanged if it
     * isn't in the expected encrypted format.
     */
    private static AccountDbConfig decryptDbConfigPassword(AccountDbConfig dbConfig) {
        if (dbConfig == null || dbConfig.password() == null) {
            return dbConfig;
        }
        return dbConfig.withPassword(SecretCipher.decrypt(dbConfig.password()));
    }

    public static URL findT10JarUrl() {
        return classpathAndModulePathEntries()
                .filter(p -> p.contains("T10") && p.endsWith(".jar"))
                .findFirst()
                .map(p -> {
                    try {
                        return new File(p).toURI().toURL();
                    } catch (Exception e) {
                        return null;
                    }
                })
                .orElse(null);
    }

    /**
     * Combines java.class.path and jdk.module.path: a JPMS project (like this one) launched
     * via --module-path has an empty java.class.path, which silently broke T10 jar detection
     * and fell back to direct launch (only valid in IDE mode).
     */
    public static Stream<String> classpathAndModulePathEntries() {
        String cp = System.getProperty("java.class.path", "");
        String mp = System.getProperty("jdk.module.path", "");
        String combined = cp.isBlank() ? mp : (mp.isBlank() ? cp : cp + File.pathSeparator + mp);
        return Arrays.stream(combined.split(File.pathSeparator)).filter(s -> !s.isBlank());
    }

    public static void initialize() throws SQLException {
        try {
            doInitialize();
            // Realms exist by now, which this needs: a realm declares its own servlet exemptions
            // (ServletGuardSupport). Deliberately OUTSIDE the finally below — a servlet with no
            // @AccountRealm must stop the application, and letting this throw is how it does.
            ServletRealmScanner.scanIfReady();
        } finally {
            // Dans un finally : une initialisation qui echoue doit liberer les requetes en
            // attente, sinon chacune patiente le delai complet avant d'afficher la meme page.
            StartupGate.markReady();
        }
    }

    private static void doInitialize() throws SQLException {
        // Single entry point reached by every init path (Quarkus startup via
        // T10StartupListener, and the System-Properties/direct-registration branches below) —
        LogAPI.setIdApp("T10");

        // Which build is actually running: the one thing an operator needs in order to decide
        // whether a published advisory concerns this installation (see T10Version).
        LogAPI.info("AppLifecycleObserver", "[T10] Démarrage de "
                + T10Version.name() + " version " + T10Version.version());
        KillSwitch.announceIfEngaged();
        enableIdleSessionClosing();

        // 1. System Properties take priority: rebuild all realms passed at bootstrap, if present.
        int realmCount = Integer.parseInt(System.getProperty("t10.cfg.realmCount", "0"));
        if (realmCount > 0) {
            LogAPI.info("AppLifecycleObserver", "Récupération de " + realmCount + " realm(s) T10 via les System Properties...");
            if (loadFromSystemProperties(realmCount)) {
                AdminAccountBootstrap.ensureAdminAccounts();
                return;
            }
            // Nothing restorable: fall through to the host's in-memory registrations rather than
            // come up with no realms — or, worse, refuse to boot over a stale cache.
        }

        // 2. Direct in-memory fallback (e.g. hot registration outside Quarkus startup).
        List<AccountModuleInitializer> configs = AccountModuleInitializer.getPending();
        if (configs.isEmpty()) {
            LogAPI.warn("AppLifecycleObserver", "Aucune configuration T10 trouvée.");
            return;
        }
        PrefInitialiseCommon globalCommon = TargetUrlCache.getInitialiseCommon();
        // Admin-saved target (see DbTargetConfigStore/AppContext#dbConnectionTestView) takes
        // priority over whatever the host's own startup code supplied — applied on this restart.
        AccountDbConfig dbConfig = DbTargetConfigStore.load().orElseGet(() ->
                (globalCommon != null && globalCommon.dbConfig() != null)
                        ? decryptDbConfigPassword(globalCommon.dbConfig())
                        : configs.stream()
                        .map(AccountModuleInitializer::getDbConfig)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(new AccountDbConfig()));

        AccountDbManager dbManager = new AccountDbManager(dbConfig);
        Key keyService = new Key(dbManager);

        for (AccountModuleInitializer cfg : configs) {
            for (AppConfig realmConfig : cfg.getRealmConfigs().values()) {
                try {
                    AppContext.registerRealm(realmConfig, dbManager, keyService);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        }

        LogAPI.info("AppLifecycleObserver", "T10 : " + configs.size() + " module(s), " + AppContext.get().getAllConfigs().size() + " Realm(s) actifs.");

        // Admin bootstrap: creates an ADMIN account for each newly registered realm with no
        // users yet, run after all realms on this init path are registered.
        AdminAccountBootstrap.ensureAdminAccounts();


    }

    /**
     * Requires a config marked AppConfig.withDefaultRealm() (resolved via
     * AppContext.resolveDefaultRealm — the AppConfig itself is the source of truth, so
     * registration order doesn't matter).
     * <p>
     * NOT callable from initialize(): that runs on the very first
     * AccountModuleInitializer.register() ({@code if (!AppContext.isInitialized())} branch),
     * before subsequent host register() calls — requiring the marker there would force it onto
     * the first-registered realm, but T10 registers its own realm before any host realm.
     * <p>
     * Reached through {@link RealmConfigValidator}, which owns WHEN the question is asked — it is
     * the only one that can, since the answer is only meaningful once the host has stopped
     * registering:
     * <ul>
     *   <li>{@code T10StartupListener} at {@code PLATFORM_AFTER} — automatic, after every startup
     *       observer, and the reason a misconfigured application no longer starts at all;</li>
     *   <li>{@code Realms.validateConfiguration()} — explicit host call, answers unconditionally;</li>
     *   <li>{@code AccountSecurityFilter.beforeEnter()} — memoized first-navigation check, for a
     *       container that fires no startup event.</li>
     * </ul>
     * <p>
     * Without a default realm, fallback resolution (unknown realmId, missing session context —
     * see AppContext.getConfig, TargetUrlCache.displayRequestRealmConfig) has no valid target:
     * the internal T10 realm is locked (login/registration disabled) and can't serve as an
     * implicit fallback.
     */
    public static void requireExplicitDefaultRealm() {
        if (AppContext.isInitialized() && AppContext.get().resolveDefaultRealm().isEmpty()) {
            throw new IllegalStateException(
                    "[T10] Aucun realm par défaut déclaré. Le realm interne T10 (verrouillé) ne peut pas "
                            + "servir de repli. Déclarez votre realm applicatif comme défaut : "
                            + "new AppConfig(VotreRealm.class).withDefaultRealm(), passé à "
                            + "AccountModuleInitializer.appPref(...) avant .register()/.run().");
        }
    }

    /**
     * Rebuilds the realms recorded in the system properties — best effort by design.
     * <p>
     * These properties are a RESTORE path, not the source of truth: they describe realms the host
     * registered in a previous life of the classloader, and the host's own {@code register()} will
     * supply them again. Nothing here is worth refusing to boot over.
     *
     * @return true if at least one realm was restored; false if the caller should fall through to
     *         the host's own pending registrations
     */
    private static boolean loadFromSystemProperties(int realmCount) {
        try {
            // 1. Restore PrefInitialiseCommon via TargetUrlCache (Vaadin context + JSON fallback).
            PrefInitialiseCommon commonConfig = TargetUrlCache.getInitialiseCommon();

            // 2. Extract AccountDbConfig (with safety fallback) — password is decrypted here
            // since it may have traveled encrypted via System Property. Admin-saved target (see
            // DbTargetConfigStore) takes priority when present, same as initialize() above.
            AccountDbConfig dbConfig = DbTargetConfigStore.load().orElseGet(() ->
                    (commonConfig != null && commonConfig.dbConfig() != null)
                            ? decryptDbConfigPassword(commonConfig.dbConfig())
                            : new AccountDbConfig());

            AccountDbManager dbManager = new AccountDbManager(dbConfig);
            Key keyService = new Key(dbManager);

            // 3. Restore each AppConfig from "t10.cfg.initialiseApp.{i}" JSON.
            int restored = 0;
            for (int i = 0; i < realmCount; i++) {
                String appConfigJson = System.getProperty("t10.cfg.initialiseApp." + i);
                if (appConfigJson == null || appConfigJson.isBlank()) {
                    LogAPI.warn("AppLifecycleObserver", "[T10] Configuration JSON manquante pour l'index " + i + ", ignorée.");
                    continue;
                }

                try {
                    // Auto-deserialized via @JsonAdapter(ClassTypeAdapter.class) on the AppConfig record.
                    AppConfig config = GSON.fromJson(appConfigJson, AppConfig.class);

                    AppContext.registerRealm(config, dbManager, keyService);
                    restored++;
                    LogAPI.info("AppLifecycleObserver", "[T10] Realm restauré depuis System Properties : " + config.getRealmId()
                            + " (RealmDefinition: " + (config.getRealmClass() != null ? config.getRealmClass().getSimpleName() : "DefaultRealm") + ")");
                } catch (RuntimeException e) {
                    // One realm that cannot be rebuilt must not take the application down with it.
                    // These properties are a RESTORE path, not the source of truth: they describe
                    // realms the host registered in a previous life of the classloader, and the
                    // host's own register() will supply them again. Rethrowing here turned a realm
                    // whose class had moved into "Failed to start quarkus" — the server refusing
                    // to boot over a cache it could simply have ignored.
                    LogAPI.error("AppLifecycleObserver", "[T10] Realm non restauré depuis les System Properties (index "
                            + i + ") — ignoré, l'hôte le réenregistrera : " + e.getMessage(), e);
                }
            }

            if (restored == 0) {
                // Nothing usable in the properties: say so, and let the caller fall through to the
                // in-memory PENDING branch rather than come up with no realms at all.
                LogAPI.warn("AppLifecycleObserver", "[T10] Aucun realm restauré depuis les System Properties sur "
                        + realmCount + " annoncé(s) — reprise par l'enregistrement de l'hôte.");
                return false;
            }

            LogAPI.info("AppLifecycleObserver", "T10 : " + restored + " Realm(s) sur " + realmCount
                    + " initialisé(s) depuis les System Properties.");
            return true;

        } catch (Exception e) {
            // Same reasoning one level up: the restore path is best-effort by nature.
            LogAPI.error("AppLifecycleObserver", "[T10] Restauration depuis les System Properties impossible — "
                    + "reprise par l'enregistrement de l'hôte.", e);
            return false;
        }
    }
}
