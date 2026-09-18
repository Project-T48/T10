package com.projectt48.T10.enums;

/**
 * Why a protected servlet refused a request, and what T10 answers by default (see
 * ServletSecurityFilter). A realm can replace the body through
 * {@link com.projectt48.T10.interfaces.ServletGuardSupport#errorBody}.
 * <p>
 * The HTTP status is NOT host-configurable: it is protocol semantics that clients and proxies act
 * on — 401 is what makes a client retry with credentials, 503 is what makes it retry later. The
 * body is presentation, and that is what a host may legitimately want to match to the rest of its
 * API.
 * <p>
 * The default messages say what is wrong and nothing more — no realm name, no username, no hint
 * whether the account exists. {@link #UNAUTHORIZED} and {@link #INVALID_CREDENTIALS} separate only
 * what the caller already knows: whether it sent credentials at all. Why credentials were refused —
 * unknown account, wrong password, revoked token, a second factor owed — is never told, for the same
 * anti-enumeration reason {@code AuthResult.InvalidCredentials} is vague. The captcha, the rate limit
 * and a blocked account get answers of their own because each is checked before the credential is:
 * naming them reveals nothing about it.
 */
public enum ServletDenial {

    /** No usable session, and no credentials sent at all. */
    UNAUTHORIZED(401, "unauthorized", "Authentication required"),

    /**
     * Credentials were sent and refused: an unknown, revoked or expired token, one issued on another
     * realm, a wrong password, an unknown account, a second factor still owed. One answer for all of
     * them. UNAUTHORIZED used to answer these too, asking a caller who had just sent a token to
     * authenticate.
     */
    INVALID_CREDENTIALS(401, "invalid_credentials", "Invalid, expired or revoked credentials"),

    /**
     * The account is blocked by an administrator. Told whatever the credential — a right or wrong
     * password, a token — since the block is checked before it (Auth#login, Tokens#check): the answer
     * says nothing about the credential. 403 rather than 401: sending it again cannot help.
     */
    ACCOUNT_BLOCKED(403, "account_blocked", "Account blocked"),

    /** Authenticated, but lacking the role the servlet requires. */
    FORBIDDEN(403, "forbidden", "Insufficient permissions"),

    /**
     * A password login on a realm that demands a captcha, at a servlet that did not declare
     * {@code captchaExempt}. 403 rather than 401: sending the credentials again cannot help.
     */
    CAPTCHA_REQUIRED(403, "captcha_required", "Captcha required for a password login on this endpoint"),

    /** Too many attempts from this address or for this account: the Retry-After header says when to retry. */
    TOO_MANY_ATTEMPTS(429, "too_many_attempts", "Too many attempts, retry later"),

    /** T10 has not finished initialising — the API counterpart of the startup view. */
    STARTING(503, "starting", "Service starting"),

    /** The operator's kill switch is engaged (see KillSwitch). */
    UNAVAILABLE(503, "unavailable", "Service unavailable"),

    /** The servlet's @AccountRealm names a realm that cannot be resolved. */
    MISCONFIGURED(500, "misconfigured", "Server error"),

    /**
     * The database failed while the request was being answered (DatabaseAccessException). A refusal,
     * never a guess: nothing that could not be read is taken as absent.
     */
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

    /**
     * T10's default body. Hand-built rather than serialized: three fixed fields whose values are
     * constants of this enum, so there is nothing to escape and no reason to make an error path
     * depend on a library call that could itself fail.
     */
    public String defaultBody() {
        return "{\"error\":\"" + error + "\",\"message\":\"" + message + "\",\"status\":" + status + "}";
    }
}
