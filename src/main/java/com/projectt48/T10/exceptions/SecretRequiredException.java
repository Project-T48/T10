package com.projectt48.T10.exceptions;

/**
 * A secret kept because its field was left empty, while the place it is sent to has changed: it is given
 * again, or whoever changes the address would have it delivered there.
 */
public class SecretRequiredException extends IllegalArgumentException {

    public SecretRequiredException(String message) {
        super(message);
    }
}
