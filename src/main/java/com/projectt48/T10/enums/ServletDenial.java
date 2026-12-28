package com.projectt48.T10.enums;

/**
 * Why a protected servlet refused a request (see ServletSecurityFilter). T10 answers as T10-rest does, with
 * the same codes: {@code application/problem+json} (RFC 9457), whose {@code code} is the constant's name.
 */
public enum ServletDenial {

    /** No usable session, and no credentials sent at all. */
    UNAUTHORIZED(401, "T10RestUnauthorized"),

    /** Credentials were sent and refused: a wrong password, an unknown account. */
    INVALID_CREDENTIALS(401, "T10RestInvalidCredentials"),

    /** A token that opens nothing here: unknown, revoked, expired, or issued on another realm. */
    INVALID_TOKEN(401, "T10RestInvalidToken"),

    /** The token of a REST session that ended by itself, nothing having come for too long. */
    SESSION_EXPIRED(401, "T10RestSessionExpired"),

    /** The token of a REST session its holder, or T10, closed. */
    CONNECTION_CLOSED(401, "T10RestConnectionClosed"),

    /** The account is blocked: by an administrator, or by its holder's emergency lock. */
    ACCOUNT_BLOCKED(403, "T10RestAccountBlocked"),

    /**
     * A right password for an account that also asks a second factor, which a single request cannot
     * carry: an API token is the way in.
     */
    SECOND_FACTOR_REQUIRED(403, "T10RestSecondFactorRequired"),

    /** Authenticated, but the account still owes this realm a step of its registration. */
    REGISTRATION_INCOMPLETE(403, "T10RestRegistrationIncomplete"),

    /**
     * Signed in, but the login left something owed first — rescue keys to note, an order to collect,
     * a step to answer (Arrival): T10's arrival pages, in a browser, before anything else.
     */
    ARRIVAL_DUE(403, "T10RestArrivalDue"),

    /** A right password that has to go on this realm: its holder replaces it in a browser. */
    PASSWORD_EXPIRED(403, "T10RestPasswordExpired"),

    /**
     * A browser's session used by a page of another site to change something here: the holder may know
     * nothing of it (@AccountRealm(allowCrossSite = true) for a servlet meant to be called so).
     */
    CROSS_SITE(403, "T10RestCrossSite"),

    /** Authenticated, but lacking the role the servlet requires. */
    FORBIDDEN(403, "T10RestForbidden"),

    /**
     * A password login on a realm that demands a captcha, at a servlet that did not declare
     * {@code captchaExempt}.
     */
    CAPTCHA_REQUIRED(403, "T10RestCaptchaRequired"),

    /**
     * Too many attempts from this address or for this account: the Retry-After header says when to
     * retry.
     */
    TOO_MANY_ATTEMPTS(429, "T10RestTooManyAttempts"),

    /** T10 has not finished initialising — the API counterpart of the startup view. */
    STARTING(503, "T10RestStarting"),

    /**
     * The operator's kill switch is engaged (see KillSwitch), or the database failed while the request was
     * being answered: the Retry-After header then says when to retry.
     */
    UNAVAILABLE(503, "T10RestUnavailable"),

    /** The servlet's @AccountRealm names a realm that cannot be resolved. */
    MISCONFIGURED(500, "T10RestServerError"),

    /** T10 refused to start: its databases do not go together, and the log says why. */
    SERVER_ERROR(500, "T10RestServerError");

    private final int status;
    private final String titleKey;

    ServletDenial(int status, String titleKey) {
        this.status = status;
        this.titleKey = titleKey;
    }

    public int getStatus() {
        return status;
    }

    /** The key of its title in T10's translations. */
    public String getTitleKey() {
        return titleKey;
    }
}
