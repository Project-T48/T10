package com.projectt48.T10.enums;

/** Where a change of configuration came from (ConfigHistoryService). */
public enum ConfigOrigin {
    /** The values of the realm's class, applied for a configId never applied before — or seeded at the first start. */
    CODE,
    /** A screen of T10 or a call to its API: an administrator, or the application's code. */
    ADMIN
}
