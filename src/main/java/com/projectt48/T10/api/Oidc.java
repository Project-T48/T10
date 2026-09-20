package com.projectt48.T10.api;

import com.projectt48.T10.Service.OidcService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.RecordIdUser;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;

// =====================================================================
public final class Oidc {
    private Oidc() {
        // groupe statique, non instanciable
    }


    public static List<OidcProviderConfig> listOidcProviders(String realmId) {
        return AppContext.get().getOidcProviders(realmId);
    }


    /**
     * One registered provider by id, empty if this realm has no such provider.
     */
    public static Optional<OidcProviderConfig> getOidcProvider(String realmId, String providerId) {
        return AppContext.get().getOidcProvider(realmId, providerId);
    }


    public static OidcProviderConfig discoverOidcProvider(String providerId, String displayName, String issuerUrl,
                                                          String clientId, String clientSecret, List<String> scopes,
                                                          boolean requireEmailVerified) {
        return AppContext.get().getOidcService()
                .discoverProvider(providerId, displayName, issuerUrl, clientId, clientSecret, scopes, requireEmailVerified);
    }


    public static OidcProviderConfig discoverOidcProvider(String providerId, String displayName, String issuerUrl,
                                                          String clientId, String clientSecret, List<String> scopes,
                                                          boolean requireEmailVerified, OidcPrompt prompt) {
        return AppContext.get().getOidcService()
                .discoverProvider(providerId, displayName, issuerUrl, clientId, clientSecret, scopes, requireEmailVerified,
                        prompt);
    }



    public static void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName,
                                                        String issuerUrl, String clientId, String clientSecret,
                                                        List<String> scopes, boolean requireEmailVerified) {
        AppContext.get().registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl,
                clientId, clientSecret, scopes, requireEmailVerified);
    }


    public static void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName,
                                                        String issuerUrl, String clientId, String clientSecret,
                                                        List<String> scopes, boolean requireEmailVerified,
                                                        OidcPrompt prompt) {
        AppContext.get().registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl,
                clientId, clientSecret, scopes, requireEmailVerified, prompt);
    }


    public static void unregisterOidcProvider(String realmId, String providerId) {
        AppContext.get().unregisterOidcProvider(realmId, providerId);
    }


    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri, HttpSession session) {
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService.AuthorizationRequest authRequest = AppContext.get().getOidcService().buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        return authRequest.url();
    }



    public static AuthResult handleOidcCallback(String realmId, String providerId, String code, String state, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "handleOidcCallback");
        }
        Object storedRequest = session.getAttribute(ApiSupport.oidcStateKey(realmId, providerId));
        if (!(storedRequest instanceof OidcService.AuthorizationRequest authRequest) || !authRequest.state().equals(state)) {
            LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée pour " + realmId + "/" + providerId
                    + " : state manquant ou expiré (session invalide au retour du fournisseur)");
            return new AuthResult.InvalidCredentials();
        }
        session.removeAttribute(ApiSupport.oidcStateKey(realmId, providerId));

        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService oidcService = AppContext.get().getOidcService();

        try {
            OidcService.TokenResponse tokens = oidcService.exchangeCodeForTokens(config, code, authRequest.redirectUri(), authRequest.codeVerifier());
            Map<String, Object> claims = oidcService.verifyIdToken(config, tokens.idToken(), authRequest.nonce());


            if ((ApiSupport.emailOf(config, claims) == null || !ApiSupport.isEmailVerified(config, claims))
                    && config.userinfoEndpoint() != null && !config.userinfoEndpoint().isBlank()
                    && tokens.accessToken() != null) {
                Object sub = claims.get("sub");
                Map<String, Object> userInfoClaims = oidcService.fetchUserInfoClaims(config, tokens.accessToken(), sub != null ? sub.toString() : null);
                claims = new java.util.HashMap<>(claims);
                claims.putAll(userInfoClaims);
            }

            String email = ApiSupport.emailOf(config, claims);
            if (email == null || email.isBlank() || !ApiSupport.emailTrustedEnough(config, claims)) {
                // Names both sides: what T10 looked for, and what the provider actually sent. The
                // usual cause of this refusal is not a rejected sign-in but a provider naming its
                // address something else — see OidcProviderConfig#withClaimNames.
                LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée pour " + realmId + "/" + providerId
                        + " : aucune adresse utilisable. Noms cherchés " + config.emailClaims()
                        + ", vérification cherchée sous " + config.emailVerifiedClaims()
                        + " (requireEmailVerified=" + config.requireEmailVerified()
                        + ") — claims reçus : " + claims.keySet() + ".");
                ApiSupport.fireLoginFailure(realmId, providerId);
                return new AuthResult.InvalidCredentials();
            }

            Optional<String> idUser = ApiSupport.resolveOrCreateFederatedAccount(realmId, email, claims, config);
            if (idUser.isEmpty()) {
                LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée pour " + realmId + "/" + providerId
                        + " : impossible de résoudre/créer le compte pour " + email + " (inscription libre désactivée ?)");
                ApiSupport.fireLoginFailure(realmId, providerId);
                return new AuthResult.InvalidCredentials();
            }

            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(idUser.get(), realmId);
            if (block.isPresent()) {
                return new AuthResult.Blocked(block.get().timestampEnd());
            }

            if (ApiSupport.isDisabledBootstrapAdmin(realmId, idUser.get())) {
                LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée sur " + realmId
                        + " : le compte admin de bootstrap est désactivé par l'hôte.");
                return new AuthResult.Blocked(-1);
            }

            SecurityContext secContext = ApiSupport.securityContext(realmId, session);
            RecordIdUser account = new RecordIdUser(idUser.get());

            // The provider says which address this is; it does not hold this account's second
            // factor. An account that has one is asked for it here exactly as a password login
            // would be — otherwise a provider a realm trusts for its addresses (or anyone able to
            // have one assert an address) walked past the 2FA of an account it never protected.
            // An account created by this very callback has none, so a first arrival is unaffected.
            if (AppContext.get().getUserService().isUseOtp(realmId, idUser.get())) {
                secContext.setAwaiting2Fa(account, session);
                return new AuthResult.AwaitingOtp(idUser.get());
            }

            secContext.login(account, session);
            AuthResult.Success success = new AuthResult.Success(idUser.get(), null);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser.get()));
            // As at the end of a password login: arriving through a provider is still arriving, and
            // the requests waiting on this address are waiting all the same. The account WITH a
            // second factor goes through verifyOtp, which counts them there.
            Auth.notePendingAccountRequests(realmId, idUser.get(), session);
            return success;

        } catch (OidcVerificationException | IllegalArgumentException e) {
            LogAPI.warn("Oidc", "[T10] Échec de la connexion OIDC via " + providerId + " : " + e);
            ApiSupport.fireLoginFailure(realmId, providerId);
            return new AuthResult.InvalidCredentials();
        }
    }

    public static Optional<String> consumeCallbackFailure(HttpSession session) {
        return Optional.ofNullable(com.projectt48.T10.security.TargetUrlCache.consumeOidcCallbackFailure(session));
    }

    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri, VaadinSession session) {
        return buildOidcAuthorizationUrl(realmId, providerId, redirectUri, VaadinSessionBridge.toHttpSession(session));
    }

    public static AuthResult handleOidcCallback(String realmId, String providerId, String code, String state, VaadinSession session) {
        return handleOidcCallback(realmId, providerId, code, state, VaadinSessionBridge.toHttpSession(session));
    }

    public static Optional<String> consumeCallbackFailure(VaadinSession session) {
        return consumeCallbackFailure(VaadinSessionBridge.toHttpSession(session));
    }
}
