package com.projectt48.T10.records;

import com.projectt48.T10.enums.DatabaseType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.jetbrains.annotations.Contract;

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * poolMinimumIdle / poolMaximumSize / poolConnectionTimeoutMs configure the HikariCP pool built
 * by AccountDbManager. The 5-arg constructor uses sane defaults; use withPool(...) to customize.
 * <p>
 * {@code parameters} are handed to the JDBC driver as connection properties, for the two remote
 * types — the only way to require a verified TLS connection
 * ({@code withParameter("sslmode", "verify-full")} for PostgreSQL). They are ignored for H2_LOCAL,
 * whose URL carries the file encryption: a parameter there could switch it off.
 * <p>
 * <b>No secret travels as a parameter</b>: a key containing "password" is refused. Parameters are
 * shown in the admin screen — where the password deliberately is not — and stored in plain text.
 * <p>
 * The local H2 file lives in T10's data directory (T10_DATA_DIR, see AccountDbManager#dbDir): nothing
 * in this record moves it — see withH2Path. Serializable: this is persisted as XML (see
 * DbTargetConfigStore) when an admin overrides the host's own startup DB config (see
 * AppLifecycleObserver#effectiveDbTarget). Printed, the password is masked (toString).
 */
public record AccountDbConfig(
        DatabaseType type,
        @Nullable String host,
        int port,
        @Nullable String user,
        @Nullable String password,
        int poolMinimumIdle,
        int poolMaximumSize,
        long poolConnectionTimeoutMs,
        Map<String, String> parameters
) implements Serializable {
    public static final int DEFAULT_POOL_MINIMUM_IDLE = 2;
    public static final int DEFAULT_POOL_MAXIMUM_SIZE = 10;
    public static final long DEFAULT_POOL_CONNECTION_TIMEOUT_MS = 30_000;

    /**
     * Also the path a stored configuration is read back through: a file written before parameters
     * existed carries none, and comes back with an empty map rather than null.
     */
    public AccountDbConfig {
        parameters = normalizeParameters(parameters);
    }

    /**
     * Default constructor: encrypted local H2 (managed automatically by AccountDbManager).
     */
    public AccountDbConfig() {
        this(DatabaseType.H2_LOCAL, null, 0, null, null);
    }

    /**
     * Legacy 5-arg constructor (no explicit pool config, no h2Path override), kept for backward
     * compatibility — the pool and H2 location use the defaults above.
     */
    public AccountDbConfig(DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password) {
        this(type, host, port, user, password, DEFAULT_POOL_MINIMUM_IDLE, DEFAULT_POOL_MAXIMUM_SIZE, DEFAULT_POOL_CONNECTION_TIMEOUT_MS);
    }

    /**
     * Pool settings and no connection parameters — the shape this record had before parameters
     * existed, kept so no existing call changes.
     */
    public AccountDbConfig(DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password,
                           int poolMinimumIdle, int poolMaximumSize, long poolConnectionTimeoutMs) {
        this(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs, Map.of());
    }


    // =========================================================================
    // PUBLIC FACTORY METHODS
    // =========================================================================

    /**
     * Configuration for the default encrypted local H2 database.
     */
    public static AccountDbConfig h2Local() {
        return new AccountDbConfig();
    }

    /**
     * Configuration for a remote PostgreSQL database.
     */
    public static AccountDbConfig update(@Nonnull DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password , int poolMinimumIdle, int poolMaximumSize, long poolConnectionTimeoutMs) {
        return new AccountDbConfig(
                type,
                host,
                port,
                user,
                password,poolMinimumIdle,poolMaximumSize,poolConnectionTimeoutMs
        );
    }
    /**
     * Returns a new instance with custom pool parameters (other fields unchanged).
     */
    @Contract(pure = true)
    public AccountDbConfig withPool(int minimumIdle, int maximumSize, long connectionTimeoutMs) {
        return new AccountDbConfig(type, host, port, user, password, minimumIdle, maximumSize, connectionTimeoutMs, parameters);
    }

    /**
     * Returns a new instance with a different password (other fields unchanged). Prefer this over
     * rebuilding via the canonical constructor, which would silently reset any custom pool/h2Path
     * settings.
     */
    @Contract(pure = true)
    public AccountDbConfig withPassword(@Nullable String newPassword) {
        return new AccountDbConfig(type, host, port, user, newPassword, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs, parameters);
    }

    /**
     * Has no effect, and never had one: this record carries no H2 directory, so what comes back is this
     * configuration unchanged. The local H2 file lives in T10's data directory (T10_DATA_DIR). Kept so
     * existing calls still compile; each one is told in the log that its directory is ignored.
     *
     * @deprecated set {@code T10_DATA_DIR} to move T10's data, the local H2 file with it
     */
    @Deprecated(forRemoval = true)
    public AccountDbConfig withH2Path(@Nullable String h2Path) {
        com.projectt48.logFacility.LogAPI.warn("AccountDbConfig", "[T10] withH2Path(" + h2Path + ") sans effet : "
                + "le fichier H2 local est dans le répertoire de données de T10 (T10_DATA_DIR).");
        return this;
    }

    /**
     * The record's own form, the password masked. A record prints every component, and a configuration
     * that reached a log line, an exception message or a debugger took the database password with it —
     * PrefInitialiseCommon's printing included, since it prints this.
     */
    @Override
    public String toString() {
        return "AccountDbConfig[type=" + type + ", host=" + host + ", port=" + port + ", user=" + user
                + ", password=" + (password == null ? "null" : "******")
                + ", poolMinimumIdle=" + poolMinimumIdle + ", poolMaximumSize=" + poolMaximumSize
                + ", poolConnectionTimeoutMs=" + poolConnectionTimeoutMs + ", parameters=" + parameters + "]";
    }

    /**
     * Returns a new instance with one more connection parameter — replacing it if the key is
     * already there.
     *
     * @throws IllegalArgumentException if the key is blank or contains "password"
     */
    @Contract(pure = true)
    public AccountDbConfig withParameter(@Nonnull String key, @Nonnull String value) {
        Map<String, String> next = new LinkedHashMap<>(parameters);
        next.put(key, value);
        return withParameters(next);
    }

    /**
     * Returns a new instance whose connection parameters are exactly these — null means none.
     *
     * @throws IllegalArgumentException if a key is blank or contains "password"
     */
    @Contract(pure = true)
    public AccountDbConfig withParameters(@Nullable Map<String, String> newParameters) {
        return new AccountDbConfig(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs, newParameters);
    }

    private static Map<String, String> normalizeParameters(@Nullable Map<String, String> parameters) {
        if (parameters == null || parameters.isEmpty()) {
            return Map.of();
        }
        // Insertion order kept: the admin screen shows these back one per line.
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String key = (entry.getKey() == null) ? "" : entry.getKey().trim();
            if (key.isEmpty()) {
                throw new IllegalArgumentException("[T10] Paramètre de connexion sans nom.");
            }
            if (key.toLowerCase(Locale.ROOT).contains("password")) {
                throw new IllegalArgumentException("[T10] Paramètre de connexion refusé : [" + key + "]. Un secret ne "
                        + "passe pas par les paramètres — ils sont affichés dans l'écran d'administration et "
                        + "enregistrés en clair.");
            }
            copy.put(key, Objects.requireNonNullElse(entry.getValue(), ""));
        }
        return Collections.unmodifiableMap(copy);
    }
}
