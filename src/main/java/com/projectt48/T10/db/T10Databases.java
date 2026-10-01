package com.projectt48.T10.db;

import java.util.Objects;

/**
 * T10's three databases (docs/PLAN-TROIS-BASES.md): who exists and where ({@code comptes}), what
 * proves it — hashes and encryption keys, named by opaque ids only ({@code coffre}) — and how the
 * installation behaves ({@code configuration}).
 */
public record T10Databases(AccountDbManager comptes, AccountDbManager coffre, AccountDbManager configuration) {

    public T10Databases {
        Objects.requireNonNull(comptes, "comptes");
        Objects.requireNonNull(coffre, "coffre");
        Objects.requireNonNull(configuration, "configuration");
    }

    /** The three on one database: what T10 ran on before each had its own. */
    public static T10Databases single(AccountDbManager database) {
        return new T10Databases(database, database, database);
    }
}
