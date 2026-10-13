package com.projectt48.T10.records;

import com.projectt48.T10.enums.LoginPath;

/**
 * Who a failed sign-in or a lockout was about — the same fields whatever the path, so a listener
 * can count by account.
 *
 * @param path how the attempt came
 * @param idUser the account, when T10 knows which one; null for a name it does not know, a passkey
 * it does not recognise, a provider's return that led to no account
 * @param identifier what was presented: the name or address typed, the address the provider sent;
 * null when nothing was (a code, a passkey)
 * @param providerId the OIDC provider, null on every other path
 */
public record LoginAttempt(LoginPath path, String idUser, String identifier, String providerId) {

    public static LoginAttempt password(String idUser, String identifier) {
        return new LoginAttempt(LoginPath.PASSWORD, idUser, identifier, null);
    }

    public static LoginAttempt otp(String idUser) {
        return new LoginAttempt(LoginPath.OTP, idUser, null, null);
    }

    public static LoginAttempt passkey() {
        return new LoginAttempt(LoginPath.PASSKEY, null, null, null);
    }

    public static LoginAttempt oidc(String providerId, String idUser, String email) {
        return new LoginAttempt(LoginPath.OIDC, idUser, email, providerId);
    }
}
