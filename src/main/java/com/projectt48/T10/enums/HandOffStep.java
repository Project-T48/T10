package com.projectt48.T10.enums;

/**
 * What a client without a browser hands over to one (T10-rest): a step only a browser can do, done
 * there with a short code, while the client waits for the outcome. A realm names, for each, the page
 * that takes it (RestSupport#handOffPages) — a step it names no page for is refused to its REST
 * clients.
 */
public enum HandOffStep {
    /** The realm's captcha stands in front of its login. */
    CAPTCHA,
    /** A login by passkey: the key answers to a browser. */
    PASSKEY,
    /** A login through an OIDC provider: its pages are a browser's. */
    OIDC,
    /** A password that has to go, replaced at the login (PasswordPolicySupport#passwordRotation). */
    PASSWORD_ROTATION,
    /**
     * A second factor that has to go, set up again at the login that has just used it (Otp#renew). A realm
     * naming no page for it is served by the one it names for PASSWORD_ROTATION: T10's arrival is both.
     */
    SECOND_FACTOR_RENEWAL,
    /**
     * An address the realm asks to have confirmed (MailSupport): a client may do it itself as well, the code
     * read in the mailbox (T10-rest, address/request and address/confirm).
     */
    CONFIRM_ADDRESS,
    /** A step of the realm's registration the account still owes (RegistrationStepsSupport). */
    REGISTRATION_STEPS,
    /** An order waiting for its holder at the login: rescue keys, an export, an erasure. */
    PENDING_ORDERS
}
