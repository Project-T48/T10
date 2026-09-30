package com.projectt48.T10.records;

import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.SessionTimeout;

import java.io.Serializable;

/**
 * Persisted, admin-editable override for the non-captcha AppConfig values (see
 * RealmConfigOverrideService / AppContext#registerAppConfig) — appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes, accountVerification,
 * accountRequestMaxKeepMinutes.
 * <p>
 * The last three are plain numbers where 0 means "never set": a file written before a setting
 * existed has no such element, deserializes to 0, and the realm keeps what its code declares.
 *
 * @param accountVerification whether a registration waits for an administrator of the realm
 * (AppConfig#withAccountVerification): {@link #ACCOUNT_VERIFICATION_REQUIRED},
 * {@link #ACCOUNT_VERIFICATION_NOT_REQUIRED}, or {@link #ACCOUNT_VERIFICATION_UNSET}
 * @param accountRequestMaxKeepMinutes the longest a waiting request is kept, as an
 * AutomaticDeleteVerifiedAccount minute count, or {@link #ACCOUNT_REQUEST_MAX_KEEP_UNSET}
 */
public record RealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                   boolean allowSelfRegistration, boolean loginDisabled, boolean defaultRealm,
                                   int sessionTimeoutMinutes, int accountVerification,
                                   int accountRequestMaxKeepMinutes)
        implements Serializable {

    /** {@code sessionTimeoutMinutes} value meaning "the administrator never set this". */
    public static final int SESSION_TIMEOUT_UNSET = 0;

    /** {@code accountVerification}: never set — the realm keeps what its code declares. */
    public static final int ACCOUNT_VERIFICATION_UNSET = 0;
    /** {@code accountVerification}: registrations wait for an administrator of the realm. */
    public static final int ACCOUNT_VERIFICATION_REQUIRED = 1;
    /** {@code accountVerification}: registrations do not wait for the realm. */
    public static final int ACCOUNT_VERIFICATION_NOT_REQUIRED = 2;

    /** {@code accountRequestMaxKeepMinutes} value meaning "never set". */
    public static final int ACCOUNT_REQUEST_MAX_KEEP_UNSET = 0;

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
        // A value no version wrote: as if never set, the code's declaration holds.
        if (accountVerification != ACCOUNT_VERIFICATION_REQUIRED
                && accountVerification != ACCOUNT_VERIFICATION_NOT_REQUIRED) {
            accountVerification = ACCOUNT_VERIFICATION_UNSET;
        }
        if (accountRequestMaxKeepMinutes != ACCOUNT_REQUEST_MAX_KEEP_UNSET
                && AutomaticDeleteVerifiedAccount.fromMinutes(accountRequestMaxKeepMinutes).getMinutes()
                != accountRequestMaxKeepMinutes) {
            accountRequestMaxKeepMinutes = (int) AutomaticDeleteVerifiedAccount.DEFAULT.getMinutes();
        }
    }

    /** The settings before registration validation could be set here: both left unset. */
    public RealmConfigOverride(String realmId, String appName, boolean darkTheme, boolean allowSelfRegistration,
                               boolean loginDisabled, boolean defaultRealm, int sessionTimeoutMinutes) {
        this(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes,
                ACCOUNT_VERIFICATION_UNSET, ACCOUNT_REQUEST_MAX_KEEP_UNSET);
    }

    /** Whether an administrator actually chose a session timeout for this realm. */
    public boolean hasSessionTimeout() {
        return sessionTimeoutMinutes != SESSION_TIMEOUT_UNSET;
    }

    /** The stored minute count as its constant — never null. */
    public SessionTimeout sessionTimeout() {
        return SessionTimeout.fromMinutes(sessionTimeoutMinutes);
    }

    /** Whether registration validation was set here rather than left to the code. */
    public boolean hasAccountVerification() {
        return accountVerification != ACCOUNT_VERIFICATION_UNSET;
    }

    /** Whether registrations wait for an administrator — meaningful when {@link #hasAccountVerification}. */
    public boolean isAccountVerificationRequired() {
        return accountVerification == ACCOUNT_VERIFICATION_REQUIRED;
    }

    /** Whether the longest a request is kept was set here rather than left to the code. */
    public boolean hasAccountRequestMaxKeep() {
        return accountRequestMaxKeepMinutes != ACCOUNT_REQUEST_MAX_KEEP_UNSET;
    }

    /** The stored minute count as its constant — never null. */
    public AutomaticDeleteVerifiedAccount accountRequestMaxKeep() {
        return AutomaticDeleteVerifiedAccount.fromMinutes(accountRequestMaxKeepMinutes);
    }

    /** The code for {@code accountVerification}. */
    public static int accountVerificationOf(boolean required) {
        return required ? ACCOUNT_VERIFICATION_REQUIRED : ACCOUNT_VERIFICATION_NOT_REQUIRED;
    }
}
