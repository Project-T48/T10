package com.projectt48.T10.enums;

/**
 * Where an account creation stands (see AccountVerifiedService, confAccountBlobVerif).
 * <p>
 * Names are persisted as they are written here — a rename is a data migration, not a refactor.
 */
public enum StatusAccountInVerify {

    /** Filed, waiting for somebody to validate it. The only state that still holds a document. */
    noVerified,

    /** Validated: the account exists. What is left of the request is a trace, until it is purged. */
    verified,

    /**
     * Refused — by the owner of the address, by an administrator, or by T10 itself when the account
     * could no longer be created (the username was taken in the meantime). Never becomes an account;
     * the row waits for the purge so the person is told what happened to their request.
     * <p>
     * <b>A refusal is not undone by waiting.</b> It keeps that address off that realm until the
     * person whose address it is lifts it — see {@link #reopened}.
     */
    rejected,

    /**
     * A refusal its author took back: the address may register on that realm again.
     * <p>
     * A status rather than a deletion, so the trace of what was filed and refused survives the
     * reopening — what happened to an address on a realm is worth keeping even once it is allowed
     * again. The row stops blocking, and a new registration files a new one beside it.
     */
    reopened
}
