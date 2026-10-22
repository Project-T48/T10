package com.projectt48.T10.enums;

/** What became of the installation's administrator replacing its derived address (Admin#changeInitialAdminEmail). */
public enum AdminEmailChange {
    /** The identity carries the new address, on every realm. */
    CHANGED,
    /** Not this realm's auto-created administrator, or its address is already a real one. */
    NOT_ALLOWED,
    /** Not an address, or a derived one again. */
    INVALID_ADDRESS,
    /** The password of this realm's account is not that one. */
    WRONG_PASSWORD,
    /** Another identity holds that address, or a request waits on it. */
    ADDRESS_TAKEN,
    /** A request waits on the current address: settled first, or it would wait for nobody. */
    REQUEST_WAITING
}
