package com.projectt48.T10.context;

import com.google.gson.Gson;
import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.PendingRestore;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.VaultOrphanSweep;
import com.projectt48.T10.functions.AccountRequestPurge;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.DbTarget;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.logFacility.LogAPI;

import java.sql.SQLException;
import java.util.*;

public class AppLifecycleObserver {

    private static final Gson GSON = new Gson();

    private AppLifecycleObserver() {
        // utility class
    }

    /**
     * Writes the registered realms to system properties, so {@link #initialize()} can rebuild them
     * from there rather than from the in-memory PENDING list.
     */
    public static void persistRealmConfigs(List<RealmRegister> pending) {
        List<AppConfig> allPendingConfigs = pending.stream()
                .flatMap(module -> module.getRealmConfigs().values().stream())
                .toList();

        System.setProperty("t10.cfg.realmCount", String.valueOf(allPendingConfigs.size()));
        for (int i = 0; i < allPendingConfigs.size(); i++) {
            AppConfig cfg = allPendingConfigs.get(i);
            System.setProperty("t10.cfg.initialiseApp." + i, GSON.toJson(sealed(cfg)));
        }
    }

    /**
     * The copy written to the system properties, its captcha secret encrypted with SecretCipher.
     */
    static AppConfig sealed(AppConfig config) {
        String secret = config.getCaptchaSecretKey();
        if (secret == null || secret.isEmpty() || SecretCipher.isSealed(secret)) {
            return config;
        }
        try {
            return config.withCaptcha(config.getCaptchaProvider(), config.getCaptchaSiteKey(),
                    SecretCipher.seal(secret));
        } catch (RuntimeException e) {
            LogAPI.warn("AppLifecycleObserver", "[T10] Captcha secret of realm [" + config.getRealmId()
                    + "] cannot be encrypted for the reload copy: left out of this copy. " + e.getMessage());
            return config.withCaptcha(config.getCaptchaProvider(), config.getCaptchaSiteKey(), null);
        }
    }

    /**
     * The persisted copy with its captcha secret back in clear — the reverse of {@link #sealed}.
     */
    static AppConfig unsealed(AppConfig config) {
        String secret = config.getCaptchaSecretKey();
        if (!SecretCipher.isSealed(secret)) {
            return config;
        }
        return config.withCaptcha(config.getCaptchaProvider(), config.getCaptchaSiteKey(),
                SecretCipher.unseal(secret));
    }

    /** Decrypts an DbConfig's password at the point of use. */
    private static DbConfig decryptDbConfigPassword(DbConfig dbConfig) {
        if (dbConfig == null || dbConfig.password() == null) {
            return dbConfig;
        }
        return dbConfig.withPassword(SecretCipher.decrypt(dbConfig.password()));
    }

    /**
     * Where one of T10's databases is, asked the first time it is used (see
     * DbManager#decidedAtFirstUse): the application's own pool if it supplied one, else the target
     * an administrator saved for it, else what the application described, else a local H2 file.
     */
    static DbTarget effectiveDbTarget(DbStore store) {
        DbTarget given = RealmRegister.getDbTargets().get(store);
        Optional<DbConfig> adminTarget = DbTargetConfigStore.load(store);
        if (given != null && given.dataSource() != null) {
            if (adminTarget.isPresent()) {
                LogAPI.warn("AppLifecycleObserver", "[T10] Target of database '" + store.name() + "' registered "
                        + "from the panel ignored: the database is supplied by the application (DbTarget.of).");
            }
            return given;
        }
        DbConfig described = adminTarget.orElseGet(() -> (given != null && given.dbConfig() != null)
                ? decryptDbConfigPassword(given.dbConfig())
                : DbConfig.h2Local());
        return new DbTarget(described);
    }

    /** Set by {@link #databasesKnown}, once. */
    private static volatile boolean databasesKnown;

    /** The host has said where its databases are: what needs them may start. */
    public static void databasesKnown() {
        // Asked on every request (ServletSecurityFilter): one volatile read once done.
        if (databasesKnown || !AppContext.isInitialized()) {
            return;
        }
        synchronized (AppLifecycleObserver.class) {
            if (databasesKnown) {
                return;
            }
            try {
                // Requests wait here meanwhile: none reads a database being restored.
                whenDatabasesKnown();
            } finally {
                // Once, even after a failure: never replayed on every request.
                databasesKnown = true;
            }
        }
    }

    private static void whenDatabasesKnown() {
        // A restore deposited from the transfer screen, before anything reads the databases
        if (PendingRestore.applyIfComplete(AppContext.get()::getDatabaseTransferService)) {
            AppContext.get().reloadStoredSettings();
        } else {
            AppContext.get().applyStoredSettings();
        }
        // Each sweep reads what each realm allows and what each database holds.
        AccountRequestPurge.start();
        VaultOrphanSweep.start(() -> AppContext.get().getDatabases());
    }

    public static void initialize() throws SQLException {
        try {
            doInitialize();
            // Realms exist by now, which this needs: a realm declares its own servlet exemptions
            // (ServletGuardSupport).
            ServletRealmScanner.scanIfReady();
        } finally {
            // In a finally: a failed initialisation must still release the waiting requests, or
            // each one waits the whole delay before showing the same page.
            StartupGate.markReady();
        }
    }

