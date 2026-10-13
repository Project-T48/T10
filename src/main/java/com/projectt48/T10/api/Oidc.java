package com.projectt48.T10.api;

import com.projectt48.T10.service.OidcService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.OidcProbeResult;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// =====================================================================
public final class Oidc {
    private Oidc() {
    }

    public static List<OidcProviderConfig> listOidcProviders(String realmId) {
        return AppContext.get().getOidcProviders(realmId);
    }

    /**
     * The providers of this realm that may sign somebody in — those whose client secret was lost
     * from the vault left out (see {@link #lostSecretProviders}).
     */
    public static List<OidcProviderConfig> listUsableOidcProviders(String realmId) {
        return AppContext.get().getUsableOidcProviders(realmId);
    }

    /**
     * This realm's providers whose client secret was lost from the vault: refused at sign-in until
     * an administrator enters it again.
     */
    public static Set<String> lostSecretProviders(String realmId) {
        return AppContext.get().getOidcLostSecrets(realmId);
    }

    /** One registered provider by id, empty if this realm has no such provider. */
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
        session.removeAttribute(ApiSupport.oidcProbeKey(realmId, providerId));
        return authRequest.url();
    }

    /**
     * The same address, for an attempt that will not sign anybody in: the exchange runs for real,
     * and what the provider answered is handed to the screen instead of a session.
     *
     * @throws IllegalArgumentException the session is not ADMIN on this realm
     */
    public static String buildOidcProbeUrl(String realmId, String providerId, String redirectUri, HttpSession session) {
        if (!Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId)) {
            LogAPI.warn("Oidc", "[T10] OIDC probe refused on " + realmId + ": ADMIN role missing.");
            throw new IllegalArgumentException("[T10] Probing a provider requires the ADMIN role on this realm.");
        }
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService.AuthorizationRequest authRequest = AppContext.get().getOidcService().buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        session.setAttribute(ApiSupport.oidcProbeKey(realmId, providerId), Boolean.TRUE);
        LogAPI.info("Oidc", "[T10] OIDC probe launched on " + realmId + "/" + providerId
                + ": this return will open no session.");
        return authRequest.url();
    }

    /**
     * VaadinSession overload of {@link #buildOidcProbeUrl(String, String, String, HttpSession)}.
     */
    public static String buildOidcProbeUrl(String realmId, String providerId, String redirectUri, VaadinSession session) {
        return buildOidcProbeUrl(realmId, providerId, redirectUri, VaadinSessionBridge.toHttpSession(session));
    }

    /** Whether the return being handled belongs to a probe rather than to a sign-in. */
    public static boolean isProbe(String realmId, String providerId, HttpSession session) {
        return session != null && Boolean.TRUE.equals(session.getAttribute(ApiSupport.oidcProbeKey(realmId, providerId)));
    }

    /**
     * Runs the return of a probe: the code is exchanged, the token verified, UserInfo consulted the
     * same way a real sign-in would — and then nothing else happens.
     */
    public static OidcProbeResult handleOidcProbe(String realmId, String providerId, String code, String state,
                                                  HttpSession session) {
        session.removeAttribute(ApiSupport.oidcProbeKey(realmId, providerId));
        Object storedRequest = session.getAttribute(ApiSupport.oidcStateKey(realmId, providerId));
        session.removeAttribute(ApiSupport.oidcStateKey(realmId, providerId));
        if (!(storedRequest instanceof OidcService.AuthorizationRequest authRequest)
                || !authRequest.state().equals(state)) {
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    "The returned state does not match the request that left from here."));
        }

        OidcProviderConfig config;
        try {
            config = ApiSupport.requireOidcProvider(realmId, providerId);
        } catch (IllegalStateException gone) {
            // Removed, or its secret lost, between the launch and the return.
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    "The provider can no longer be used: " + gone.getMessage()));
        }
        OidcService oidcService = AppContext.get().getOidcService();
        try {
            OidcService.TokenResponse tokens = oidcService.exchangeCodeForTokens(config, code,
                    authRequest.redirectUri(), authRequest.codeVerifier());
            Map<String, Object> idTokenClaims = oidcService.verifyIdToken(config, tokens.idToken(), authRequest.nonce());

            Map<String, Object> userInfoClaims = Map.of();
            if (config.userinfoEndpoint() != null && !config.userinfoEndpoint().isBlank()
                    && tokens.accessToken() != null) {
                // Always consulted here, not only as a fallback: the point is to show what each
                // source holds, including when the ID token alone would have been enough.
                Object sub = idTokenClaims.get("sub");
                userInfoClaims = oidcService.fetchUserInfoClaims(config, tokens.accessToken(),
                        sub != null ? sub.toString() : null);
            }

            Map<String, Object> merged = new java.util.HashMap<>(idTokenClaims);
            merged.putAll(userInfoClaims);

            String email = ApiSupport.emailOf(config, merged);
            Boolean verified = ApiSupport.saysAnythingAboutVerification(config, merged)
                    ? ApiSupport.isEmailVerified(config, merged) : null;
            boolean trusted = ApiSupport.emailTrustedEnough(config, merged);
            boolean wouldSignIn = email != null && !email.isBlank() && trusted;

            return store(session, new OidcProbeResult(realmId, providerId, true, null,
                    asText(idTokenClaims), asText(userInfoClaims),
                    config.emailClaims(), config.emailVerifiedClaims(), config.usernameClaims(),
                    email, verified, ApiSupport.usernameFor(config, email, merged),
                    wouldSignIn, verdictOf(config, email, trusted, merged)));

        } catch (OidcVerificationException e) {
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    "Token rejected at verification: " + e.getMessage()));
        } catch (RuntimeException e) {
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    "Exchange failed: " + e.getMessage()));
        }
    }

    /** The probe's result, read once — see {@link #handleOidcProbe}. */
    public static Optional<OidcProbeResult> consumeProbeResult(HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        Object result = session.getAttribute(ApiSupport.OIDC_PROBE_RESULT);
        session.removeAttribute(ApiSupport.OIDC_PROBE_RESULT);
        return (result instanceof OidcProbeResult probe) ? Optional.of(probe) : Optional.empty();
    }

    /** VaadinSession overload of {@link #consumeProbeResult(HttpSession)}. */
    public static Optional<OidcProbeResult> consumeProbeResult(VaadinSession session) {
        return consumeProbeResult(VaadinSessionBridge.toHttpSession(session));
    }

    private static OidcProbeResult store(HttpSession session, OidcProbeResult result) {
        session.setAttribute(ApiSupport.OIDC_PROBE_RESULT, result);
        return result;
    }

    /** One sentence saying what a real sign-in would have done with this answer. */
    private static String verdictOf(OidcProviderConfig config, String email, boolean trusted,
                                    Map<String, Object> claims) {
        if (email == null || email.isBlank()) {
            return "No address under " + config.emailClaims() + ": the login would be refused. "
                    + "The provider sent " + claims.keySet() + " — declare the right name with withClaimNames.";
        }
        if (!trusted) {
            return "Address found (" + email + ") but reported as unverified under "
                    + config.emailVerifiedClaims() + ": the login would be refused"
                    + (config.requireEmailVerified() ? " (requireEmailVerified active)." : ".");
        }
        return "The login would succeed, on the address " + email + ".";
    }

    private static Map<String, String> asText(Map<String, Object> claims) {
        Map<String, String> text = new java.util.LinkedHashMap<>();
        claims.forEach((name, value) -> text.put(name, value == null ? "" : value.toString()));
        return text;
    }

    public static AuthResult handleOidcCallback(String realmId, String providerId, String code, String state, HttpSession session) {
        if (KillSwitch.isEngaged()) {
            return ApiSupport.refuseBecauseDisabled(realmId, "handleOidcCallback");
        }
        Object storedRequest = session.getAttribute(ApiSupport.oidcStateKey(realmId, providerId));
        if (!(storedRequest instanceof OidcService.AuthorizationRequest authRequest) || !authRequest.state().equals(state)) {
            LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                    + ": state missing or expired (invalid session on return from the provider)");
            return new AuthResult.InvalidCredentials();
        }
        session.removeAttribute(ApiSupport.oidcStateKey(realmId, providerId));

        if (!AppContext.get().getConfig(realmId).isLoginAllowed()) {
            // As for a password: a provider is one more way in, not a way around the switch.
            LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                    + ": this realm does not allow login.");
            return new AuthResult.LoginDisabled();
        }

        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService oidcService = AppContext.get().getOidcService();

        String email = null;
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

            email = ApiSupport.emailOf(config, claims);
            if (email == null || email.isBlank() || !ApiSupport.emailTrustedEnough(config, claims)) {
                // Names both sides: what T10 looked for, and what the provider actually sent.
                LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                        + ": no usable address. Names looked for " + config.emailClaims()
                        + ", verification looked for under " + config.emailVerifiedClaims()
                        + " (requireEmailVerified=" + config.requireEmailVerified()
                        + ") — claims received: " + claims.keySet() + ".");
                ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
                return new AuthResult.InvalidCredentials();
            }

            Optional<ApiSupport.FederatedArrival> arrival =
                    ApiSupport.resolveOrCreateFederatedAccount(realmId, email, claims, config);
            if (arrival.isEmpty()) {
                LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                        + ": unable to resolve/create the account for " + email + " (open registration disabled?)");
                ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
                return new AuthResult.InvalidCredentials();
            }
            if (arrival.get().waiting()) {
                LogAPI.info("Oidc", "[T10] OIDC arrival on " + realmId + " via " + providerId
                        + ": registration filed, awaiting validation — no session opened.");
                return new AuthResult.AwaitingValidation();
            }
            Optional<String> idUser = Optional.of(arrival.get().idUser());

            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(idUser.get(), realmId);
            if (block.isPresent()) {
                return new AuthResult.Blocked(block.get().timestampEnd());
            }

            if (ApiSupport.isDisabledBootstrapAdmin(realmId, idUser.get())) {
                LogAPI.warn("Oidc", "[T10] OIDC login refused on " + realmId
                        + ": the bootstrap admin account is disabled by the host.");
                return new AuthResult.Blocked(-1);
            }

            SecurityContext secContext = ApiSupport.securityContext(realmId, session);
            UserId account = new UserId(idUser.get());

            // The provider says which address this is
            if (AppContext.get().getUserService().isUseOtp(realmId, idUser.get())) {
                secContext.setAwaiting2Fa(account, session);
                return new AuthResult.AwaitingOtp(idUser.get());
            }

            secContext.login(account, session);
            AuthResult.Success success = new AuthResult.Success(idUser.get(), null);
            ApiSupport.fireLoginSuccess(realmId, idUser.get());
            // As at the end of a password login: arriving through a provider is still arriving, and
            // the requests waiting on this address are waiting all the same.
            Auth.notePendingAccountRequests(realmId, idUser.get(), session);
            return success;

        } catch (OidcVerificationException | IllegalArgumentException e) {
            LogAPI.warn("Oidc", "[T10] OIDC login failed via " + providerId + ": " + e);
            ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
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
