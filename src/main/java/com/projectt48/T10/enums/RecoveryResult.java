package com.projectt48.T10.enums;

/** What became of a forgotten password (PasswordRecovery#complete). */
public enum RecoveryResult {
    /** The password is replaced, and every connection of the account closed. */
    CHANGED,
    /** The code or the rescue key is not good — never which one, nor whether the account exists. */
    PROOF_REFUSED,
    /** The realm's rule refuses the new password, or its confirmation differs. Nothing was spent. */
    PASSWORD_REFUSED,
    /** The new password is the one the account has: nothing would change. Nothing was spent. */
    PASSWORD_UNCHANGED,
    /** Nothing under way in this session, or for too long: start over. */
    NOT_STARTED
}
