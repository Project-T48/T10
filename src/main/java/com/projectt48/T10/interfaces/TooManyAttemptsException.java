package com.projectt48.T10.interfaces;

/**
 * Thrown when an attempt is refused by the brute-force backoff delay, carrying the remaining wait
 * so the caller can show a precise message rather than a bare "try again later".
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
