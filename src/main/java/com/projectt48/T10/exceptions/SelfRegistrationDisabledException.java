package com.projectt48.T10.exceptions;

/**
 * Thrown by User.registerNewAccount() when public self-registration is disabled on this realm
 * (AppConfig.isSelfRegistrationAllowed() == false) and the requested role isn't ADMIN.
 */
public class SelfRegistrationDisabledException extends IllegalStateException {
    public SelfRegistrationDisabledException(String message) {
        super(message);
    }
}
