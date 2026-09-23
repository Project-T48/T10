package com.projectt48.T10.records;

import com.projectt48.T10.enums.SessionTimeout;

import java.io.Serializable;

/**
 * Persisted, admin-editable override for the non-captcha AppConfig values (see
 * RealmConfigOverrideService / AppContext#registerAppConfig) — appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes.
 */
public record RealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                   boolean allowSelfRegistration, boolean loginDisabled, boolean defaultRealm,
                                   int sessionTimeoutMinutes)
        implements Serializable {

    /** {@code sessionTimeoutMinutes} value meaning "the administrator never set this". */
    public static final int SESSION_TIMEOUT_UNSET = 0;

    public RealmConfigOverride {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId est obligatoire pour un RealmConfigOverride.");
        }
        // Stored as a plain minute count rather than the SessionTimeout constant: a file written
        // before this setting existed has no such element and deserializes to 0.
        if (sessionTimeoutMinutes != SESSION_TIMEOUT_UNSET
                && SessionTimeout.fromMinutes(sessionTimeoutMinutes).getMinutes() != sessionTimeoutMinutes) {
            sessionTimeoutMinutes = SessionTimeout.DEFAULT.getMinutes();
        }
    }

    /** Whether an administrator actually chose a session timeout for this realm. */
    public boolean hasSessionTimeout() {
        return sessionTimeoutMinutes != SESSION_TIMEOUT_UNSET;
    }

    /** The stored minute count as its constant — never null. */
    public SessionTimeout sessionTimeout() {
        return SessionTimeout.fromMinutes(sessionTimeoutMinutes);
    }
}
