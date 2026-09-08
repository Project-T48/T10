package com.projectt48.T10.records;

import com.projectt48.T10.enums.DatabaseType;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.jetbrains.annotations.Contract;

import java.io.Serializable;

/**
 * poolMinimumIdle / poolMaximumSize / poolConnectionTimeoutMs configure the HikariCP pool built
 * by AccountDbManager. The 5-arg constructor uses sane defaults; use withPool(...) to customize.
 * <p>
 * h2Path overrides where AccountDbManager stores the local H2 file (default: an OS-derived user
 * config directory, see AccountDbManager#dbDir) — null keeps that default. Only meaningful for
 * H2_LOCAL, ignored for H2_REMOTE/POSTGRESQL_REMOTE. Serializable: this is persisted as XML (see
 * DbTargetConfigStore) when an admin overrides the host's own startup DB config (see
 * AppLifecycleObserver#initialize).
 */
public record AccountDbConfig(
        DatabaseType type,
        @Nullable String host,
        int port,
        @Nullable String user,
        @Nullable String password,
        int poolMinimumIdle,
        int poolMaximumSize,
        long poolConnectionTimeoutMs
) implements Serializable {
    public static final int DEFAULT_POOL_MINIMUM_IDLE = 2;
    public static final int DEFAULT_POOL_MAXIMUM_SIZE = 10;
    public static final long DEFAULT_POOL_CONNECTION_TIMEOUT_MS = 30_000;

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
        return new AccountDbConfig(type, host, port, user, password, minimumIdle, maximumSize, connectionTimeoutMs);
    }

    /**
     * Returns a new instance with a different password (other fields unchanged). Prefer this over
     * rebuilding via the canonical constructor, which would silently reset any custom pool/h2Path
     * settings.
     */
    @Contract(pure = true)
    public AccountDbConfig withPassword(@Nullable String newPassword) {
        return new AccountDbConfig(type, host, port, user, newPassword, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs);
    }

    /**
     * Returns a new instance with a custom local H2 file directory (ignored for
     * POSTGRESQL_REMOTE) — other fields unchanged.
     */
    @Contract(pure = true)
    public AccountDbConfig withH2Path(@Nullable String h2Path) {
        return new AccountDbConfig(type, host, port, user, password, poolMinimumIdle, poolMaximumSize, poolConnectionTimeoutMs);
    }
}
