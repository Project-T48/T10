package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * What T10 remembers about an account beyond its columns, sealed in confUserRealm.blobAccount: one
 * document, so that remembering something more is a new component here, not a new column. A
 * component a document written before it does not carry reads as its empty value.
 *
 * @param passwordChangedAt when the password was last written, epoch milliseconds;
 * {@link #UNKNOWN} for an account older than this memory
 * @param passwordChangeDemandedAt when an administrator last demanded a new password, epoch
 * milliseconds, {@link #UNKNOWN} when none did: a password older than that has to go
 */
public record AccountBlob(long passwordChangedAt, long passwordChangeDemandedAt) implements Serializable {

    /** A date nothing was recorded for. */
    public static final long UNKNOWN = 0L;

    /** An account nothing is remembered about yet. */
    public static final AccountBlob EMPTY = new AccountBlob(UNKNOWN, UNKNOWN);

    public AccountBlob {
        passwordChangedAt = Math.max(passwordChangedAt, UNKNOWN);
        passwordChangeDemandedAt = Math.max(passwordChangeDemandedAt, UNKNOWN);
    }

    public boolean knowsPasswordAge() {
        return passwordChangedAt != UNKNOWN;
    }

    public AccountBlob withPasswordChangedAt(long at) {
        return new AccountBlob(at, passwordChangeDemandedAt);
    }

    public AccountBlob withPasswordChangeDemandedAt(long at) {
        return new AccountBlob(passwordChangedAt, at);
    }
}
