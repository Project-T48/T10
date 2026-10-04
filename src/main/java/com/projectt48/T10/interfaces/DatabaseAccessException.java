package com.projectt48.T10.interfaces;

import jakarta.annotation.Nullable;

/**
 * The database did not answer, and T10 refuses to guess what it would have said — a query that
 * failed, or a database T10 could not open at all.
 */
public class DatabaseAccessException extends RuntimeException {

    /** How deep a cause chain is searched: a caller may wrap it on its way out. */
    private static final int MAX_CAUSE_DEPTH = 16;

    public DatabaseAccessException(String message, Throwable cause) {
        super(message, cause);
    }

    /** The DatabaseAccessException behind this failure, or null. */
    public static @Nullable DatabaseAccessException findIn(@Nullable Throwable failure) {
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof DatabaseAccessException outage) {
                return outage;
            }
            current = current.getCause();
        }
        return null;
    }
}
