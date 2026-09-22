package com.projectt48.T10.context;

import com.google.gson.Gson;
import com.projectt48.T10.Service.Key;
import com.projectt48.T10.api.RealmRegister;
import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.functions.AccountRequestPurge;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.T10Version;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.T10.functions.DbTargetConfigStore;
import com.projectt48.T10.records.AccountDbConfig;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.PrefInitialiseCommon;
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
     * <p>
     * This is what survives a <b>Quarkus dev-mode reload</b>. A reload builds a fresh application
     * classloader: every static is reset, PENDING comes back empty, and the host's own
     * {@code register()} call does not run again because it lives in the host's startup code, not
     * in a CDI bean. System properties belong to the JVM rather than the classloader, so they are
     * still there — {@code initialize()} then takes its System-Properties branch and the realms
     * come back.
     * <p>
     * Called from {@code register()}: the branch once existed with only a test-only path feeding
     * it, so in production a reload simply lost every realm and every configuration ("Aucune
     * configuration T10 trouvée").
     * <p>
     * Each copy's captcha secret is sealed first (see {@link #sealed}).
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
     * <p>
     * System properties are readable by any code in the JVM and published by its management interface
     * — JMX's Runtime MXBean, {@code jcmd VM.system_properties} — and every register() wrote the
     * captcha secret there in clear. SecretCipher's key stays in T10's data directory.
     * <p>
     * If sealing fails, the secret is left out rather than written in clear: a dev-mode reload then
     * comes back without it, and says so at startup (RealmConfigValidator).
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
            LogAPI.warn("AppLifecycleObserver", "[T10] Secret captcha du realm [" + config.getRealmId()
                    + "] non chiffrable pour la copie de rechargement : omis de cette copie. " + e.getMessage());
            return config.withCaptcha(config.getCaptchaProvider(), config.getCaptchaSiteKey(), null);
        }
    }

    /** The persisted copy with its captcha secret back in clear — the reverse of {@link #sealed}. */
    static AppConfig unsealed(AppConfig config) {
        String secret = config.getCaptchaSecretKey();
        if (!SecretCipher.isSealed(secret)) {
            return config;
        }
        return config.withCaptcha(config.getCaptchaProvider(), config.getCaptchaSiteKey(),
                SecretCipher.unseal(secret));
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

    /**
     * Where T10's database comes from, asked for the first time it is used (see
     * AccountDbManager#decidedAtFirstUse). In order:
     * <ol>
     *   <li>a DataSource the application supplied — its code owns that decision, so a target an
     *       administrator saved from the panel is ignored, and the log says so;</li>
     *   <li>the target an administrator saved from the panel (DbTargetConfigStore);</li>
     *   <li>the AccountDbConfig the application described;</li>
     *   <li>the encrypted local H2.</li>
     * </ol>
     * Read from AccountModuleInitializer's live value, not the copy TargetUrlCache keeps in the
     * Vaadin context: that copy is taken when Vaadin starts, which can be before the application
     * called commonPref(...).
     */
    static PrefInitialiseCommon effectiveDbTarget() {
        PrefInitialiseCommon common = RealmRegister.getInitialiseCommon();
        Optional<AccountDbConfig> adminTarget = DbTargetConfigStore.load();
        if (common.dataSource() != null) {
            if (adminTarget.isPresent()) {
                LogAPI.warn("AppLifecycleObserver", "[T10] Cible de base enregistrée depuis le panel ignorée : la base "
                        + "est fournie par l'application (PrefInitialiseCommon.of).");
            }
            return common;
        }
        AccountDbConfig described = adminTarget.orElseGet(() -> (common.dbConfig() != null)
                ? decryptDbConfigPassword(common.dbConfig())
                : AccountDbConfig.h2Local());
        return new PrefInitialiseCommon(described);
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

        List<RealmRegister> configs = RealmRegister.getPending();

        // 1. System Properties: the restore path of a Quarkus dev-mode reload, where PENDING comes back
        // holding T10's own realm only. When the host's registrations are here in memory — the first
        // register() under Tomcat writes the properties and initialises right after — they are the
        // source of truth, not a copy of them round-tripped through JSON.
        int realmCount = Integer.parseInt(System.getProperty("t10.cfg.realmCount", "0"));
        if (realmCount > 0 && !hostRealmPending(configs)) {
            LogAPI.info("AppLifecycleObserver", "Récupération de " + realmCount + " realm(s) T10 via les System Properties...");
            if (loadFromSystemProperties(realmCount)) {
                AdminAccountBootstrap.ensureAdminAccounts();
                AccountRequestPurge.start();
                com.projectt48.T10.api.Orders.wireHostAgreement();
                return;
            }
            // Nothing restorable: fall through to the host's in-memory registrations rather than
            // come up with no realms — or, worse, refuse to boot over a stale cache.
        }

        // 2. Direct in-memory registrations.
        if (configs.isEmpty()) {
            LogAPI.warn("AppLifecycleObserver", "Aucune configuration T10 trouvée.");
            return;
        }
        // Which database is decided the first time it is used, not now — see
        // AccountDbManager#decidedAtFirstUse and effectiveDbTarget.
        AccountDbManager dbManager = AccountDbManager.decidedAtFirstUse(AppLifecycleObserver::effectiveDbTarget);
        Key keyService = new Key(dbManager);

        for (RealmRegister cfg : configs) {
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

        // Started once the realms exist: the sweep reads each realm's own delay to know what it
        // has to delete (see AccountRequestPurge).
        AccountRequestPurge.start();
        com.projectt48.T10.api.Orders.wireHostAgreement();


    }

    /** Whether a realm of the host — not T10's own technical one — is among the pending registrations. */
    private static boolean hostRealmPending(List<RealmRegister> pending) {
        return pending.stream()
                .flatMap(module -> module.getRealmConfigs().values().stream())
                .anyMatch(config -> config != null && !config.isTechnicalRealm());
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
                            + "AccountModuleInitializer.appPref(...) avant .register().");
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
            // 1-2. The database, decided at first use — same as initialize() above.
            AccountDbManager dbManager = AccountDbManager.decidedAtFirstUse(AppLifecycleObserver::effectiveDbTarget);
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
                    AppConfig config = unsealed(GSON.fromJson(appConfigJson, AppConfig.class));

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
