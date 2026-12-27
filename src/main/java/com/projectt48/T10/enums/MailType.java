package com.projectt48.T10.enums;

/** The messages T10 writes — and the application's own, for the wrapping it gives them (MailSupport). */
public enum MailType {
    /** The code that confirms an address. */
    CONFIRM_ADDRESS(true),
    /** The code asked by a forgotten password, beside a rescue key. */
    FORGOTTEN_PASSWORD(true),
    /** A browser or a device this account had never signed in with. */
    NEW_DEVICE(false),
    PASSWORD_CHANGED(false),
    SECOND_FACTOR_ADDED(false),
    SECOND_FACTOR_REMOVED(false),
    RESCUE_KEYS_RENEWED(false),
    /** An administrator blocked the account. */
    ACCOUNT_BLOCKED(false),
    /** The account's holder locked it in an emergency. */
    EMERGENCY_LOCK(false),
    /** Several failed logins, said once. */
    FAILED_LOGINS(false),
    /** A message of the application (Mail#send): wrapped by MailSupport, never written by T10. */
    APPLICATION(false);

    private final boolean code;

    MailType(boolean code) {
        this.code = code;
    }

    /** Whether it carries a code — which no version of it may forget. */
    public boolean carriesCode() {
        return code;
    }

    /** Whether it is a security alert, which nobody can turn off. */
    public boolean isAlert() {
        return !code && this != APPLICATION;
    }

    /** The messages T10 writes itself, in the order a screen shows them. */
    public static java.util.List<MailType> ofT10() {
        return java.util.Arrays.stream(values()).filter(type -> type != APPLICATION).toList();
    }
}
