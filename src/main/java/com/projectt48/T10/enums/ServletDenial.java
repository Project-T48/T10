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
 * whether the account exists. {@link #UNAUTHORIZED} deliberately does not distinguish "no
 * credentials" from "wrong credentials", for the same anti-enumeration reason
 * {@code AuthResult.InvalidCredentials} is vague.
 */
public enum ServletDenial {

    /** No usable session and no valid Basic credentials. */
    UNAUTHORIZED(401, "unauthorized", "Authentication required"),

    /** Authenticated, but lacking the role the servlet requires. */
    FORBIDDEN(403, "forbidden", "Insufficient permissions"),

    /** T10 has not finished initialising — the API counterpart of the startup view. */
    STARTING(503, "starting", "Service starting"),

    /** The operator's kill switch is engaged (see KillSwitch). */
    UNAVAILABLE(503, "unavailable", "Service unavailable"),

    /** The servlet's @AccountRealm names a realm that cannot be resolved. */
    MISCONFIGURED(500, "misconfigured", "Server error");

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
