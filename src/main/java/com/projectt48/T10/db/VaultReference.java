package com.projectt48.T10.db;

import jakarta.annotation.Nullable;

import java.util.Objects;

/**
 * A column of another database that names entries of the vault — what VaultOrphanSweep reads to
 * know which entries are still somebody's, and LostSecrets to find the rows naming one it lost.
 *
 * @param store the database the column is in
 * @param kind how the column names its entry
 * @param onLost what the repair of lost secrets does to a row whose entry the vault lost
 * @param realmColumn the column holding the realm the row belongs to
 * @param whoColumn the column naming what the row is about — an account, a provider, a request;
 * null when the realm says it all
 */
public record VaultReference(DbStore store, String table, String column, Kind kind, OnLost onLost,
                             String realmColumn, @Nullable String whoColumn) {

    /** How a column names a vault entry. */
    public enum Kind {
        /** The idHash of an entry of confHashValueVault. */
        HASH,
        /** The idTransaction of an entry of confEncryptKeyVault. */
        KEY,
        /** A value encrypted with a key of confEncryptKeyVault, which names it inside. */
        ENCRYPTED
    }

    /** What becomes of a row whose vault entry is lost, once its repair is switched on. */
    public enum OnLost {
        /**
         * The column receives SecretState#MARKER: the row stays — an account, a provider, a captcha
         * — and reads the secret as lost, which always refuses.
         */
        MARK,
        /**
         * The row goes: it is nothing but that secret (a rescue key, a trusted device, an API token,
         * a request waiting), and without it, it can never be used again.
         */
        DELETE_ROW
    }

    public VaultReference {
        Objects.requireNonNull(store, "store");
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(onLost, "onLost");
        Objects.requireNonNull(realmColumn, "realmColumn");
    }
}
