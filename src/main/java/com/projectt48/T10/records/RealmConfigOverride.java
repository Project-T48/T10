package com.projectt48.T10.records;

import com.projectt48.T10.enums.SessionTimeout;

import java.io.Serializable;

/**
 * Persisted, admin-editable override for the non-captcha AppConfig values (see
 * RealmConfigOverrideService / AppContext#registerAppConfig) — appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes. Merged onto the host's static AppConfig at
 * registration time (register() gives priority to this saved data over whatever the host's own
 * startup code passed), not lazily on every read like CaptchaConfig — so every existing
 * AppConfig getter (isLoginAllowed(), isSelfRegistrationAllowed(), isDefaultRealm()...) already
 * sees the effective value, no extra call-site changes needed.
 * <p>
 * realmClass and captcha are intentionally excluded: realmClass is how the realm is identified
 * in the first place (not admin-editable), captcha has its own dedicated table (CaptchaConfig).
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
        // before this setting existed has no such element and deserializes to 0. An enum name
        // would have had to survive being absent AND being renamed.
        //
        // ZERO IS PRESERVED, deliberately. It is the difference between "the admin never decided"
        // and "the admin chose 30 minutes", and the override always wins over the host's static
        // AppConfig — so collapsing the two made every pre-existing installation silently ignore
        // AppConfig.withSessionTimeout() until someone happened to save the realm form.
        // Only a non-zero value that matches no option is repaired.
        if (sessionTimeoutMinutes != SESSION_TIMEOUT_UNSET
                && SessionTimeout.fromMinutes(sessionTimeoutMinutes).getMinutes() != sessionTimeoutMinutes) {
            sessionTimeoutMinutes = SessionTimeout.DEFAULT.getMinutes();
        }
    }

    /** Whether an administrator actually chose a session timeout for this realm. */
    public boolean hasSessionTimeout() {
        return sessionTimeoutMinutes != SESSION_TIMEOUT_UNSET;
    }

    /**
     * The stored minute count as its constant — never null. Falls back to
     * {@link SessionTimeout#DEFAULT} when nothing was set, so display code needs no special case;
     * callers deciding whether to OVERRIDE the host's value must consult
     * {@link #hasSessionTimeout()} instead.
     */
    public SessionTimeout sessionTimeout() {
        return SessionTimeout.fromMinutes(sessionTimeoutMinutes);
    }
}
