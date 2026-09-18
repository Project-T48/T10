package com.projectt48.T10.interfaces;

/**
 * The database did not answer, and T10 refuses to guess what it would have said.
 * <p>
 * A read that failed used to come back empty — no block, no role, no such account — and the request
 * carried on as though that were the answer: during an outage a blocked account read as unblocked, and
 * a genuine password as a wrong one. Thrown instead, it ends the request. The HTTP filter answers 500
 * (ServletSecurityFilter), and a Vaadin navigation shows its error page.
 * <p>
 * Not an IllegalStateException on purpose: several places catch that one to mean "session already
 * invalidated", and would have taken an outage for a closed session.
 * <p>
 * Unchecked, like the other exceptions here: any read can raise it, and declaring it on every method
 * would say nothing about which ones matter.
 */
public class DatabaseAccessException extends RuntimeException {

    public DatabaseAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
