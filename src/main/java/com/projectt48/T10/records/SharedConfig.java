package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * Configuration shared by every realm: the database T10 connects to — either described
 * ({@link AccountDbConfig}: T10 builds and owns the pool) or supplied by the application
 * ({@link #of(DataSource)}: the application's own pool, which T10 uses and never closes).
 */
public record SharedConfig(@Nullable AccountDbConfig dbConfig, @Nullable DataSource dataSource) {

    public SharedConfig {
        if (dbConfig != null && dataSource != null) {
            throw new IllegalArgumentException("[T10] Base décrite et base fournie à la fois : un seul des deux. "
                    + "La DataSource fournie par l'application rendrait la description sans effet.");
        }
    }

    /** A database T10 builds itself from this description — see AccountDbConfig. */
    public SharedConfig(@Nullable AccountDbConfig dbConfig) {
        this(dbConfig, null);
    }

    /**
     * The application's own pool — libertyDbConnect's {@code libertyDbApi.dataSource(...)}, a
     * container's DataSource, any JDBC pool.
     */
    public static SharedConfig of(DataSource dataSource) {
        return new SharedConfig(null, Objects.requireNonNull(dataSource, "dataSource"));
    }
}
