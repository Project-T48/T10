package com.projectt48.T10.enums;

/**
 * Why a protected servlet refused a request, and what T10 answers by default (see
 * ServletSecurityFilter).
 */
public enum ServletDenial {

    /** No usable session, and no credentials sent at all. */
    UNAUTHORIZED(401, "unauthorized", "Authentication required"),

    /**
     * Credentials were sent and refused: an unknown, revoked or expired token, one issued on
     * another realm, a wrong password, an unknown account.
     */
    INVALID_CREDENTIALS(401, "invalid_credentials", "Invalid, expired or revoked credentials"),

    /** The account is blocked by an administrator. */
    ACCOUNT_BLOCKED(403, "account_blocked", "Account blocked"),

    /**
     * A right password for an account that also asks a second factor, which a single request cannot
     * carry: an API token is the way in.
     */
    SECOND_FACTOR_REQUIRED(403, "second_factor_required", "Second factor required: use an API token for this account"),

    /** Authenticated, but the account still owes this realm a step of its registration. */
    REGISTRATION_INCOMPLETE(403, "registration_incomplete", "Registration not completed on this realm"),

    /**
     * Signed in, but the login left something owed first — rescue keys to note, an order to collect,
     * a step to answer (Arrival): T10's arrival pages, in a browser, before anything else.
     */
    ARRIVAL_DUE(403, "arrival_due", "Sign-in not finished: complete it from a browser first"),

    /** A right password that has to go on this realm: its holder replaces it in a browser. */
    PASSWORD_EXPIRED(403, "password_expired", "Password expired: log in from a browser to choose another"),

    /**
     * A browser's session used by a page of another site to change something here: the holder may know
     * nothing of it (@AccountRealm(allowCrossSite = true) for a servlet meant to be called so).
     */
    CROSS_SITE(403, "cross_site", "Refused: request made by another site"),

    /** Authenticated, but lacking the role the servlet requires. */
    FORBIDDEN(403, "forbidden", "Insufficient permissions"),

    /**
     * A password login on a realm that demands a captcha, at a servlet that did not declare
     * {@code captchaExempt}.
     */
    CAPTCHA_REQUIRED(403, "captcha_required", "Captcha required for a password login on this endpoint"),

    /**
     * Too many attempts from this address or for this account: the Retry-After header says when to
     * retry.
     */
    TOO_MANY_ATTEMPTS(429, "too_many_attempts", "Too many attempts, retry later"),

    /** T10 has not finished initialising — the API counterpart of the startup view. */
    STARTING(503, "starting", "Service starting"),

    /** The operator's kill switch is engaged (see KillSwitch). */
    UNAVAILABLE(503, "unavailable", "Service unavailable"),

    /** The servlet's @AccountRealm names a realm that cannot be resolved. */
    MISCONFIGURED(500, "misconfigured", "Server error"),

    /** The database failed while the request was being answered (DatabaseAccessException). */
    SERVER_ERROR(500, "server_error", "Server error");

    private final int status;
    private final String error;
    private final String message;

    ServletDenial(int status, String error, String message) {
        this.status = status;
        this.error = error;
        this.message = message;
    }

    public int getStatus() {
        return status;
    }

    /** Short stable machine-readable identifier, e.g. "unauthorized". */
    public String getError() {
        return error;
    }

    public String getMessage() {
        return message;
    }

    /** T10's default body. */
    public String defaultBody() {
        return "{\"error\":\"" + error + "\",\"message\":\"" + message + "\",\"status\":" + status + "}";
    }
}
