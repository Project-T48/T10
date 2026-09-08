package com.projectt48.T10.api;

import com.projectt48.T10.Service.OidcService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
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


    // ===== Identity federation (OIDC / OAuth2) — see Service/OidcService for the Authorization
    // Code + PKCE flow. Providers must be pre-registered via
    // AppContext.get().registerOidcProvider(realmId, config), typically at host startup. =====

    /**
     * OIDC providers registered for this realm — for a login screen that dynamically renders a
     * "Sign in with {displayName}" button per configured provider, without hardcoding
     * providerIds in the view.
     */
    public static List<OidcProviderConfig> listOidcProviders(String realmId) {
        return AppContext.get().getOidcProviders(realmId);
    }


    /**
     * One registered provider by id, empty if this realm has no such provider.
     */
    public static Optional<OidcProviderConfig> getOidcProvider(String realmId, String providerId) {
        return AppContext.get().getOidcProvider(realmId, providerId);
    }


    /**
     * Fetches the provider's OpenID discovery document and builds a config from it, WITHOUT
     * registering anything — for a "test this before saving it" step.
     * <p>
     * Blocking network call: never run it on a request thread you are unwilling to hold.
     *
     * @param scopes null for the provider's usual defaults
     * @throws com.projectt48.T10.interfaces.OidcVerificationException if discovery fails
     */
    public static OidcProviderConfig discoverOidcProvider(String providerId, String displayName, String issuerUrl,
                                                          String clientId, String clientSecret, List<String> scopes,
                                                          boolean requireEmailVerified) {
        return AppContext.get().getOidcService()
                .discoverProvider(providerId, displayName, issuerUrl, clientId, clientSecret, scopes, requireEmailVerified);
    }


    /**
     * Discovers and registers a provider on this realm in one step, persisting it — usable for
     * login from the next call on, with no restart.
     * <p>
     * Same blocking network call as {@link #discoverOidcProvider}, and the same warning: not for a
     * request thread. clientSecret goes to the vault, never stored in the clear.
     *
     * @throws com.projectt48.T10.interfaces.OidcVerificationException if discovery fails
     */
    public static void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName,
                                                        String issuerUrl, String clientId, String clientSecret,
                                                        List<String> scopes, boolean requireEmailVerified) {
        AppContext.get().registerOidcProviderByDiscovery(realmId, providerId, displayName, issuerUrl,
                clientId, clientSecret, scopes, requireEmailVerified);
    }


    /**
     * Removes a provider from this realm, deleting its persisted row and its clientSecret vault
     * entry. No-op if it was never registered.
     * <p>
     * Accounts that signed in through it keep existing — this closes a door, it does not delete
     * anyone.
     */
    public static void unregisterOidcProvider(String realmId, String providerId) {
        AppContext.get().unregisterOidcProvider(realmId, providerId);
    }


    /**
     * Builds the redirect URL to the OIDC provider and keeps the attempt's state
     * (state/nonce/codeVerifier/redirectUri) in session until handleOidcCallback().
     *
     * @throws IllegalStateException if no provider named providerId is registered for this realm
     */
    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri, HttpSession session) {
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService.AuthorizationRequest authRequest = AppContext.get().getOidcService().buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        return authRequest.url();
    }


    /**
     * Handles the OIDC provider's return (code + state): verifies state (anti-CSRF), exchanges
     * the code for tokens, verifies the ID token (signature/issuer/audience/nonce/expiry, see
     * OidcService#verifyIdToken), then resolves or creates the matching T10 account by the
     * claim's email (a password-based account on this realm found via the same email is reused,
     * not duplicated). Authenticates the session like login()/loginWithPasskey() on success.
     * Returns InvalidCredentials for any failure (bad/expired state, token exchange/verification
     * failure, missing email claim, registration closed for a new user) — intentionally
     * undetailed, same reasoning as login()/verifyOtp() (avoid an exploitable diagnostic oracle).
     */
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

            // Some providers (e.g. Keycloak-style, unless explicitly configured otherwise) don't
            // put email/email_verified in the ID token at all — only in UserInfo. Fall back to it
            // rather than rejecting a login the provider would otherwise have allowed.
            if ((claims.get("email") == null || !ApiSupport.isEmailVerified(claims))
                    && config.userinfoEndpoint() != null && !config.userinfoEndpoint().isBlank()
                    && tokens.accessToken() != null) {
                Object sub = claims.get("sub");
                Map<String, Object> userInfoClaims = oidcService.fetchUserInfoClaims(config, tokens.accessToken(), sub != null ? sub.toString() : null);
                claims = new java.util.HashMap<>(claims);
                claims.putAll(userInfoClaims);
            }

            Object emailClaim = claims.get("email");
            String email = emailClaim != null ? emailClaim.toString() : null;
            if (email == null || email.isBlank() || !ApiSupport.emailTrustedEnough(config, claims)) {
                LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée pour " + realmId + "/" + providerId
                        + " : email=" + email + ", email_verified=" + claims.get("email_verified")
                        + ", requireEmailVerified=" + config.requireEmailVerified() + " (claims reçus : " + claims.keySet() + ")");
                ApiSupport.fireLoginFailure(realmId, providerId);
                return new AuthResult.InvalidCredentials();
            }

            Optional<String> idUser = ApiSupport.resolveOrCreateFederatedAccount(realmId, email, claims);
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
                // Same gate as the password and passkey paths: a federated identity carrying the
                // bootstrap admin's email must not be a way back in once the host disabled it.
                LogAPI.warn("Oidc", "[T10] Connexion OIDC refusée sur " + realmId
                        + " : le compte admin de bootstrap est désactivé par l'hôte.");
                return new AuthResult.Blocked(-1);
            }

            SecurityContext secContext = ApiSupport.securityContext(realmId, session);
            secContext.login(new RecordIdUser(idUser.get()), session);
            AuthResult.Success success = new AuthResult.Success(idUser.get(), null);
            ApiSupport.fireLoginSuccess(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser.get()));
            return success;

        } catch (OidcVerificationException e) {
            LogAPI.warn("Oidc", "[T10] Échec de la connexion OIDC via " + providerId + " : " + e);
            ApiSupport.fireLoginFailure(realmId, providerId);
            return new AuthResult.InvalidCredentials();
        } catch (IllegalArgumentException e) {
            LogAPI.warn("Oidc", "[T10] Échec de la connexion OIDC via " + providerId + " : " + e);
            ApiSupport.fireLoginFailure(realmId, providerId);
            return new AuthResult.InvalidCredentials();
        }
    }

    // ----- Surcharges VaadinSession -----
    // Le pont vers HttpSession est le seul travail : l'implementation vit dans la
    // surcharge HttpSession ci-dessus. Adjacentes par construction, pour qu'ajouter
    // une methode a session rende sa jumelle evidente.

    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri, VaadinSession session) {
        return buildOidcAuthorizationUrl(realmId, providerId, redirectUri, VaadinSessionBridge.toHttpSession(session));
    }

    public static AuthResult handleOidcCallback(String realmId, String providerId, String code, String state, VaadinSession session) {
        return handleOidcCallback(realmId, providerId, code, state, VaadinSessionBridge.toHttpSession(session));
    }
}
