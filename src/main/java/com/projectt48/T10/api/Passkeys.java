package com.projectt48.T10.api;

import com.projectt48.T10.exceptions.TooManyAttemptsException;
import com.projectt48.T10.security.CurrentHttpRequest;
import com.projectt48.T10.security.IpRateLimiter;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.WebAuthnCredentialInfo;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.T10.security.KillSwitch;
import jakarta.servlet.http.HttpSession;

import java.util.Base64;
import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Passkeys {
    private Passkeys() {
    }

    public static WebAuthnRegistrationChallenge startPasskeyRegistration(
            String realmId, String idUser, String username, String displayName,
            String rpId, String rpName, HttpSession session) {
        List<byte[]> excludeCredentialIds = listPasskeys(realmId, idUser).stream()
                .map(c -> Base64.getDecoder().decode(c.credentialIdBase64()))
                .toList();
        WebAuthnRegistrationChallenge challenge = AppContext.get().getWebAuthnService()
                .startRegistration(realmId, idUser, username, displayName, rpId, rpName, excludeCredentialIds);
        session.setAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"), challenge.challenge());
        return challenge;
    }

    /**
     * Registers the passkey a browser answers {@link #startPasskeyRegistration} with. For the application's
     * own code: nobody is asked anything — see {@link #registerPasskey} for the holder of the account.
     */
    public static boolean finishPasskeyRegistrationWithoutProof(
            String realmId, String idUser, String label, String origin, String rpId,
            String registrationResponseJSON, HttpSession session) {
        return finish(realmId, idUser, label, origin, rpId, registrationResponseJSON, session, () -> { });
    }

    private static boolean finish(String realmId, String idUser, String label, String origin, String rpId,
                                  String registrationResponseJSON, HttpSession session, Runnable beforeSaving) {
        byte[] expectedChallenge = (byte[]) session.getAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"));
        if (expectedChallenge == null) {
            return false;
        }
        session.removeAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"));
        return AppContext.get().getWebAuthnService()
                .finishRegistration(idUser, realmId, label, origin, rpId, expectedChallenge, registrationResponseJSON,
                        beforeSaving);
    }

    public static boolean isPasskeyLoginAvailable(String realmId) {
        return AppContext.get().getWebAuthnService().hasCredentials(realmId);
    }

    public static WebAuthnAuthenticationChallenge startPasskeyLogin(String realmId, String rpId, HttpSession session) {
        WebAuthnAuthenticationChallenge challenge = AppContext.get().getWebAuthnService()
                .startAuthentication(rpId, null);
        session.setAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"), challenge.challenge());
        return challenge;
    }

    public static AuthResult loginWithPasskey(String realmId, String origin, String rpId,
                                              String authenticationResponseJSON, HttpSession session) {
        AuthResult result = checkPasskey(realmId, origin, rpId, authenticationResponseJSON, session);
        return ApiSupport.logRefusal(realmId, "passkey", result, null, session);
    }

    private static AuthResult checkPasskey(String realmId, String origin, String rpId,
                                           String authenticationResponseJSON, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "loginWithPasskey");
        }
        try {
            IpRateLimiter.assertNotRateLimited("passkey:" + realmId, CurrentHttpRequest.remoteAddress(), false);
        } catch (TooManyAttemptsException tooMany) {
            return new AuthResult.Locked(tooMany.getRetryAfterSeconds());
        }
        byte[] expectedChallenge = (byte[]) session.getAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"));
        if (expectedChallenge == null) {
            return new AuthResult.InvalidCredentials();
        }
        session.removeAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"));

        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            // As for a password: a passkey is one more way in, not a way around the switch (said
            // in the log by loginWithPasskey).
            return new AuthResult.LoginDisabled();
        }

        Optional<String> idUser = AppContext.get().getWebAuthnService()
                .finishAuthentication(realmId, origin, rpId, expectedChallenge, authenticationResponseJSON);
        if (idUser.isEmpty()) {
            ApiSupport.fireLoginFailure(realmId, LoginAttempt.passkey());
            return new AuthResult.InvalidCredentials();
        }

        if (ApiSupport.isDisabledBootstrapAdmin(realmId, idUser.get())) {
            return new AuthResult.Blocked(-1);
        }

        Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                .getActiveBlock(idUser.get(), realmId);
        if (block.isPresent()) {
            return new AuthResult.Blocked(block.get().timestampEnd());
        }

        // No password was given: none has to go. What is owed holds the realm, as for any login.
        return Auth.openRealm(realmId, idUser.get(), false, null, session);
    }

    public static List<WebAuthnCredentialInfo> listPasskeys(String realmId, String idUser) {
        return AppContext.get().getWebAuthnService().listCredentials(realmId, idUser).stream()
                .map(c -> new WebAuthnCredentialInfo(c.credentialIdBase64(), c.label()))
                .toList();
    }

    /**
     * Revokes a passkey: the key stays on the device, T10 refuses it. For the application's own code:
     * nobody is asked anything — see {@link #revokePasskey} for the holder of the account.
     */
    public static void revokePasskeyWithoutProof(String realmId, String idUser, String credentialIdBase64) {
        AppContext.get().getWebAuthnService().revokeCredential(realmId, idUser, credentialIdBase64);
    }

    /**
     * Registers a passkey on the account this session holds — one rescue key.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     */
    public static boolean registerPasskey(String realmId, String label, String origin, String rpId,
                                                    String registrationResponseJSON, String rescueKey,
                                                    HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Adding a passkey");
        // Spent only on a device's answer that is good: one that failed costs nothing.
        return finish(realmId, idUser, label, origin, rpId, registrationResponseJSON, session,
                () -> ApiSupport.requireRescueKey(realmId, session, rescueKey, "Adding a passkey"));
    }

    /** Revokes a passkey of the account this session holds — one rescue key. */
    public static void revokePasskey(String realmId, String credentialIdBase64, String rescueKey,
                                     HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Revoking a passkey");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Revoking a passkey");
        revokePasskeyWithoutProof(realmId, idUser, credentialIdBase64);
    }
}
