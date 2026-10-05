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
 * poolMinimumIdle / poolMaximumSize / poolConnectionTimeoutMs configure the HikariCP pool built by
 * DbManager.
 */
public record DbConfig(
        DatabaseType type,
        @Nullable String host,
        int port,
        @Nullable String user,
        @Nullable String password,
        int poolMinimumIdle,
        int poolMaximumSize,
        long poolConnectionTimeoutMs,
        Map<String, String> parameters,
        @Nullable String database,
        @Nullable String schema
) implements Serializable {
    public static final int DEFAULT_POOL_MINIMUM_IDLE = 2;
    public static final int DEFAULT_POOL_MAXIMUM_SIZE = 10;
    public static final long DEFAULT_POOL_CONNECTION_TIMEOUT_MS = 30_000;

    /**
     * Also the path a stored configuration is read back through: a file written before parameters
     * existed carries none, and comes back with an empty map rather than null.
     */
    public DbConfig {
        parameters = normalizeParameters(parameters);
    }

    /** Default constructor: encrypted local H2 (managed automatically by DbManager). */
    public DbConfig() {
        this(DatabaseType.H2_LOCAL, null, 0, null, null);
    }

    /**
     * Legacy 5-arg constructor (no explicit pool config, no h2Path override), kept for backward
     * compatibility — the pool and H2 location use the defaults above.
     */
    public DbConfig(DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password) {
        this(type, host, port, user, password, DEFAULT_POOL_MINIMUM_IDLE, DEFAULT_POOL_MAXIMUM_SIZE, DEFAULT_POOL_CONNECTION_TIMEOUT_MS);
    }

    /**
     * Pool settings and no connection parameters — the shape this record had before parameters
     * existed, kept so no existing call changes.
     */
    public DbConfig(DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password,
                           int poolMinimumIdle, int poolMaximumSize, long poolConnectionTimeoutMs) {
        this(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs, Map.of());
    }

    /**
     * The shape this record had before a database and a schema could be named: T10's defaults for
     * both (DbManager).
     */
    public DbConfig(DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password,
                    int poolMinimumIdle, int poolMaximumSize, long poolConnectionTimeoutMs, Map<String, String> parameters) {
        this(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs, parameters,
                null, null);
    }

    // =========================================================================
    // PUBLIC FACTORY METHODS
    // =========================================================================

    /** Configuration for the default encrypted local H2 database. */
    public static DbConfig h2Local() {
        return new DbConfig();
    }

    /** Configuration for a remote PostgreSQL database. */
    public static DbConfig update(@Nonnull DatabaseType type, @Nullable String host, int port, @Nullable String user, @Nullable String password , int poolMinimumIdle, int poolMaximumSize, long poolConnectionTimeoutMs) {
        return new DbConfig(
                type,
                host,
                port,
                user,
                password,poolMinimumIdle,poolMaximumSize,poolConnectionTimeoutMs
        );
    }
    /** Returns a new instance with custom pool parameters (other fields unchanged). */
    @Contract(pure = true)
    public DbConfig withPool(int minimumIdle, int maximumSize, long connectionTimeoutMs) {
        return new DbConfig(type, host, port, user, password, minimumIdle, maximumSize, connectionTimeoutMs, parameters,
                database, schema);
    }

    /** Returns a new instance with a different password (other fields unchanged). */
    @Contract(pure = true)
    public DbConfig withPassword(@Nullable String newPassword) {
        return new DbConfig(type, host, port, user, newPassword, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs,
                parameters, database, schema);
    }

    /**
     * Returns a new instance on this database of its server — PostgreSQL, H2 server; null for T10's
     * default (DbManager).
     */
    @Contract(pure = true)
    public DbConfig withDatabase(@Nullable String newDatabase) {
        return new DbConfig(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs,
                parameters, newDatabase, schema);
    }

    /**
     * Returns a new instance in this schema of its database; null for T10's default, the name of
     * the T10 database it holds (DbManager).
     */
    @Contract(pure = true)
    public DbConfig withSchema(@Nullable String newSchema) {
        return new DbConfig(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs,
                parameters, database, newSchema);
    }

    /** The record's own form, the password masked. */
    @Override
    public String toString() {
        return "DbConfig[type=" + type + ", host=" + host + ", port=" + port + ", user=" + user
                + ", password=" + (password == null ? "null" : "******")
                + ", poolMinimumIdle=" + poolMinimumIdle + ", poolMaximumSize=" + poolMaximumSize
                + ", poolConnectionTimeoutMs=" + poolConnectionTimeoutMs + ", parameters=" + parameters
                + ", database=" + database + ", schema=" + schema + "]";
    }

    /**
     * Returns a new instance with one more connection parameter — replacing it if the key is
     * already there.
     *
     * @throws IllegalArgumentException if the key is blank or contains "password"
     */
    @Contract(pure = true)
    public DbConfig withParameter(@Nonnull String key, @Nonnull String value) {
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
    public DbConfig withParameters(@Nullable Map<String, String> newParameters) {
        return new DbConfig(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs,
                newParameters, database, schema);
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
                throw new IllegalArgumentException("[T10] Connection parameter without a name.");
            }
            if (key.toLowerCase(Locale.ROOT).contains("password")) {
                throw new IllegalArgumentException("[T10] Connection parameter refused: [" + key + "]. A secret does not "
                        + "go through the parameters — they are displayed in the administration screen and "
                        + "stored in clear text.");
            }
            copy.put(key, Objects.requireNonNullElse(entry.getValue(), ""));
        }
        return Collections.unmodifiableMap(copy);
    }
}
