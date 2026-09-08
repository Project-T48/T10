package com.projectt48.T10.interfaces;

/**
 * Thrown by User.authenticate() when login is disabled on this realm
 * (AppConfig.isLoginAllowed() == false). Dedicated type so Auth.login() can distinguish this
 * case (converted to AuthResult.LoginDisabled) from plain invalid credentials.
 */
public class RealmLoginDisabledException extends IllegalStateException {
    public RealmLoginDisabledException(String message) {
        super(message);
    }
}
