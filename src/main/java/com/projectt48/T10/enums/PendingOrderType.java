package com.projectt48.T10.enums;

/** What an account asked to have done at its next connection (userPendingOrder). */
public enum PendingOrderType {

    /** Replace this account's rescue keys with a new set. */
    resetKey,

    /** Top this account's rescue keys up to a full set. */
    addKey,

    /** Export this account's data, the application's included. */
    exportData,

    /** Erase this realm's account: the application's data first, then T10's. */
    eraseAccount,

    /** Erase the whole identity, anchored on the realm it was asked from: the application first. */
    eraseIdentity;

    /** An erasure stands alone: asking for one replaces every other order, and blocks new ones. */
    public boolean isErasure() {
        return this == eraseAccount || this == eraseIdentity;
    }

    /** Key orders expire on the realm's retention; what a person is owed does not. */
    public boolean expires() {
        return !needsTheHost();
    }

    /** Whether the application must agree before T10 carries it out. */
    public boolean needsTheHost() {
        return switch (this) {
            case resetKey, addKey -> false;
            case exportData, eraseAccount, eraseIdentity -> true;
        };
    }
}
