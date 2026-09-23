package com.projectt48.T10.interfaces;

/** The database did not answer, and T10 refuses to guess what it would have said. */
public class DatabaseAccessException extends RuntimeException {

    public DatabaseAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
