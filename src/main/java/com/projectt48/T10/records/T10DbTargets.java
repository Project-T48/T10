package com.projectt48.T10.records;

import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.T10Databases;
import jakarta.annotation.Nullable;

/**
 * Where the host puts T10's three databases (docs/PLAN-TROIS-BASES.md): the accounts, the coffre —
 * hashes and encryption keys — and the configuration. Each on its own schema, with its own
 * credentials, ideally its own machine: two of them sharing a login or a place are refused at
 * startup.
 * <p>
 * A database left null is T10's choice: the target an administrator saved for it from the
 * DevCenter, or else its own encrypted local H2 file.
 */
public record T10DbTargets(@Nullable DbTarget comptes, @Nullable DbTarget coffre,
                           @Nullable DbTarget configuration) {

    /** None given: each database is T10's choice. */
    public static T10DbTargets none() {
        return new T10DbTargets(null, null, null);
    }

    /** What the host gave for this database, null when nothing. */
    public @Nullable DbTarget get(DbStore store) {
        if (store.equals(T10Databases.COMPTES)) {
            return comptes;
        }
        if (store.equals(T10Databases.COFFRE)) {
            return coffre;
        }
        if (store.equals(T10Databases.CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] Base inconnue : " + store.name());
    }
}
