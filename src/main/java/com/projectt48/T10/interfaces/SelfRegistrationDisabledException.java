package com.projectt48.T10.interfaces;

/**
 * Thrown by User.registerNewAccount() when public self-registration is disabled on this
 * realm (AppConfig.isSelfRegistrationAllowed() == false) and the requested role isn't ADMIN.
 * Dedicated type so Accounts.registerAccount() can absorb this case (returns Optional.empty())
 * while other validation failures (IllegalArgumentException — taken username, invalid
 * password, email already registered) still propagate.
 */
public class SelfRegistrationDisabledException extends IllegalStateException {
    public SelfRegistrationDisabledException(String message) {
        super(message);
    }
}
