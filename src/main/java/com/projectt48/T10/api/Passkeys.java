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
        Auth.notePendingAccountRequests(realmId, idUser.get(), session);
        return success;
    }


    public static List<WebAuthnCredentialInfo> listPasskeys(String realmId, String idUser) {
        return AppContext.get().getWebAuthnService().listCredentials(realmId, idUser).stream()
                .map(c -> new WebAuthnCredentialInfo(c.credentialIdBase64(), c.label()))
                .toList();
    }


    public static void deletePasskey(String realmId, String idUser, String credentialIdBase64) {
        AppContext.get().getWebAuthnService().deleteCredential(realmId, idUser, credentialIdBase64);
    }

    /**
     * Registers a passkey on the account this session holds — <b>one rescue key</b>.
     * <p>
     * This is the call a screen makes. A passkey is a way in, added for good: it survives the
     * session that registered it, it needs no password, and its owner has no reason to look at the
     * list again. Somebody sitting at an open session could add their own and come back whenever
     * they liked — the only step of a takeover that leaves no trace the owner would notice.
     * <p>
     * The key is spent before the ceremony is finished, not after: what follows can fail for reasons
     * that belong to the browser, and a key spent on a decision is spent on the decision.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     */
    public static boolean registerPasskey(String realmId, String label, String origin, String rpId,
                                                    String registrationResponseJSON, String rescueKey,
                                                    HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Ajout de passkey");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Ajout de passkey");
        return finishPasskeyRegistration(realmId, idUser, label, origin, rpId, registrationResponseJSON, session);
    }

    /** VaadinSession overload of the passkey registration that asks for a key. */
    public static boolean registerPasskey(String realmId, String label, String origin, String rpId,
                                                    String registrationResponseJSON, String rescueKey,
                                                    VaadinSession session) {
        return registerPasskey(realmId, label, origin, rpId, registrationResponseJSON, rescueKey,
                VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * Deletes a passkey of the account this session holds — <b>one rescue key</b>.
     * <p>
     * The other direction, and it needs asking for too: removing the passkeys of somebody who signs
     * in with nothing else locks them out of their own account.
     */
    public static void deletePasskey(String realmId, String credentialIdBase64, String rescueKey,
                                     HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Suppression de passkey");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Suppression de passkey");
        deletePasskey(realmId, idUser, credentialIdBase64);
    }

    /** VaadinSession overload of {@link #deletePasskey(String, String, String, HttpSession)}. */
    public static void deletePasskey(String realmId, String credentialIdBase64, String rescueKey,
                                     VaadinSession session) {
        deletePasskey(realmId, credentialIdBase64, rescueKey, VaadinSessionBridge.toHttpSession(session));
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
