package com.projectt48.T10.exceptions;

/** A password that has to be replaced, replaced by itself: nothing would have changed. */
public class PasswordUnchangedException extends IllegalArgumentException {

    public PasswordUnchangedException(String message) {
        super(message);
    }
}
