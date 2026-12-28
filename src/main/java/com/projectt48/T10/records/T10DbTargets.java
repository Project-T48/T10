package com.projectt48.T10.records;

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
}
