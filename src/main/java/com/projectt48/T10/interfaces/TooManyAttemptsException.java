package com.projectt48.T10.interfaces;

/**
 * Thrown when an attempt is refused by the brute-force backoff delay, carrying the remaining wait
 * so the caller can show a precise message rather than a bare "try again later".
 * <p>
 * Part of the public contract — {@link com.projectt48.T10.api.Accounts#checkRegistrationAllowed}
 * documents it and deliberately lets it through, and
 * {@link com.projectt48.T10.api.RescueKeys#verifyRescueKey} propagates it. That is why it lives
 * here, beside the other exceptions callers are expected to catch, and not in the internal
 * security package: a type that cannot be named from the module path cannot be caught either.
 * <p>
 * Unchecked on purpose: it can surface from any guarded action, and forcing every call site to
 * declare it would say nothing useful about which ones actually throttle.
 */
public class TooManyAttemptsException extends RuntimeException {

    private final long retryAfterSeconds;

    public TooManyAttemptsException(long retryAfterSeconds) {
        super("Trop de tentatives. Réessayez dans " + retryAfterSeconds + " secondes.");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
