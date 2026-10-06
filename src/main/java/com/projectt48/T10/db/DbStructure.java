package com.projectt48.T10.db;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Where T10's three databases are, as T10 keeps it (docs/PLAN-STRUCTURE-BASES.md): seeded once by the
 * application's initialisation code, then changed by the DevCenter's structure screen only.
 */
public record DbStructure(DbPlace accounts, DbPlace vault, DbPlace configuration) {

    public DbStructure {
        Objects.requireNonNull(accounts, "accounts");
        Objects.requireNonNull(vault, "vault");
        Objects.requireNonNull(configuration, "configuration");
    }

    /** The place of this database. */
    public DbPlace get(DbStore store) {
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

    /** The same structure, this database put elsewhere. */
    public DbStructure with(DbStore store, DbPlace place) {
        Objects.requireNonNull(place, "place");
        return new DbStructure(store.equals(T10Databases.ACCOUNTS) ? place : accounts,
                store.equals(T10Databases.VAULT) ? place : vault,
                store.equals(T10Databases.CONFIGURATION) ? place : configuration);
    }

    /** Each database's place, in the order they are shown. */
    public Map<DbStore, DbPlace> places() {
        Map<DbStore, DbPlace> places = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            places.put(store, get(store));
        }
        return places;
    }
}
