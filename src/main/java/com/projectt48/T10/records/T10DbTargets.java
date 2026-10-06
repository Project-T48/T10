package com.projectt48.T10.records;

import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.T10Databases;
import jakarta.annotation.Nullable;

/**
 * Where the host puts T10's three databases (docs/PLAN-TROIS-BASES.md): the accounts, the vault —
 * hashes and encryption keys — and the configuration. A seed, read at the first start only
 * (docs/PLAN-STRUCTURE-BASES.md): the recorded structure prevails afterwards, save the application's
 * own pools, handed over at every start.
 */
public record T10DbTargets(@Nullable DbTarget accounts, @Nullable DbTarget vault,
                           @Nullable DbTarget configuration) {

    /** None given: each database is T10's choice. */
    public static T10DbTargets none() {
        return new T10DbTargets(null, null, null);
    }

    /** What the host gave for this database, null when nothing. */
    public @Nullable DbTarget get(DbStore store) {
        if (store.equals(T10Databases.ACCOUNTS)) {
            return accounts;
        }
        if (store.equals(T10Databases.VAULT)) {
            return vault;
        }
        if (store.equals(T10Databases.CONFIGURATION)) {
            return configuration;
        }
        throw new IllegalArgumentException("[T10] Unknown database: " + store.name());
    }
}
