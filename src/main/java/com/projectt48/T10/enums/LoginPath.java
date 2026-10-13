package com.projectt48.T10.enums;

/** The way a sign-in was attempted — what a failure or a lockout came through (LoginAttempt). */
public enum LoginPath {
    /** A name or address and a password: the login form, HTTP Basic, a password check. */
    PASSWORD,
    /** The code of the second factor, after a password or a provider's return. */
    OTP,
    /** A passkey (WebAuthn). */
    PASSKEY,
    /** The return of an OIDC provider. */
    OIDC
}
