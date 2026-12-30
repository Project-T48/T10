package com.projectt48.T10.api;

import com.projectt48.T10.context.HostDeclarations;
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
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.Definitions;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.security.ServletRealmScanner;
import com.projectt48.logFacility.LogAPI;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Public entry point of the T10 module: {@link #register()} makes the realms declared (their classes)
 * known to T10, and the application runs its own server.
 */
public final class RealmRegister {

    private final List<AppConfig> declared = new ArrayList<>();

    /**
     * Whether T10 repairs the rows naming a secret its vault lost (docs/04-EXPLOITATION.md): an
     * account's password or second factor, an OIDC provider's secret, a captcha key marked lost; a
     * rescue key, a trusted device, an API token, a request waiting deleted. Off unless said here.
     * A seed: recorded at the first start that finds nothing recorded, then the DevCenter's
     * « Current database system » screen alone changes it.
     */
    public RealmRegister repairLostSecrets(boolean enabled) {
        HostDeclarations.repairLostSecrets(enabled);
        return this;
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
            // The one HostDeclarations always holds.
            return List.of(new AppConfig(T10.class).withTechnicalRealm());
        }
        return List.copyOf(this.declared);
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
            String other = HostDeclarations.realms().stream()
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
            HostDeclarations.takeFromDefaultRealm(Definitions.of(config.getRealmClass()));
        }
        List<AppConfig> added = declared.stream().filter(HostDeclarations::add).toList();
        if (!T10Instance.isGiven()) {
            LogAPI.infoFor("T10", "RealmRegister", "[T10] Realm(s) " + declared.stream().map(AppConfig::getRealmId).toList()
                    + " wait: T10 starts when its default realm registers, the one whose class gives an instance().");
            return;
        }
        AppLifecycleObserver.persistRealmConfigs(HostDeclarations.realms());

        try {
            if (!AppContext.isInitialized()) {
                AppLifecycleObserver.initialize();
            } else if (!added.isEmpty()) {
                T10Databases databases = AppContext.get().getDatabases();
                KeyService keyService = AppContext.get().getKeyService();
                for (AppConfig config : added) {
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