    private static void doInitialize() throws SQLException {
        // Single entry point reached by every init path (Quarkus startup via T10StartupListener,
        // and the System-Properties/direct-registration branches below) —
        LogAPI.setIdApp("T10");

        // Which build is actually running: the one thing an operator needs in order to decide
        // whether a published advisory concerns this installation (see T10Version).
        LogAPI.info("AppLifecycleObserver", "[T10] Starting "
                + T10Version.name() + " version " + T10Version.version());
        KillSwitch.announceIfEngaged();

        List<RealmRegister> configs = RealmRegister.getPending();

        // 1. System Properties: the restore path of a Quarkus dev-mode reload, where PENDING comes
        // back holding T10's own realm only.
        int realmCount = Integer.parseInt(System.getProperty("t10.cfg.realmCount", "0"));
        if (realmCount > 0 && !hostRealmPending(configs)) {
            LogAPI.info("AppLifecycleObserver", "[T10] Retrieving " + realmCount + " T10 realm(s) via System Properties...");
            if (loadFromSystemProperties(realmCount)) {
                AdminAccountBootstrap.ensureAdminAccounts();
                return;
            }
            // Nothing restorable: fall through to the host's in-memory registrations rather than
            // come up with no realms
        }

        // 2. Direct in-memory registrations.
        if (configs.isEmpty()) {
            LogAPI.warn("AppLifecycleObserver", "[T10] No T10 configuration found.");
            return;
        }
        // Which databases are decided the first time each is used, not now
        T10Databases databases = T10Databases.decidedAtFirstUse(AppLifecycleObserver::effectiveDbTarget);
        KeyService keyService = new KeyService(databases.accounts(), databases.vault());

        for (RealmRegister cfg : configs) {
            for (AppConfig realmConfig : cfg.getRealmConfigs().values()) {
                try {
                    AppContext.registerRealm(realmConfig, databases, keyService);
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        }

        LogAPI.info("AppLifecycleObserver", "[T10] " + configs.size() + " module(s), " + AppContext.get().getAllConfigs().size() + " active realm(s).");

        // Admin bootstrap: creates an ADMIN account for each newly registered realm with no users
        // yet, run after all realms on this init path are registered.
        AdminAccountBootstrap.ensureAdminAccounts();

    }

    /**
     * Whether a realm of the host — not T10's own technical one — is among the pending
     * registrations.
     */
    private static boolean hostRealmPending(List<RealmRegister> pending) {
        return pending.stream()
                .flatMap(module -> module.getRealmConfigs().values().stream())
                .anyMatch(config -> config != null && !config.isTechnicalRealm());
    }

    /**
     * Requires a config marked AppConfig.withDefaultRealm() (resolved via
     * AppContext.resolveDefaultRealm — the AppConfig itself is the source of truth, so registration
     * order doesn't matter).
     */
    public static void requireExplicitDefaultRealm() {
        if (AppContext.isInitialized() && AppContext.get().resolveDefaultRealm().isEmpty()) {
            throw new IllegalStateException(
                    "[T10] No default realm declared. The internal T10 realm (locked) cannot "
                            + "serve as a fallback. Declare your application realm as the default: "
                            + "new AppConfig(YourRealm.class).withDefaultRealm(), passed to "
                            + "RealmRegister.appPref(...) before .register().");
        }
    }

    /**
     * Rebuilds the realms recorded in the system properties — best effort by design.
     *
     * @return true if at least one realm was restored
     */
    private static boolean loadFromSystemProperties(int realmCount) {
        try {
            // 1-2. The databases, decided at first use
            T10Databases databases = T10Databases.decidedAtFirstUse(AppLifecycleObserver::effectiveDbTarget);
            KeyService keyService = new KeyService(databases.accounts(), databases.vault());

            // 3. Restore each AppConfig from "t10.cfg.initialiseApp.{i}" JSON.
            int restored = 0;
            for (int i = 0; i < realmCount; i++) {
                String appConfigJson = System.getProperty("t10.cfg.initialiseApp." + i);
                if (appConfigJson == null || appConfigJson.isBlank()) {
                    LogAPI.warn("AppLifecycleObserver", "[T10] Missing JSON configuration for index " + i + ", ignored.");
                    continue;
                }

                try {
                    // Auto-deserialized via @JsonAdapter(ClassTypeAdapter.class) on the AppConfig
                    // record.
                    AppConfig config = unsealed(GSON.fromJson(appConfigJson, AppConfig.class));

                    AppContext.registerRealm(config, databases, keyService);
                    restored++;
                    LogAPI.info("AppLifecycleObserver", "[T10] Realm restored from System Properties: " + config.getRealmId()
                            + " (RealmDefinition: " + (config.getRealmClass() != null ? config.getRealmClass().getSimpleName() : "DefaultRealm") + ")");
                } catch (RuntimeException e) {
                    // One realm that cannot be rebuilt must not take the application down with it.
                    LogAPI.error("AppLifecycleObserver", "[T10] Realm not restored from System Properties (index "
                            + i + ") — ignored, the host will register it again: " + e.getMessage(), e);
                }
            }

            if (restored == 0) {
                // Nothing usable in the properties: say so, and let the caller fall through to the
                // in-memory PENDING branch rather than come up with no realms at all.
                LogAPI.warn("AppLifecycleObserver", "[T10] No realm restored from System Properties out of "
                        + realmCount + " announced — falling back to the host's registration.");
                return false;
            }

            LogAPI.info("AppLifecycleObserver", "[T10] " + restored + " realm(s) out of " + realmCount
                    + " initialized from System Properties.");
            return true;

        } catch (Exception e) {
            // Same reasoning one level up: the restore path is best-effort by nature.
            LogAPI.error("AppLifecycleObserver", "[T10] Cannot restore from System Properties — "
                    + "falling back to the host's registration.", e);
            return false;
        }
    }
}
