package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * Configuration shared by every realm: the database T10 connects to — either described
 * ({@link AccountDbConfig}: T10 builds and owns the pool) or supplied by the application
 * ({@link #of(DataSource)}: the application's own pool, which T10 uses and never closes).
 * <p>
 * Never both: a description next to a supplied pool would leave one of them silently unused.
 * Neither means T10's default, the encrypted local H2.
 * <p>
 * It used to carry a port as well, which only ever served {@code run()} — T10 starting Quarkus for
 * its own tests. The application runs its own server; the port was never T10's to decide.
 */
public record PrefInitialiseCommon(@Nullable AccountDbConfig dbConfig, @Nullable DataSource dataSource) {

    public PrefInitialiseCommon {
        if (dbConfig != null && dataSource != null) {
            throw new IllegalArgumentException("[T10] Base décrite et base fournie à la fois : un seul des deux. "
                    + "La DataSource fournie par l'application rendrait la description sans effet.");
        }
    }

    /**
     * A database T10 builds itself from this description — see AccountDbConfig.
     */
    public PrefInitialiseCommon(@Nullable AccountDbConfig dbConfig) {
        this(dbConfig, null);
    }

    /**
     * The application's own pool — libertyDbConnect's {@code libertyDbApi.dataSource(...)}, a
     * container's DataSource, any JDBC pool. T10 runs its migrations on it and never closes it. It
     * must point at H2 or PostgreSQL, the two engines T10's schema is written for; anything else is
     * refused at the first connection.
     */
    public static PrefInitialiseCommon of(DataSource dataSource) {
        return new PrefInitialiseCommon(null, Objects.requireNonNull(dataSource, "dataSource"));
    }
}
