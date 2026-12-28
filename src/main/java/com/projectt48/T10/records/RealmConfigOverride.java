package com.projectt48.T10.records;

import com.projectt48.T10.enums.AutomaticDeleteVerifiedAccount;
import com.projectt48.T10.enums.OtpAlgorithm;
import com.projectt48.T10.enums.SessionTimeout;

import java.io.Serializable;

/**
 * Persisted, admin-editable override for the non-captcha AppConfig values (see
 * RealmConfigOverrideService / AppContext#registerAppConfig) — appName, darkTheme,
 * allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes, accountVerification,
 * accountRequestMaxKeepMinutes.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param accountVerification whether a registration waits for an administrator of the realm
 * (RealmSettingsSupport#accountVerificationRequired): {@link #ACCOUNT_VERIFICATION_REQUIRED},
 * {@link #ACCOUNT_VERIFICATION_NOT_REQUIRED}, or {@link #ACCOUNT_VERIFICATION_UNSET}
 * @param accountRequestMaxKeepMinutes the longest a waiting request is kept, as an
 * AutomaticDeleteVerifiedAccount minute count, or {@link #ACCOUNT_REQUEST_MAX_KEEP_UNSET}
 * @param icon what stands for the realm (RealmIcon): null when never set — the realm keeps what its
 * code declares — and {@link #NO_ICON} when an administrator removed it
 * @param compactDisplay whether the realm starts in the compact look, null when never set
 * @param accent the name of the realm's accent colour, empty for the application's, null when never set
 * @param otpAlgorithm the name of an OtpAlgorithm, null when never set
 */
public record RealmConfigOverride(String realmId, String appName, boolean darkTheme,
                                   boolean allowSelfRegistration, boolean loginDisabled, boolean defaultRealm,
                                   int sessionTimeoutMinutes, int accountVerification,
                                   int accountRequestMaxKeepMinutes, String icon,
                                   Boolean compactDisplay, String accent, String otpAlgorithm)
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

    /** {@code icon}: an administrator removed it, whatever the code declares. */
    public static final String NO_ICON = "";

    public RealmConfigOverride {
        if (realmId == null || realmId.isBlank()) {
            throw new IllegalArgumentException("realmId is required for a RealmConfigOverride.");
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
        if (icon != null && !icon.isBlank() && !RealmIcon.isStorable(icon)) {
            icon = null;
        }
        if (!RealmDisplay.isAccentName(accent)) {
            accent = null;
        }
        if (OtpAlgorithm.ofName(otpAlgorithm) == null) {
            otpAlgorithm = null;
        }
    }

    /** The settings before the look could be set here: left unset. */
    public RealmConfigOverride(String realmId, String appName, boolean darkTheme, boolean allowSelfRegistration,
                               boolean loginDisabled, boolean defaultRealm, int sessionTimeoutMinutes,
                               int accountVerification, int accountRequestMaxKeepMinutes, String icon) {
        this(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes,
                accountVerification, accountRequestMaxKeepMinutes, icon, null, null, null);
    }

    /** The settings before registration validation could be set here: both left unset. */
    public RealmConfigOverride(String realmId, String appName, boolean darkTheme, boolean allowSelfRegistration,
                               boolean loginDisabled, boolean defaultRealm, int sessionTimeoutMinutes) {
        this(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes,
                ACCOUNT_VERIFICATION_UNSET, ACCOUNT_REQUEST_MAX_KEEP_UNSET);
    }

    /** The settings before an icon could be set here: left unset. */
    public RealmConfigOverride(String realmId, String appName, boolean darkTheme, boolean allowSelfRegistration,
                               boolean loginDisabled, boolean defaultRealm, int sessionTimeoutMinutes,
                               int accountVerification, int accountRequestMaxKeepMinutes) {
        this(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm, sessionTimeoutMinutes,
                accountVerification, accountRequestMaxKeepMinutes, null);
    }

    /** Returns a NEW instance with this icon — other fields unchanged. */
    public RealmConfigOverride withIcon(String newIcon) {
        return new RealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm,
                sessionTimeoutMinutes, accountVerification, accountRequestMaxKeepMinutes, newIcon, compactDisplay, accent,
                otpAlgorithm);
    }

    /** Returns a NEW instance with this look — other fields unchanged. */
    public RealmConfigOverride withDisplay(RealmDisplay display) {
        return new RealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm,
                sessionTimeoutMinutes, accountVerification, accountRequestMaxKeepMinutes, icon,
                display.compact(), display.accent(), otpAlgorithm);
    }

    /** Returns a NEW instance with this algorithm for second factors — other fields unchanged. */
    public RealmConfigOverride withOtpAlgorithm(OtpAlgorithm algorithm) {
        return new RealmConfigOverride(realmId, appName, darkTheme, allowSelfRegistration, loginDisabled, defaultRealm,
                sessionTimeoutMinutes, accountVerification, accountRequestMaxKeepMinutes, icon, compactDisplay, accent,
                algorithm.name());
    }

    /** The look set here, over the one the code declares for what never was. */
    public RealmDisplay displayOver(RealmDisplay declared) {
        return new RealmDisplay(compactDisplay != null ? compactDisplay : declared.compact(),
                accent != null ? accent : declared.accent());
    }

    /** Whether the icon was set here rather than left to the code. */
    public boolean hasIcon() {
        return icon != null;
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

    /**
     * Whether registrations wait for an administrator — meaningful when
     * {@link #hasAccountVerification}.
     */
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
