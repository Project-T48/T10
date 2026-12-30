package com.projectt48.T10.context;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.interfaces.KeyServerSupport;
import com.projectt48.T10.realm.T10;
import com.projectt48.T10.records.AppConfig;
import com.projectt48.T10.records.KeyServerHealth;
import com.projectt48.T10.records.KeyServerSettings;
import com.projectt48.T10.records.T10DbTargets;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the application's code told T10 before it started (RealmRegister): its realms, and what the
 * default one gives for the whole installation.
 */
public final class HostDeclarations {

    private static final Map<String, AppConfig> REALMS = new LinkedHashMap<>();
    private static @Nullable T10DbTargets dbTargets;
    private static @Nullable String applicationName;
    private static @Nullable KeyServerSupport keyServerSupport;
    private static @Nullable Boolean repairLostSecrets;

    static {
        // T10's own realm: the one that always exists, which resolution falls back to before the
        // application has declared its default realm.
        AppConfig own = new AppConfig(T10.class).withTechnicalRealm();
        REALMS.put(own.getRealmId(), own);
    }

    private HostDeclarations() {
        // utility class
    }

    /** Adds a realm, once — false when it is there already. */
    public static synchronized boolean add(AppConfig config) {
        if (REALMS.putIfAbsent(config.getRealmId(), config) != null) {
            LogAPI.infoFor("T10", "HostDeclarations", "[T10] Realm already registered: " + config.getRealmId() + " (duplicate ignored).");
            return false;
        }
        LogAPI.infoFor("T10", "HostDeclarations", "[T10] Realm registered: " + config.getRealmId() + " (RealmDefinition: "
                + config.getRealmClass().getSimpleName() + ")");
        return true;
    }

    /** The realms declared so far, T10's own first. */
    public static synchronized List<AppConfig> realms() {
        return List.copyOf(REALMS.values());
    }

    /** Whether the application declared one — not T10's own technical realm. */
    static boolean hasHostRealm() {
        return realms().stream().anyMatch(config -> !config.isTechnicalRealm());
    }

    /**
     * What the default realm declares for the whole application, taken before anything of T10's
     * opens: where the databases are, its name in the configuration history, its key server.
     */
    public static synchronized void takeFromDefaultRealm(FullRealmDefinition definition) {
        T10DbTargets targets = definition.databases();
        String name = definition.application();
        dbTargets = targets;
        applicationName = (name == null || name.isBlank()) ? null : name.strip();
        keyServerSupport = definition instanceof KeyServerSupport support ? support : null;
    }

    public static synchronized void repairLostSecrets(boolean enabled) {
        repairLostSecrets = enabled;
    }

    /** What the application's code said of the repair of lost secrets — null when it said nothing. */
    public static synchronized @Nullable Boolean repairLostSecretsSeed() {
        return repairLostSecrets;
    }

    /** The key server the default realm gives (KeyServerSupport#keyServer), null when none. */
    public static @Nullable KeyServerSettings keyServerSeed() {
        KeyServerSupport support = keyServerSupport();
        return support == null ? null : support.keyServer();
    }

    /** What the application says of the key server it carries, null when nothing. */
    public static @Nullable KeyServerHealth keyServerHealth() {
        KeyServerSupport support = keyServerSupport();
        return support == null ? null : support.keyServerHealth();
    }

    private static synchronized @Nullable KeyServerSupport keyServerSupport() {
        return keyServerSupport;
    }

    /** The name the default realm gives the application (application()), null when none. */
    public static synchronized @Nullable String applicationName() {
        return applicationName;
    }

    /** Where the default realm puts T10's databases (databases()) — none given when it said nothing. */
    public static synchronized T10DbTargets dbTargets() {
        return dbTargets != null ? dbTargets : T10DbTargets.none();
    }
}
