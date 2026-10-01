package com.projectt48.T10.db;

import java.util.Objects;

/**
 * A column of another database that names entries of the coffre — what VaultOrphanSweep reads to
 * know which entries are still somebody's.
 *
 * @param store the database the column is in
 * @param kind how the column names its entry
 */
public record VaultReference(DbStore store, String table, String column, Kind kind) {

    /** How a column names a coffre entry. */
    public enum Kind {
        /** The idHash of an entry of confHashValueVault. */
        HASH,
        /** The idTransaction of an entry of confEncryptKeyVault. */
        KEY,
        /** A value encrypted with a key of confEncryptKeyVault, which names it inside. */
        ENCRYPTED
    }

    public VaultReference {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(kind, "kind");
    }
}
