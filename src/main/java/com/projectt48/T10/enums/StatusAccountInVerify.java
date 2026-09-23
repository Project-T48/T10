package com.projectt48.T10.enums;

/** Where an account creation stands (see AccountVerifiedService, confAccountBlobVerif). */
public enum StatusAccountInVerify {

    /** Filed, waiting for somebody to validate it. */
    noVerified,

    /** Validated: the account exists. */
    verified,

    /**
     * Refused — by the owner of the address, by an administrator, or by T10 itself when the account
     * could no longer be created (the username was taken in the meantime).
     */
    rejected,

    /** A refusal its author took back: the address may register on that realm again. */
    reopened
}
