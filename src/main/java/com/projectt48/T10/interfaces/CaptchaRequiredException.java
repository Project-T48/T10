package com.projectt48.T10.interfaces;

/**
 * Thrown by an account operation a captcha stands in front of — creating an account, checking a
 * rescue key — when the HTTP request calling it has not solved that captcha (see
 * com.projectt48.T10.security.CaptchaGuard). The login's counterpart is AuthResult.CaptchaRequired.
 * <p>
 * An exception rather than an empty result: a missing captcha is not "no account", and a caller
 * reading an empty Optional as "registration closed" would tell the visitor the wrong thing.
 */
public class CaptchaRequiredException extends IllegalStateException {

    public CaptchaRequiredException(String realmId) {
        super("[T10] Captcha requis sur le realm " + realmId + " : la requête ne l'a pas résolu.");
    }
}
