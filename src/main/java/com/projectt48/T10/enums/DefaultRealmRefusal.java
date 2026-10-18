package com.projectt48.T10.enums;

/** Why the default realm cannot be changed from a realm, or to a realm (Realms#defaultRealmRefusal). */
public enum DefaultRealmRefusal {
    /** Only the default realm changes what belongs to the whole installation. */
    NOT_FROM_DEFAULT_REALM,
    /**
     * The default realm is declared withDeleteOldConfig(): its code is redone at every start, the
     * default realm with it — a choice would never hold.
     */
    DEFAULT_RESETS_AT_START,
    /** That realm is declared withDeleteOldConfig(): its settings, and such a choice, never survive a start. */
    TARGET_RESETS_AT_START,
    /** Not a realm anyone logs into: the technical realm, or one not registered. */
    NOT_ELIGIBLE
}
