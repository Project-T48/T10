package com.projectt48.T10.api;

import com.projectt48.T10.enums.CredentialCheck;
import com.projectt48.T10.enums.OidcProbeVerdict;
import com.projectt48.T10.exceptions.SecretRequiredException;
import com.projectt48.T10.service.OidcConnectivityTester;
import com.projectt48.T10.service.OidcService;
import com.projectt48.T10.service.OidcLinkService;
import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.functions.ConfigChanges;
import com.projectt48.T10.functions.ConfigHistory;
import com.projectt48.T10.context.SecurityContext;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.T10.interfaces.AuthResult;
import com.projectt48.T10.exceptions.OidcVerificationException;
import com.projectt48.T10.db.OidcProviderDataBase;
import com.projectt48.T10.enums.OidcLinkResult;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.LoginAttempt;
import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.T10.records.OidcLink;
import com.projectt48.T10.records.OidcProbeResult;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.OidcSignIn;
import com.projectt48.T10.records.UserId;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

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
        String kept = secretOrKept(realmId, providerId, issuerUrl, clientSecret);
        changeProvider(realmId, providerId, () -> AppContext.get().registerOidcProviderByDiscovery(realmId,
                providerId, displayName, issuerUrl, clientId, kept, scopes, requireEmailVerified));
    }

    public static void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName,
                                                        String issuerUrl, String clientId, String clientSecret,
                                                        List<String> scopes, boolean requireEmailVerified,
                                                        OidcPrompt prompt) {
        String kept = secretOrKept(realmId, providerId, issuerUrl, clientSecret);
        changeProvider(realmId, providerId, () -> AppContext.get().registerOidcProviderByDiscovery(realmId,
                providerId, displayName, issuerUrl, clientId, kept, scopes, requireEmailVerified, prompt));
    }

    /**
     * Same, saying whether signing out of T10 also ends the provider's own session — only once
     * T10's login address is declared at the provider as an address to come back to after sign-out.
     */
    public static void registerOidcProviderByDiscovery(String realmId, String providerId, String displayName,
                                                        String issuerUrl, String clientId, String clientSecret,
                                                        List<String> scopes, boolean requireEmailVerified,
                                                        OidcPrompt prompt, boolean logoutAtProvider) {
        String kept = secretOrKept(realmId, providerId, issuerUrl, clientSecret);
        changeProvider(realmId, providerId, () -> AppContext.get().registerOidcProviderByDiscovery(realmId,
                providerId, displayName, issuerUrl, clientId, kept, scopes, requireEmailVerified, prompt,
                logoutAtProvider));
    }

    /**
     * What the provider says of these identifiers, nothing being kept: its address is discovered, then a
     * made-up code exchanged. A secret left empty is the one kept for this provider, as when it is
     * registered.
     *
     * @throws OidcVerificationException its address does not answer as a provider's does
     * @throws SecretRequiredException no secret, and none kept for this address
     */
    public static CredentialCheck tryProvider(String realmId, String providerId, String issuerUrl, String clientId,
                                              @Nullable String clientSecret) {
        String secret = secretOrKept(realmId, providerId, issuerUrl, clientSecret);
        return OidcConnectivityTester.testClientCredentials(discoverOidcProvider(providerId, providerId, issuerUrl,
                clientId, secret, null, true));
    }

    /** The secret typed, or the one kept — given to nobody but the provider it was entered for. */
    private static String secretOrKept(String realmId, String providerId, String issuerUrl, @Nullable String typed) {
        if (typed != null && !typed.isBlank()) {
            return typed;
        }
        return getOidcProvider(realmId, providerId)
                .filter(known -> known.issuer() != null && issuerUrl != null
                        && withoutSlash(known.issuer()).equals(withoutSlash(issuerUrl)))
                .map(OidcProviderConfig::clientSecret)
                .filter(secret -> !secret.isBlank())
                .orElseThrow(() -> new SecretRequiredException("[T10] OIDC provider " + realmId + "/" + providerId
                        + ": its secret must be entered, none being kept for this address."));
    }

    private static String withoutSlash(String url) {
        String trimmed = url.trim();
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    public static void unregisterOidcProvider(String realmId, String providerId) {
        changeProvider(realmId, providerId, () -> AppContext.get().unregisterOidcProvider(realmId, providerId));
    }

    /** A provider of this realm, changed — in its configuration history, the client secret without its value. */
    private static void changeProvider(String realmId, String providerId, Runnable change) {
        OidcProviderConfig before = getOidcProvider(realmId, providerId).orElse(null);
        change.run();
        OidcProviderConfig after = getOidcProvider(realmId, providerId).orElse(null);
        String field = "oidc." + providerId + ".";
        ConfigChanges changes = ConfigChanges.of();
        changes.field(field + "displayName", value(before, OidcProviderConfig::displayName), value(after, OidcProviderConfig::displayName))
                .field(field + "issuer", value(before, OidcProviderConfig::issuer), value(after, OidcProviderConfig::issuer))
                .field(field + "clientId", value(before, OidcProviderConfig::clientId), value(after, OidcProviderConfig::clientId))
                .secret(field + "clientSecret", value(before, OidcProviderConfig::clientSecret), value(after, OidcProviderConfig::clientSecret))
                .field(field + "scopes", value(before, OidcProviderConfig::scopes), value(after, OidcProviderConfig::scopes))
                .field(field + "requireEmailVerified", value(before, OidcProviderConfig::requireEmailVerified),
                        value(after, OidcProviderConfig::requireEmailVerified))
                .field(field + "prompt", value(before, OidcProviderConfig::prompt), value(after, OidcProviderConfig::prompt))
                .field(field + "logoutAtProvider", value(before, OidcProviderConfig::logoutAtProvider),
                        value(after, OidcProviderConfig::logoutAtProvider));
        ConfigHistory.record(realmId, changes);
    }

    private static Object value(OidcProviderConfig provider, Function<OidcProviderConfig, Object> field) {
        return provider == null ? null : field.apply(provider);
    }

    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri, HttpSession session) {
        return buildOidcAuthorizationUrl(realmId, providerId, redirectUri, session, false);
    }

    /**
     * Same, and with {@code anotherAccount} the provider is asked to let the person choose the
     * account this once (prompt=select_account) — « Autre compte », rather than being signed in
     * again as whoever its own session holds.
     */
    public static String buildOidcAuthorizationUrl(String realmId, String providerId, String redirectUri,
                                                   HttpSession session, boolean anotherAccount) {
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService oidcService = AppContext.get().getOidcService();
        OidcService.AuthorizationRequest authRequest = anotherAccount
                ? oidcService.buildAuthorizationUrl(config, redirectUri, OidcPrompt.SELECT_ACCOUNT)
                : oidcService.buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        // A probe or a linking left unfinished must not turn this sign-in into one.
        session.removeAttribute(ApiSupport.oidcProbeKey(realmId, providerId));
        session.removeAttribute(ApiSupport.oidcLinkingKey(realmId, providerId));
        return authRequest.url();
    }

    /**
     * The same address, for an attempt that will not sign anybody in: the exchange runs for real,
     * and what the provider answered is handed to the screen instead of a session.
     *
     * @throws IllegalArgumentException the session lacks t10.realm.securite on this realm
     */
    public static String buildOidcProbeUrl(String realmId, String providerId, String redirectUri, HttpSession session) {
        if (!Permissions.has(realmId, session, T10Permissions.REALM_SECURITY)) {
            LogAPI.warn("Oidc", "[T10] OIDC probe refused on " + realmId + ": permission " + T10Permissions.REALM_SECURITY + " missing.");
            throw new IllegalArgumentException("[T10] Probing a provider requires the permission "
                    + T10Permissions.REALM_SECURITY + " on this realm.");
        }
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService.AuthorizationRequest authRequest = AppContext.get().getOidcService().buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        session.removeAttribute(ApiSupport.oidcLinkingKey(realmId, providerId));
        session.setAttribute(ApiSupport.oidcProbeKey(realmId, providerId), Boolean.TRUE);
        LogAPI.info("Oidc", "[T10] OIDC probe launched on " + realmId + "/" + providerId
                + ": this return will open no session.");
        return authRequest.url();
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
                    OidcProbeVerdict.STATE_MISMATCH, null));
        }

        OidcProviderConfig config;
        try {
            config = ApiSupport.requireOidcProvider(realmId, providerId);
        } catch (IllegalStateException gone) {
            // Removed, or its secret lost, between the launch and the return.
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    OidcProbeVerdict.PROVIDER_GONE, gone.getMessage()));
        }
        try {
            Verified exchange = exchangeAndVerify(config, code, authRequest);
            Map<String, Object> idTokenClaims = exchange.claims();

            Map<String, Object> userInfoClaims = Map.of();
            if (config.userinfoEndpoint() != null && !config.userinfoEndpoint().isBlank()
                    && exchange.tokens().accessToken() != null) {
                // Always consulted here, not only as a fallback: the point is to show what each
                // source holds, including when the ID token alone would have been enough.
                userInfoClaims = AppContext.get().getOidcService().fetchUserInfoClaims(config,
                        exchange.tokens().accessToken(), exchange.identity().subject());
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
                    wouldSignIn, verdictOf(email, trusted)));

        } catch (OidcVerificationException e) {
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    OidcProbeVerdict.TOKEN_REFUSED, e.getMessage()));
        } catch (RuntimeException e) {
            return store(session, OidcProbeResult.failed(realmId, providerId,
                    OidcProbeVerdict.EXCHANGE_FAILED, e.getMessage()));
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

    private static OidcProbeResult store(HttpSession session, OidcProbeResult result) {
        session.setAttribute(ApiSupport.OIDC_PROBE_RESULT, result);
        return result;
    }

    /** What a real sign-in would have done with this answer. */
    private static OidcProbeVerdict verdictOf(String email, boolean trusted) {
        if (email == null || email.isBlank()) {
            return OidcProbeVerdict.NO_ADDRESS;
        }
        return trusted ? OidcProbeVerdict.WOULD_SIGN_IN : OidcProbeVerdict.ADDRESS_NOT_VERIFIED;
    }

    private static Map<String, String> asText(Map<String, Object> claims) {
        Map<String, String> text = new java.util.LinkedHashMap<>();
        claims.forEach((name, value) -> text.put(name, value == null ? "" : value.toString()));
        return text;
    }

    public static AuthResult handleOidcCallback(String realmId, String providerId, String code, String state, HttpSession session) {
        try {
            return ApiSupport.logRefusal(realmId, "identity provider " + providerId,
                    oidcCallback(realmId, providerId, code, state, session), null, session);
        } catch (RuntimeException e) {
            // A realm or provider in the address that does not exist here: said here, once.
            LogAPI.warn("Oidc", "[T10] OIDC return refused for " + realmId + "/" + providerId + ": " + e.getMessage());
            throw e;
        }
    }

    private static AuthResult oidcCallback(String realmId, String providerId, String code, String state, HttpSession session) {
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
        OidcLinkService links = AppContext.get().getOidcLinkService();

        String email = null;
        try {
            Verified verified = exchangeAndVerify(config, code, authRequest);
            Map<String, Object> claims = verified.claims();
            OidcService.TokenResponse tokens = verified.tokens();

            if ((ApiSupport.emailOf(config, claims) == null || !ApiSupport.isEmailVerified(config, claims))
                    && config.userinfoEndpoint() != null && !config.userinfoEndpoint().isBlank()
                    && tokens.accessToken() != null) {
                Map<String, Object> userInfoClaims = oidcService.fetchUserInfoClaims(config, tokens.accessToken(),
                        verified.identity().subject());
                claims = new java.util.HashMap<>(claims);
                claims.putAll(userInfoClaims);
            }
            email = ApiSupport.emailOf(config, claims);

            // The provider's identity first: once linked, it is what opens the account, whatever
            // address the provider reports today.
            String idUser = links.find(realmId, verified.identity())
                    .map(OidcLink::idUser)
                    .filter(linked -> AppContext.get().getUserService().realmIds(linked).contains(realmId))
                    .orElse(null);

            if (idUser == null) {
                Optional<UserId> existing = (email == null || email.isBlank())
                        ? Optional.empty() : Accounts.idUserForRescue(realmId, email);
                if (existing.isEmpty()
                        && (email == null || email.isBlank() || !ApiSupport.emailTrustedEnough(config, claims))) {
                    // Names both sides: what T10 looked for, and what the provider actually sent.
                    LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                            + ": no usable address. Names looked for " + config.emailClaims()
                            + ", verification looked for under " + config.emailVerifiedClaims()
                            + " (requireEmailVerified=" + config.requireEmailVerified()
                            + ") — claims received: " + claims.keySet() + ".");
                    ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
                    return new AuthResult.InvalidCredentials();
                }

                if (existing.isPresent()) {
                    // An account this identity never opened: only an address the provider says it
                    // verified proves it is the same person; otherwise its holder links it, password
                    // in hand.
                    if (!ApiSupport.isEmailVerified(config, claims)) {
                        LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                                + ": the address has an account here and the provider does not say it verified"
                                + " it — to be linked from Mon compte.");
                        ApiSupport.fireLoginFailure(realmId,
                                LoginAttempt.oidc(providerId, existing.get().idUser(), email));
                        return new AuthResult.LinkRequired();
                    }
                    idUser = existing.get().idUser();
                    if (links.link(realmId, idUser, verified.identity()) == OidcLinkService.Outcome.OTHER_ACCOUNT) {
                        // Linked to another account between the two reads: that account keeps it.
                        return new AuthResult.InvalidCredentials();
                    }
                } else {
                    Optional<ApiSupport.FederatedArrival> arrival = ApiSupport.resolveOrCreateFederatedAccount(
                            realmId, email, claims, config, verified.identity());
                    if (arrival.isEmpty()) {
                        LogAPI.warn("Oidc", "[T10] OIDC login refused for " + realmId + "/" + providerId
                                + ": unable to resolve/create the account for " + email + " (open registration disabled?)");
                        ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
                        return new AuthResult.InvalidCredentials();
                    }
                    if (arrival.get().waiting()) {
                        // The identity travels with the request: linked when the account is created.
                        LogAPI.info("Oidc", "[T10] OIDC arrival on " + realmId + " via " + providerId
                                + ": registration filed, awaiting validation — no session opened.");
                        return new AuthResult.AwaitingValidation();
                    }
                    idUser = arrival.get().idUser();
                }
            }

            Optional<AccountBlock> block = AppContext.get().getUserBlockService()
                    .getActiveBlock(idUser, realmId);
            if (block.isPresent()) {
                return new AuthResult.Blocked(block.get().timestampEnd());
            }

            if (ApiSupport.isDisabledBootstrapAdmin(realmId, idUser)) {
                LogAPI.warn("Oidc", "[T10] OIDC login refused on " + realmId
                        + ": the bootstrap admin account is disabled by the host.");
                return new AuthResult.Blocked(-1);
            }

            links.noteUse(realmId, verified.identity());
            SecurityContext secContext = ApiSupport.securityContext(realmId, session);
            UserId account = new UserId(idUser);
            rememberSignIn(session, new OidcSignIn(realmId, providerId, accountLabel(config, email, claims),
                    tokens.idToken()));

            // The provider is no substitute for the account's own second factor.
            if (AppContext.get().getUserService().isUseOtp(realmId, idUser)) {
                secContext.setAwaiting2Fa(account, session);
                // No password was given: none has to go, whatever an earlier login left marked.
                ApiSupport.markPasswordExpired(session, realmId, false);
                return new AuthResult.AwaitingOtp(idUser);
            }

            // As at the end of a password login: arriving through a provider is still arriving —
            // what is owed holds the realm, and the requests waiting on this address wait all the same.
            return Auth.openRealm(realmId, idUser, false, null, session);

        } catch (OidcVerificationException | IllegalArgumentException e) {
            LogAPI.warn("Oidc", "[T10] OIDC login failed via " + providerId + ": " + e);
            ApiSupport.fireLoginFailure(realmId, LoginAttempt.oidc(providerId, null, email));
            return new AuthResult.InvalidCredentials();
        }
    }

    /** What a return verified comes to: the tokens, the ID token's claims, and who it names. */
    private record Verified(OidcService.TokenResponse tokens, Map<String, Object> claims, OidcIdentity identity) {
    }

    /**
     * The code exchanged and the ID token verified — then who it names, under this provider's
     * issuer.
     *
     * @throws OidcVerificationException any of it refused, or a token naming nobody
     */
    private static Verified exchangeAndVerify(OidcProviderConfig config, String code,
                                              OidcService.AuthorizationRequest authRequest) {
        OidcService oidcService = AppContext.get().getOidcService();
        OidcService.TokenResponse tokens = oidcService.exchangeCodeForTokens(config, code, authRequest.redirectUri(),
                authRequest.codeVerifier());
        Map<String, Object> claims = oidcService.verifyIdToken(config, tokens.idToken(), authRequest.nonce());
        Object subject = claims.get("sub");
        if (subject == null || subject.toString().isBlank()) {
            throw new OidcVerificationException("[T10] ID token of provider " + config.providerId() + " without \"sub\".");
        }
        return new Verified(tokens, claims, new OidcIdentity(config.issuer(), subject.toString(), config.providerId()));
    }

    /** The address the provider reported, else the name it gave, else its subject. */
    private static String accountLabel(OidcProviderConfig config, String email, Map<String, Object> claims) {
        if (email != null && !email.isBlank()) {
            return email;
        }
        Object name = OidcProviderConfig.firstPresent(claims, config.usernameClaims());
        return name != null ? name.toString() : String.valueOf(claims.get("sub"));
    }

    // ===== Single sign-on: continuing, and signing out at the provider =====

    private static void rememberSignIn(HttpSession session, OidcSignIn signIn) {
        session.setAttribute(ApiSupport.oidcSignInKey(signIn.realmId()), signIn);
    }

    /**
     * The provider this session last signed in to that realm through, and as whom — what the login
     * page offers to continue with. Kept across a sign-out of T10 (see {@link #endSessions}), gone
     * with the browser's session.
     */
    public static Optional<OidcSignIn> lastSignIn(String realmId, HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        Object signIn = session.getAttribute(ApiSupport.oidcSignInKey(realmId));
        return (signIn instanceof OidcSignIn known) ? Optional.of(known) : Optional.empty();
    }

    /**
     * Every realm of this session signed in to through a provider — read before the session is
     * closed, to end the provider's session and to offer to continue afterwards.
     */
    public static List<OidcSignIn> signInsOf(HttpSession session) {
        if (session == null) {
            return List.of();
        }
        List<OidcSignIn> signIns = new java.util.ArrayList<>();
        for (String name : java.util.Collections.list(session.getAttributeNames())) {
            if (session.getAttribute(name) instanceof OidcSignIn signIn) {
                signIns.add(signIn);
            }
        }
        return signIns;
    }

    /**
     * Where the browser goes to end the provider's own session after T10's (OIDC RP-Initiated
     * Logout) — for the first sign-in whose provider is set to, and publishes where; empty when
     * none is.
     *
     * @param postLogoutRedirectUri T10's login page, declared at the provider as an address to come
     * back to after sign-out
     */
    public static Optional<EndSession> endSessions(List<OidcSignIn> signIns, String postLogoutRedirectUri) {
        try {
            return endSession(signIns, postLogoutRedirectUri);
        } catch (RuntimeException unavailable) {
            // T10's own sign-out never depends on the provider's: skipped, said here once.
            LogAPI.warn("Oidc", "[T10] Sign-out at the provider skipped: " + unavailable.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<EndSession> endSession(List<OidcSignIn> signIns, String postLogoutRedirectUri) {
        OidcService oidcService = AppContext.get().getOidcService();
        for (OidcSignIn signIn : signIns) {
            Optional<OidcProviderDataBase.Stored> stored = AppContext.get().findOidcProvider(signIn.realmId(),
                    signIn.providerId());
            if (stored.isEmpty()) {
                continue;
            }
            OidcProviderConfig config = AppContext.get().completeOidcDiscovery(signIn.realmId(), stored.get().config());
            String url = oidcService.buildEndSessionUrl(config, signIn.idToken(), postLogoutRedirectUri);
            if (url != null) {
                LogAPI.info("Oidc", "[T10] Sign-out continued at provider " + signIn.realmId() + "/"
                        + signIn.providerId() + ".");
                return Optional.of(new EndSession(signIn, url));
            }
        }
        return Optional.empty();
    }

    /** A provider session to end: the sign-in it belongs to, and where the browser goes. */
    public record EndSession(OidcSignIn signIn, String url) {
    }

    /**
     * What the browser keeps once signed out of T10: the sign-ins whose provider still holds its own
     * session — all but {@code ended} — without their token, so the login page asks « Continuer en
     * tant que … » rather than signing the same person in again without a word.
     *
     * @param session the session the browser goes on with: the same one, or a new one after the old
     * was invalidated
     */
    public static void rememberAfterSignOut(HttpSession session, List<OidcSignIn> signIns,
                                            Optional<EndSession> ended) {
        for (OidcSignIn signIn : signIns) {
            session.removeAttribute(ApiSupport.oidcSignInKey(signIn.realmId()));
            boolean providerSessionEnded = ended.map(EndSession::signIn)
                    .filter(end -> end.realmId().equals(signIn.realmId())
                            && end.providerId().equals(signIn.providerId()))
                    .isPresent();
            if (!providerSessionEnded) {
                rememberSignIn(session, signIn.withoutToken());
            }
        }
    }

    // ===== Linking a provider from Mon compte =====

    /**
     * Sends the signed-in holder to the provider, to link the identity they sign in with there to
     * this account — once their password is confirmed.
     *
     * @return the address to send the browser to; empty when nobody is signed in to that realm or
     * the password is wrong
     * @throws com.projectt48.T10.exceptions.TooManyAttemptsException too many wrong passwords
     */
    public static Optional<String> startLinking(String realmId, String providerId, String rawPassword,
                                                String redirectUri, HttpSession session) {
        SecurityContext secContext = ApiSupport.securityContext(realmId, session);
        if (!secContext.isAuthenticated()) {
            return Optional.empty();
        }
        String idUser = secContext.getUserId();
        if (!Accounts.verifyPassword(realmId, AppContext.get().getUserService().email(idUser), rawPassword)) {
            LogAPI.warn("Oidc", "[T10] Linking of provider " + realmId + "/" + providerId + " refused for "
                    + idUser + ": wrong password.");
            return Optional.empty();
        }
        OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
        OidcService.AuthorizationRequest authRequest = AppContext.get().getOidcService()
                .buildAuthorizationUrl(config, redirectUri);
        session.setAttribute(ApiSupport.oidcStateKey(realmId, providerId), authRequest);
        session.removeAttribute(ApiSupport.oidcProbeKey(realmId, providerId));
        session.setAttribute(ApiSupport.oidcLinkingKey(realmId, providerId), idUser);
        return Optional.of(authRequest.url());
    }

    /** Whether the return being handled links a provider rather than signing somebody in. */
    public static boolean isLinking(String realmId, String providerId, HttpSession session) {
        return session != null && session.getAttribute(ApiSupport.oidcLinkingKey(realmId, providerId)) != null;
    }

    /**
     * Runs the return of a linking: the code exchanged and the token verified as for a sign-in,
     * then the identity linked to the account that asked — still signed in, and the one that
     * confirmed its password. Nobody is signed in or out.
     */
    public static OidcLinkResult handleOidcLink(String realmId, String providerId, String code, String state,
                                                HttpSession session) {
        Object asking = session.getAttribute(ApiSupport.oidcLinkingKey(realmId, providerId));
        session.removeAttribute(ApiSupport.oidcLinkingKey(realmId, providerId));
        Object storedRequest = session.getAttribute(ApiSupport.oidcStateKey(realmId, providerId));
        session.removeAttribute(ApiSupport.oidcStateKey(realmId, providerId));

        SecurityContext secContext = ApiSupport.securityContext(realmId, session);
        if (!(asking instanceof String idUser) || !secContext.isAuthenticated() || !idUser.equals(secContext.getUserId())
                || !(storedRequest instanceof OidcService.AuthorizationRequest authRequest)
                || !authRequest.state().equals(state)) {
            LogAPI.warn("Oidc", "[T10] Linking of provider " + realmId + "/" + providerId
                    + " refused: not the attempt, or not the account, that left from here.");
            return storeLinkResult(session, realmId, OidcLinkResult.FAILED);
        }
        try {
            OidcProviderConfig config = ApiSupport.requireOidcProvider(realmId, providerId);
            OidcIdentity identity = exchangeAndVerify(config, code, authRequest).identity();
            OidcLinkResult result = switch (AppContext.get().getOidcLinkService().link(realmId, idUser, identity)) {
                case LINKED -> OidcLinkResult.LINKED;
                case ALREADY_THIS_ACCOUNT -> OidcLinkResult.ALREADY_LINKED;
                case OTHER_ACCOUNT -> OidcLinkResult.LINKED_ELSEWHERE;
            };
            return storeLinkResult(session, realmId, result);
        } catch (OidcVerificationException | IllegalStateException | IllegalArgumentException e) {
            LogAPI.warn("Oidc", "[T10] Linking of provider " + realmId + "/" + providerId + " failed: " + e.getMessage());
            return storeLinkResult(session, realmId, OidcLinkResult.FAILED);
        }
    }

    private static OidcLinkResult storeLinkResult(HttpSession session, String realmId, OidcLinkResult result) {
        session.setAttribute(ApiSupport.oidcLinkResultKey(realmId), result);
        return result;
    }

    /** How the last linking ended, once — for Mon compte to say it. */
    public static Optional<OidcLinkResult> consumeLinkResult(String realmId, HttpSession session) {
        if (session == null) {
            return Optional.empty();
        }
        Object result = session.getAttribute(ApiSupport.oidcLinkResultKey(realmId));
        session.removeAttribute(ApiSupport.oidcLinkResultKey(realmId));
        return (result instanceof OidcLinkResult known) ? Optional.of(known) : Optional.empty();
    }

    /** The provider identities that sign in to the account signed in to that realm. */
    public static List<OidcLink> myLinks(String realmId, HttpSession session) {
        SecurityContext secContext = ApiSupport.securityContext(realmId, session);
        if (!secContext.isAuthenticated()) {
            return List.of();
        }
        return AppContext.get().getOidcLinkService().list(realmId, secContext.getUserId());
    }

    /**
     * Unlinks one of them — one rescue key, as for removing a passkey: that identity no longer
     * opens the account, and the provider's next return is treated as a first arrival.
     *
     * @return whether the account signed in had that link
     * @throws IllegalArgumentException the session is not signed in to that realm
     * @throws com.projectt48.T10.exceptions.IdentityProofRefusedException the rescue key is wrong or
     * already used
     */
    public static boolean unlink(String realmId, String issuer, String subject, String rescueKey,
                                 HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Unlinking a provider");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Unlinking a provider");
        return AppContext.get().getOidcLinkService().unlink(realmId, idUser, issuer, subject);
    }

    public static Optional<String> consumeCallbackFailure(HttpSession session) {
        return Optional.ofNullable(com.projectt48.T10.security.TargetUrlCache.consumeOidcCallbackFailure(session));
    }
}
