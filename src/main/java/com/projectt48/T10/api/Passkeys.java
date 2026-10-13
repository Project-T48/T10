package com.projectt48.T10.api;

import com.projectt48.T10.service.WebAuthnService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.WebAuthnCredentialInfo;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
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

    public static boolean finishPasskeyRegistration(
            String realmId, String idUser, String label, String origin, String rpId,
            String registrationResponseJSON, HttpSession session) {
        byte[] expectedChallenge = (byte[]) session.getAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"));
        if (expectedChallenge == null) {
            return false;
        }
        session.removeAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"));
        return AppContext.get().getWebAuthnService()
                .finishRegistration(idUser, realmId, label, origin, rpId, expectedChallenge, registrationResponseJSON);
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
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "loginWithPasskey");
        }
        byte[] expectedChallenge = (byte[]) session.getAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"));
        if (expectedChallenge == null) {
            return new AuthResult.InvalidCredentials();
        }
        session.removeAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"));

        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            // As for a password: a passkey is one more way in, not a way around the switch.
            LogAPI.warn("Passkeys", "[T10] Passkey login refused on " + realmId
                    + ": this realm does not allow login.");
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

        SecurityContext secContext = ApiSupport.securityContext(realmId, session);
        secContext.login(new UserId(idUser.get()), session);
        AuthResult.Success success = new AuthResult.Success(idUser.get(), null);
        ApiSupport.fireLoginSuccess(realmId, idUser.get());
        Auth.notePendingAccountRequests(realmId, idUser.get(), session);
        return success;
    }

    public static List<WebAuthnCredentialInfo> listPasskeys(String realmId, String idUser) {
        return AppContext.get().getWebAuthnService().listCredentials(realmId, idUser).stream()
                .map(c -> new WebAuthnCredentialInfo(c.credentialIdBase64(), c.label()))
                .toList();
    }

    /**
     * Revokes a passkey, for code acting on its own authority: the key stays on the device, T10
     * refuses it.
     */
    public static void revokePasskey(String realmId, String idUser, String credentialIdBase64) {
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
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Adding a passkey");
        return finishPasskeyRegistration(realmId, idUser, label, origin, rpId, registrationResponseJSON, session);
    }

    /** VaadinSession overload of the passkey registration that asks for a key. */
    public static boolean registerPasskey(String realmId, String label, String origin, String rpId,
                                                    String registrationResponseJSON, String rescueKey,
                                                    VaadinSession session) {
        return registerPasskey(realmId, label, origin, rpId, registrationResponseJSON, rescueKey,
                VaadinSessionBridge.toHttpSession(session));
    }

    /** Revokes a passkey of the account this session holds — one rescue key. */
    public static void revokePasskey(String realmId, String credentialIdBase64, String rescueKey,
                                     HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Revoking a passkey");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Revoking a passkey");
        revokePasskey(realmId, idUser, credentialIdBase64);
    }

    /** VaadinSession overload of {@link #revokePasskey(String, String, String, HttpSession)}. */
    public static void revokePasskey(String realmId, String credentialIdBase64, String rescueKey,
                                     VaadinSession session) {
        revokePasskey(realmId, credentialIdBase64, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    public static WebAuthnRegistrationChallenge startPasskeyRegistration(String realmId, String idUser, String username, String displayName, String rpId, String rpName, VaadinSession session) {
        return startPasskeyRegistration(realmId, idUser, username, displayName, rpId, rpName, VaadinSessionBridge.toHttpSession(session));
    }

    public static boolean finishPasskeyRegistration(String realmId, String idUser, String label, String origin, String rpId, String registrationResponseJSON, VaadinSession session) {
        return finishPasskeyRegistration(realmId, idUser, label, origin, rpId, registrationResponseJSON, VaadinSessionBridge.toHttpSession(session));
    }

    public static WebAuthnAuthenticationChallenge startPasskeyLogin(String realmId, String rpId, VaadinSession session) {
        return startPasskeyLogin(realmId, rpId, VaadinSessionBridge.toHttpSession(session));
    }

    public static AuthResult loginWithPasskey(String realmId, String origin, String rpId, String authenticationResponseJSON, VaadinSession session) {
        return loginWithPasskey(realmId, origin, rpId, authenticationResponseJSON, VaadinSessionBridge.toHttpSession(session));
    }
}
