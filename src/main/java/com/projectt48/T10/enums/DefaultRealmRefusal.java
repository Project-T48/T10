package com.projectt48.T10.enums;

/** Why the default realm cannot be changed from a realm, or to a realm (Realms#defaultRealmRefusal). */
public enum DefaultRealmRefusal {
    /** Only the default realm changes what belongs to the whole installation. */
    NOT_FROM_DEFAULT_REALM,
    /** Not a realm anyone logs into: the technical realm, or one not registered. */
    NOT_ELIGIBLE
}
