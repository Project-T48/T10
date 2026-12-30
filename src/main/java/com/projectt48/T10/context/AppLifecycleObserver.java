package com.projectt48.T10.context;

import com.google.gson.Gson;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.service.KeyService;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.StructureBoot;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.db.LostSecrets;
import com.projectt48.T10.db.VaultOrphanSweep;
import com.projectt48.T10.db.VaultProtection;
import com.projectt48.T10.functions.AccountRequestPurge;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.ServletRealmScanner;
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
     * from there rather than from what is in memory (HostDeclarations).
     */
    public static void persistRealmConfigs(List<AppConfig> realms) {
        System.setProperty("t10.cfg.realmCount", String.valueOf(realms.size()));
        for (int i = 0; i < realms.size(); i++) {
            AppConfig cfg = realms.get(i);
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
            LogAPI.warnFor("T10", "AppLifecycleObserver", "[T10] Captcha secret of realm [" + config.getRealmId()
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

    /**
     * Where T10's databases are at this start (docs/PLAN-STRUCTURE-BASES.md): what the application
     * gives RealmSettingsSupport#databases is a seed, used at the first start only — the structure recorded
     * then is changed by the DevCenter's structure screen alone.
     */
    private static final StructureBoot STRUCTURE = new StructureBoot(store -> store.givenBy(HostDeclarations.dbTargets()));

    /** This start's structure: its databases, a move it applied, what the application's code says. */
    public static StructureBoot structure() {
        return STRUCTURE;
    }

    /** Whether this start was refused — nothing of T10 serves then (ServletSecurityFilter). */
    public static boolean startRefused() {
        return STRUCTURE.refusal().isPresent();
    }

    /**
     * Where one of T10's databases is, asked the first time it is used (see
     * DbManager#decidedAtFirstUse): its place in the structure of this start.
     */
    static DbTarget effectiveDbTarget(DbStore store) {
        return STRUCTURE.targetOf(store);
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

    /** Between two attempts at what a database out of reach left undone. */
    private static final long RETRY_MS = 5_000;

    private static void whenDatabasesKnown() {
        // A move's restore, then the three checked as going together, before anything reads them. A
        // refusal is thrown from here: the start fails, and every request after it is refused.
        boolean restored = STRUCTURE.settle(AppContext.get().getDatabases(), AppContext.get()::getDatabaseTransferService);
        startBackgroundTasks();
        if (!completeStart(restored)) {
            LogAPI.warnFor("T10", "AppLifecycleObserver", "[T10] A database is out of reach at this start: the settings, the "
                    + "check of the three databases and the administrator accounts wait for it, and are seen to as "
                    + "soon as it answers.");
            Thread waiting = new Thread(() -> completeStartWhenBack(restored), "t10-start-completion");
            waiting.setDaemon(true);
            waiting.start();
        }
    }

    /** Each waits for the databases by itself, and none of them for a realm's settings. */
    private static void startBackgroundTasks() {
        VaultOrphanSweep.start(() -> AppContext.get().getDatabases());
        LostSecrets.start(() -> AppContext.get().getDatabases(), HostDeclarations.repairLostSecretsSeed());
        // Never waited for: the key server may start after T10, in the same application.
        VaultProtection.start(() -> AppContext.get().getDatabases(), HostDeclarations.keyServerSeed());
    }

    /**
     * What a start reads from its databases, once they answer.
     *
     * @return whether it was all seen to — not while one of them is out of reach
     */
    static boolean completeStart(boolean restored) {
        try {
            if (restored) {
                AppContext.get().reloadStoredSettings();
            } else {
                AppContext.get().applyStoredSettings();
            }
            // Only now may an empty accounts database mean a realm without users: before, it may be the
            // target of a move whose import has not run, or out of step with the others.
            if (!STRUCTURE.isEstablished() && !STRUCTURE.establishAgain(AppContext.get().getDatabases())) {
                return false;
            }
            StartupWindow.asStartup(AdminAccountBootstrap::ensureAdminAccounts);
        } catch (DatabaseAccessException outage) {
            return false;
        }
        // Not before the settings: how long a request is kept is one of them.
        AccountRequestPurge.start();
        for (AppConfig realm : AppContext.get().getAllConfigs().values()) {
            try {
                AppContext.get().getUserService().reportNamesAlike(realm.getRealmId());
            } catch (DatabaseAccessException outage) {
                // Said at the next start: nothing depends on it.
                break;
            }
        }
        return true;
    }

    private static void completeStartWhenBack(boolean restored) {
        try {
            do {
                Thread.sleep(RETRY_MS);
            } while (!completeStart(restored));
            LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] Database back: this start is complete.");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            // A refusal, said where it was decided: every request is refused from now on. Anything else is
            // left to the next start.
            LogAPI.errorFor("T10", "AppLifecycleObserver", "[T10] This start could not be completed: " + failure.getMessage(),
                    failure);
        }
    }

    public static void initialize() throws SQLException {
        if (!T10Instance.isGiven() && !restoreInstance()) {
            // Requests wait meanwhile (StartupGate): T10 has no folder and no databases yet.
            LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] T10 waits for its default realm: it starts when the realm "
                    + "whose class gives an instance() registers.");
            return;
        }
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
        // and the System-Properties/direct-registration branches below).
        // Never LogAPI.setIdApp here: it is one setting for the whole process, and the host's own logs
        // would land in T10's folder. T10 names itself on each line; this only records its log preferences.
        LogAPI.savePreferences("T10", null, false);

        // Which build is actually running: the one thing an operator needs in order to decide
        // whether a published advisory concerns this installation (see T10Version).
        LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] Starting "
                + T10Version.name() + " version " + T10Version.version());
        KillSwitch.announceIfEngaged();

        List<AppConfig> configs = HostDeclarations.realms();

        // 1. System Properties: the restore path of a Quarkus dev-mode reload, where the declarations come
        // back holding T10's own realm only.
        int realmCount = Integer.parseInt(System.getProperty("t10.cfg.realmCount", "0"));
        if (realmCount > 0 && !HostDeclarations.hasHostRealm()) {
            LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] Retrieving " + realmCount + " T10 realm(s) via System Properties...");
            if (loadFromSystemProperties(realmCount)) {
                return;
            }
            // Nothing restorable: fall through to the host's in-memory registrations rather than
            // come up with no realms
        }

        // 2. Direct in-memory registrations.
        // Which databases are decided the first time each is used, not now
        T10Databases databases = T10Databases.decidedAtFirstUse(AppLifecycleObserver::effectiveDbTarget);
        KeyService keyService = new KeyService(databases.accounts(), databases.vault());

        for (AppConfig realmConfig : configs) {
            try {
                AppContext.registerRealm(realmConfig, databases, keyService);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] " + AppContext.get().getAllConfigs().size() + " active realm(s).");
        // No administrator created here: the databases are not settled yet (whenDatabasesKnown).
    }

    /** Whether this start's databases are settled and go together (StructureBoot#isEstablished). */
    public static boolean databasesEstablished() {
        return STRUCTURE.isEstablished();
    }

    /**
     * The instance named by the default realm recorded in the system properties — the restore path of
     * a Quarkus dev-mode reload, where the host's realms are not registered again before T10 starts.
     *
     * @return whether it was given
     */
    private static boolean restoreInstance() {
        int realmCount = Integer.parseInt(System.getProperty("t10.cfg.realmCount", "0"));
        if (realmCount == 0 || HostDeclarations.hasHostRealm()) {
            return false;
        }
        for (int i = 0; i < realmCount; i++) {
            String json = System.getProperty("t10.cfg.initialiseApp." + i);
            if (json == null || json.isBlank()) {
                continue;
            }
            try {
                // Read as recorded: its secrets stay sealed, the instance is not one of them.
                String instance = GSON.fromJson(json, AppConfig.class).getInstance();
                if (instance != null) {
                    T10Instance.give(instance);
                    return true;
                }
            } catch (RuntimeException e) {
                LogAPI.warnFor("T10", "AppLifecycleObserver", "[T10] Realm " + i + " of the System Properties unreadable: "
                        + e.getMessage());
            }
        }
        return false;
    }

    /**
     * Requires a default realm, its class giving an instance() (resolved via
     * AppContext.resolveDefaultRealm — the AppConfig itself is the source of truth, so registration
     * order doesn't matter).
     */
    public static void requireExplicitDefaultRealm() {
        if (AppContext.isInitialized() && AppContext.get().resolveDefaultRealm().isEmpty()) {
            throw new IllegalStateException(
                    "[T10] No default realm declared. The internal T10 realm (locked) cannot "
                            + "serve as a fallback. Declare your application realm as the default: "
                            + "a realm class whose instance() returns it, declared with "
                            + "new RealmRegister().realm(YourRealm.class).register().");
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
                    LogAPI.warnFor("T10", "AppLifecycleObserver", "[T10] Missing JSON configuration for index " + i + ", ignored.");
                    continue;
                }

                try {
                    // Auto-deserialized via @JsonAdapter(ClassTypeAdapter.class) on the AppConfig
                    // record.
                    AppConfig config = unsealed(GSON.fromJson(appConfigJson, AppConfig.class));

                    AppContext.registerRealm(config, databases, keyService);
                    restored++;
                    LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] Realm restored from System Properties: " + config.getRealmId()
                            + " (RealmDefinition: " + (config.getRealmClass() != null ? config.getRealmClass().getSimpleName() : "DefaultRealm") + ")");
                } catch (RuntimeException e) {
                    // One realm that cannot be rebuilt must not take the application down with it.
                    LogAPI.errorFor("T10", "AppLifecycleObserver", "[T10] Realm not restored from System Properties (index "
                            + i + ") — ignored, the host will register it again: " + e.getMessage(), e);
                }
            }

            if (restored == 0) {
                // Nothing usable in the properties: say so, and let the caller fall through to the
                // in-memory branch rather than come up with no realms at all.
                LogAPI.warnFor("T10", "AppLifecycleObserver", "[T10] No realm restored from System Properties out of "
                        + realmCount + " announced — falling back to the host's registration.");
                return false;
            }

            LogAPI.infoFor("T10", "AppLifecycleObserver", "[T10] " + restored + " realm(s) out of " + realmCount
                    + " initialized from System Properties.");
            return true;

        } catch (Exception e) {
            // Same reasoning one level up: the restore path is best-effort by nature.
            LogAPI.errorFor("T10", "AppLifecycleObserver", "[T10] Cannot restore from System Properties — "
                    + "falling back to the host's registration.", e);
            return false;
        }
    }
}
