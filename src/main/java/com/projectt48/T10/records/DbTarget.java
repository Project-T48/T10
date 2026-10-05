package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * Where one of T10's databases is (T10DbTargets) — either described ({@link DbConfig}: T10 builds
 * and owns the pool) or supplied by the application ({@link #of(DataSource)}: the application's own
 * pool, which T10 uses and never closes).
 */
public record DbTarget(@Nullable DbConfig dbConfig, @Nullable DataSource dataSource) {

    public DbTarget {
        if (dbConfig != null && dataSource != null) {
            throw new IllegalArgumentException("[T10] Database both described and supplied: only one of the two. "
                    + "The DataSource supplied by the application would make the description pointless.");
        }
    }

    /** A database T10 builds itself from this description — see DbConfig. */
    public DbTarget(@Nullable DbConfig dbConfig) {
        this(dbConfig, null);
    }

    /**
     * The application's own pool — libertyDbConnect's {@code libertyDbApi.dataSource(...)}, a
     * container's DataSource, any JDBC pool.
     */
    public static DbTarget of(DataSource dataSource) {
        return new DbTarget(null, Objects.requireNonNull(dataSource, "dataSource"));
    }
}
