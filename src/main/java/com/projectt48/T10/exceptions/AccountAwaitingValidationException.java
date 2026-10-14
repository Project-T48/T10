package com.projectt48.T10.exceptions;

/**
 * Thrown by UserService.authenticate() when the address has no account on this realm, but a
 * registration waiting for one, filed with the password given.
 */
public class AccountAwaitingValidationException extends IllegalStateException {
    public AccountAwaitingValidationException(String message) {
        super(message);
    }
}
