package com.projectt48.T10.api;

import com.projectt48.T10.Service.WebAuthnService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.records.WebAuthnAuthenticationChallenge;
import com.projectt48.T10.records.WebAuthnCredentialInfo;
import com.projectt48.T10.records.WebAuthnRegistrationChallenge;
import com.projectt48.T10.security.KillSwitch;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.Base64;
import java.util.List;
import java.util.Optional;

// =====================================================================
public final class Passkeys {
    private Passkeys() {
        // groupe statique, non instanciable
    }


    // ===== Passkeys (WebAuthn / FIDO2) — see Service/WebAuthnService for ceremony details.
    // origin/rpId are supplied by the caller on every call (never inferred): only the web host
    // knows its actual browser-facing origin. Each ceremony's challenge is kept in session
    // between its start and finish steps, same principle as SecurityContext#setAwaiting2Fa. =====

    /**
     * Starts registering a new passkey for idUser (account already authenticated — unlike
     * login(), this ceremony authenticates no one, it adds a login method to an existing
     * account). Returned JSON is passed to the browser as-is (compatible with
     * {@code PublicKeyCredential.parseCreationOptionsFromJSON()}).
     */
    public static WebAuthnRegistrationChallenge startPasskeyRegistration(
            String realmId, String idUser, String username, String displayName,
            String rpId, String rpName, HttpSession session) {
        List<byte[]> excludeCredentialIds = listPasskeys(realmId, idUser).stream()
                .map(c -> Base64.getDecoder().decode(c.credentialIdBase64()))
                .toList();
        WebAuthnRegistrationChallenge challenge = AppContext.get().getWebAuthnService()
                .startRegistration(idUser, username, displayName, rpId, rpName, excludeCredentialIds);
        session.setAttribute(ApiSupport.webAuthnChallengeKey(realmId, "reg"), challenge.challenge());
        return challenge;
    }


    /**
     * Verifies the registration response and persists the new passkey. Returns false if no
     * ceremony is pending for this session/realm (challenge missing/already consumed) or if
     * webauthn4j verification fails (bad signature, origin/rpId mismatch, etc.).
     */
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


    /**
     * Starts a passkey login (discoverable-credential flow: the browser itself offers known
     * passkeys for this rpId, no prior email/identifier needed).
     */
    public static WebAuthnAuthenticationChallenge startPasskeyLogin(String realmId, String rpId, HttpSession session) {
        WebAuthnAuthenticationChallenge challenge = AppContext.get().getWebAuthnService()
                .startAuthentication(rpId, null);
        session.setAttribute(ApiSupport.webAuthnChallengeKey(realmId, "auth"), challenge.challenge());
        return challenge;
    }


    /**
     * Verifies the passkey login assertion and authenticates the session — same guarantees as
     * login()/verifyOtp(), except never returns AuthResult.AwaitingOtp: a passkey already IS
     * the second factor (device possession + local biometrics/PIN).
     */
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

        Optional<String> idUser = AppContext.get().getWebAuthnService()
                .finishAuthentication(realmId, origin, rpId, expectedChallenge, authenticationResponseJSON);
        if (idUser.isEmpty()) {
            ApiSupport.fireLoginFailure(realmId, "passkey");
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
        secContext.login(new RecordIdUser(idUser.get()), session);
        AuthResult.Success success = new AuthResult.Success(idUser.get(), null);
        ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser.get()));
        return success;
    }


    /**
     * Lists idUser's registered passkeys on this realm (label + technical credential id, never
     * the public/private key itself) — for a host "manage my passkeys" screen.
     */
    public static List<WebAuthnCredentialInfo> listPasskeys(String realmId, String idUser) {
        return AppContext.get().getWebAuthnService().listCredentials(realmId, idUser).stream()
                .map(c -> new WebAuthnCredentialInfo(c.credentialIdBase64(), c.label()))
                .toList();
    }


    public static void deletePasskey(String realmId, String idUser, String credentialIdBase64) {
        AppContext.get().getWebAuthnService().deleteCredential(realmId, idUser, credentialIdBase64);
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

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
