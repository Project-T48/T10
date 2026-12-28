package com.projectt48.T10.service;

import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.enums.OidcWellKnownProvider;
import com.projectt48.T10.exceptions.OidcVerificationException;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.OidcProviderRequest;
import com.projectt48.globalEncryptCore.enumClass.enumJwsAlgorithm;
import com.projectt48.globalEncryptVector.api.certificate.jsonWebKeySet;
import com.projectt48.globalEncryptVector.api.certificate.jwsSigner;
import com.projectt48.globalEncryptVector.api.certificate.jwtClaims;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression tests for two bugs found and fixed by hand while wiring up a real IdP — neither had a
 * test guarding it afterwards:
 */
@Tag("authentication")
class OidcServiceTest {

    private HttpServer server;
    private String baseUrl;
    private OidcService oidcService;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); // port 0 = libre
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        oidcService = new OidcService();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    @DisplayName("A provider's address is https, but for this machine and a bare IP address")
    void clearTextIsRefused() {
        for (String accepted : java.util.List.of("https://login.example.com", "http://localhost:8180/realms/x",
                "http://192.168.1.20:8180", "http://[::1]:8180")) {
            OidcService.requireSecure(accepted, "issuerUrl", "p");
        }
        for (String refused : java.util.List.of("http://login.example.com", "ftp://192.168.1.20", "login.example.com",
                "http://localhost.example.com", "ht tp://x")) {
            assertThrows(OidcVerificationException.class, () -> OidcService.requireSecure(refused, "issuerUrl", "p"), refused);
        }
    }

    @Test
    @DisplayName("Microsoft's issuer names the tenant")
    void microsoftNamesItsTenant() {
        assertTrue(OidcWellKnownProvider.MICROSOFT.needsTenant());
        assertEquals("https://login.microsoftonline.com/9188040d-6c67-4c5b-b112-36a304b66dad/v2.0",
                OidcWellKnownProvider.MICROSOFT.issuerUrl(" 9188040d-6c67-4c5b-b112-36a304b66dad "));
        assertThrows(IllegalArgumentException.class, () -> OidcWellKnownProvider.MICROSOFT.issuerUrl("a/../b"));
        assertFalse(OidcWellKnownProvider.GOOGLE.needsTenant());
    }

    /** Serves {@code body} at {@code path}, in place of what was served there. */
    private void serve(String path, String body) {
        try {
            server.removeContext(path);
        } catch (IllegalArgumentException nothingServedYet) {
            // first time at this path
        }
        server.createContext(path, exchange -> {
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
    }

    private void serveDiscovery(String advertisedIssuer) {
        serveDiscovery(advertisedIssuer, "");
    }

    /** @param extra further members of the document, each followed by a comma */
    private void serveDiscovery(String advertisedIssuer, String extra) {
        serve("/.well-known/openid-configuration", """
                {
                  %s
                  "issuer": "%s",
                  "authorization_endpoint": "%s/authorize",
                  "token_endpoint": "%s/token",
                  "jwks_uri": "%s/jwks",
                  "userinfo_endpoint": "%s/userinfo"
                }
                """.formatted(extra, advertisedIssuer, baseUrl, baseUrl, baseUrl, baseUrl));
    }

    private OidcProviderConfig discover() {
        return oidcService.discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "client-secret")
                .withDisplayName("Provider 1"));
    }

    @Test
    @DisplayName("Discovery succeeds when the provider advertises its issuer with a trailing slash")
    void trailingSlashIssuerIsAccepted() {
        serveDiscovery(baseUrl + "/");

        OidcProviderConfig config = discover();

        assertNotNull(config, "An issuer with a trailing slash must be accepted");
        // The advertised form is what gets stored: JWT `iss` claims will carry it verbatim, so
        // trimming it here would break every subsequent token verification.
        assertEquals(baseUrl + "/", config.issuer(),
                "The stored issuer must remain the exact form announced by the provider");
    }

    @Test
    @DisplayName("Discovery succeeds on an exactly matching issuer")
    void exactIssuerIsAccepted() {
        serveDiscovery(baseUrl);
        assertEquals(baseUrl, discover().issuer());
    }

    @Test
    @DisplayName("A genuinely different issuer is still rejected")
    void mismatchedIssuerIsStillRejected() {
        // The normalization fix must not have loosened the check itself: this is the
        // issuer-confusion guard (OIDC Discovery §4.3), and it has to keep failing closed.
        serveDiscovery("https://another-issuer.example.com");

        assertThrows(OidcVerificationException.class, this::discover,
                "A really different issuer must still be refused");
    }

    @Test
    @DisplayName("An incomplete discovery document is rejected")
    void incompleteDiscoveryIsRejected() {
        serve("/.well-known/openid-configuration",
                "{\"issuer\": \"" + baseUrl + "\", \"authorization_endpoint\": \"" + baseUrl + "/authorize\"}");

        assertThrows(OidcVerificationException.class, this::discover,
                "A document without token_endpoint/jwks_uri must be refused");
    }

    @Test
    @DisplayName("The authorization URL carries the provider's prompt, and none by default")
    void authorizationUrlCarriesThePrompt() {
        serveDiscovery(baseUrl);
        OidcProviderConfig singleSignOn = discover();
        OidcProviderConfig askingAgain = oidcService.discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "client-secret")
                .withDisplayName("Provider 1").withPrompt(OidcPrompt.LOGIN));

        // By default the provider's own session decides: sending nothing keeps single sign-on.
        assertFalse(oidcService.buildAuthorizationUrl(singleSignOn, "https://app.example.com/oidc-callback")
                .url().contains("prompt="));
        assertTrue(oidcService.buildAuthorizationUrl(askingAgain, "https://app.example.com/oidc-callback")
                .url().contains("&prompt=login"));
    }

    @Test
    @DisplayName("A blank issuer URL is refused before any network call")
    void blankIssuerIsRefused() {
        assertThrows(OidcVerificationException.class,
                () -> oidcService.discoverProvider(OidcProviderRequest.of("p", "  ", "id", "secret")
                .withDisplayName("P")));
    }

    @Test
    @DisplayName("The optional userinfo_endpoint is captured when present")
    void userinfoEndpointIsCaptured() {
        serveDiscovery(baseUrl);
        assertEquals(baseUrl + "/userinfo", discover().userinfoEndpoint());
    }

    @Test
    @DisplayName("A null claim is dropped rather than turned into the string \"null\"")
    void nullClaimIsDroppedNotStringified() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        // A provider that sends the key with a JSON null instead of omitting it.
        serve("/userinfo", "{\"sub\": \"user-123\", \"email\": null, \"name\": \"Alice\"}");

        Map<String, Object> claims = oidcService.fetchUserInfoClaims(config, "access-token", "user-123");

        assertFalse(claims.containsKey("email"),
                "A JSON null claim must be absent from the map, not present with the value \"null\"");
        assertNull(claims.get("email"));
        // Had it been stringified, "null".isBlank() would be false and handleOidcCallback would
        // have created an account under the literal email address "null".
        assertEquals("Alice", claims.get("name"), "The real claims must remain intact");
        assertEquals("user-123", claims.get("sub"));
    }

    @Test
    @DisplayName("A UserInfo response describing another subject is rejected")
    void mismatchedSubjectIsRejected() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        serve("/userinfo", "{\"sub\": \"someone-else\", \"email\": \"alice@example.com\"}");

        // The access token is opaque to T10, so comparing `sub` against the already-verified ID
        // token is the only thing standing between a misrouted token and account takeover.
        assertThrows(OidcVerificationException.class,
                () -> oidcService.fetchUserInfoClaims(config, "access-token", "user-123"),
                "A sub different from the ID token's must be refused");
    }

    @Test
    @DisplayName("Scopes fall back to the OIDC defaults when unspecified")
    void scopesFallBackToDefaults() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        assertTrue(config.scopes().contains("openid"), "openid is mandatory in OIDC");
        assertTrue(config.scopes().contains("email"),
                "email must be requested by default, otherwise no account can be resolved");
    }

    @Test
    @DisplayName("The authorization URL carries PKCE and the anti-replay parameters")
    void authorizationUrlCarriesPkceAndState() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        OidcService.AuthorizationRequest request =
                oidcService.buildAuthorizationUrl(config, "https://app.example.com/oidc-callback");

        assertTrue(request.url().contains("code_challenge="), "PKCE: code_challenge expected");
        assertTrue(request.url().contains("code_challenge_method=S256"), "PKCE: S256 method expected");
        assertTrue(request.url().contains("state="), "anti-CSRF state expected");
        assertTrue(request.url().contains("nonce="), "anti-replay nonce expected");
        assertNotNull(request.codeVerifier(), "The verifier must be kept for the code exchange");
        assertNotNull(request.state());
        assertNotNull(request.nonce());
    }

    @Test
    @DisplayName("Two authorization requests never reuse state, nonce or verifier")
    void authorizationRequestsAreUnique() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        OidcService.AuthorizationRequest first = oidcService.buildAuthorizationUrl(config, "https://app/cb");
        OidcService.AuthorizationRequest second = oidcService.buildAuthorizationUrl(config, "https://app/cb");

        // Reuse would defeat the anti-CSRF/anti-replay purpose of these values entirely.
        assertFalse(first.state().equals(second.state()), "state must be unique per attempt");
        assertFalse(first.nonce().equals(second.nonce()), "nonce must be unique per attempt");
        assertFalse(first.codeVerifier().equals(second.codeVerifier()), "codeVerifier must be unique");
    }

    // ===== ID tokens, signed here and checked against a served JWKS =====

    @Test
    @DisplayName("A properly signed ID token is verified")
    void signedIdTokenIsVerified() {
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();

        Map<String, Object> claims = oidcService.verifyIdToken(config, idToken(keys), NONCE);

        assertEquals("user-123", claims.get("sub"));
        assertEquals(Boolean.TRUE, claims.get("email_verified"), "A boolean claim stays a boolean");
    }

    @Test
    @DisplayName("An ID token without an expiry is refused")
    void idTokenWithoutExpiryIsRefused() {
        // Accepted as it came, a token without `exp` never stopped being valid.
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        String token = keys.sign(claims().build());

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, token, NONCE));
    }

    @Test
    @DisplayName("An ID token without issued-at, or issued in the future, is refused")
    void idTokenIssuedAtIsChecked() {
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        Instant inAnHour = Instant.now().plusSeconds(3600);
        String noIssuedAt = keys.sign(claims().expiresAt(inAnHour).build());
        String fromTheFuture = keys.sign(claims().expiresAt(inAnHour).issuedAt(Instant.now().plusSeconds(600)).build());

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, noIssuedAt, NONCE));
        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, fromTheFuture, NONCE));
    }

    @Test
    @DisplayName("A token not yet valid is refused, one a few seconds early is accepted")
    void notBeforeAllowsClockSkew() {
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        String inTenMinutes = keys.sign(valid().notBefore(Instant.now().plusSeconds(600)).build());
        String inTenSeconds = keys.sign(valid().notBefore(Instant.now().plusSeconds(10)).build());

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, inTenMinutes, NONCE));
        // Ten seconds between the provider's clock and T10's is not an attack.
        assertEquals("user-123", oidcService.verifyIdToken(config, inTenSeconds, NONCE).get("sub"));
    }

    @Test
    @DisplayName("Another nonce, issuer or audience is refused")
    void claimsMustBeThisSignIns() {
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        String otherIssuer = keys.sign(valid().issuer("https://elsewhere.example.com").build());
        String otherAudience = keys.sign(valid().audience("another-client").build());

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, idToken(keys), "other"));
        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, otherIssuer, NONCE));
        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, otherAudience, NONCE));
    }

    @Test
    @DisplayName("A token for several audiences must name T10 as its authorized party")
    void severalAudiencesNeedThisClientAsAuthorizedParty() {
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.RS256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        String forAnother = keys.sign(valid().audience("client-id", "another-client")
                .authorizedParty("another-client").build());
        String forT10 = keys.sign(valid().audience("client-id", "another-client")
                .authorizedParty("client-id").build());

        // Issued to another application that also lists T10: replaying it here would sign in as
        // whoever signed in there.
        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, forAnother, NONCE));
        assertEquals("user-123", oidcService.verifyIdToken(config, forT10, NONCE).get("sub"));
    }

    @Test
    @DisplayName("An ES256 token is verified when the provider says it signs with ES256")
    void es256IsVerifiedWhenAdvertised() {
        serveDiscovery(baseUrl, "\"id_token_signing_alg_values_supported\": [\"ES256\", \"RS256\"],");
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.ES256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();

        assertEquals("user-123", oidcService.verifyIdToken(config, idToken(keys), NONCE).get("sub"));
    }

    @Test
    @DisplayName("A token signed with an algorithm the provider does not say it uses is refused")
    void unadvertisedAlgorithmIsRefused() {
        // Discovery without the list: RS256 only, as OIDC requires of every provider.
        serveDiscovery(baseUrl);
        jwsSigner keys = jwsSigner.generate(enumJwsAlgorithm.ES256);
        serveJwks(new AtomicReference<>(jwks(keys)));
        OidcProviderConfig config = discover();
        String token = idToken(keys);

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, token, NONCE));
    }

    @Test
    @DisplayName("Advertised algorithms T10 cannot check are left out, RS256 remains the floor")
    void acceptedAlgorithmsAreTheSupportedOnes() {
        serveDiscovery(baseUrl, "\"id_token_signing_alg_values_supported\": [\"HS256\", \"none\", \"ES256\"],");
        assertEquals(Set.of(enumJwsAlgorithm.ES256), OidcService.acceptedAlgorithms(discover()));

        serveDiscovery(baseUrl, "\"id_token_signing_alg_values_supported\": [\"HS256\"],");
        assertEquals(Set.of(enumJwsAlgorithm.RS256), OidcService.acceptedAlgorithms(
                new OidcService().discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "secret")
                .withDisplayName("Provider 1"))));
    }

    @Test
    @DisplayName("A key the provider rotated in is fetched at once, not when the cache expires")
    void rotatedKeyIsFetchedAtOnce() {
        // Before: up to ten minutes of refused logins after the provider rotated its signing key.
        serveDiscovery(baseUrl);
        jwsSigner before = jwsSigner.generate(enumJwsAlgorithm.RS256);
        jwsSigner after = jwsSigner.generate(enumJwsAlgorithm.RS256);
        AtomicReference<String> published = new AtomicReference<>(jwks(before));
        serveJwks(published);
        OidcService service = new OidcService(Duration.ZERO);
        OidcProviderConfig config = service.discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "client-secret")
                .withDisplayName("Provider 1"));

        service.verifyIdToken(config, idToken(before), NONCE);
        published.set(jwks(after));

        Map<String, Object> claims = service.verifyIdToken(config, idToken(after), NONCE);
        assertEquals("user-123", claims.get("sub"), "The new key must be fetched without waiting");
    }

    @Test
    @DisplayName("Tokens naming unknown key ids do not make every login fetch the key set again")
    void unknownKeyIdsAreNotFetchedWithinTheInterval() {
        serveDiscovery(baseUrl);
        jwsSigner first = jwsSigner.generate(enumJwsAlgorithm.RS256);
        jwsSigner second = jwsSigner.generate(enumJwsAlgorithm.RS256);
        AtomicInteger fetches = serveJwks(new AtomicReference<>(jwks(first, second)));
        OidcProviderConfig config = discover();

        oidcService.verifyIdToken(config, idToken(first), NONCE);
        for (int i = 0; i < 3; i++) {
            String token = idToken(jwsSigner.generate(enumJwsAlgorithm.RS256));
            assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, token, NONCE));
        }

        assertEquals(1, fetches.get(), "In the meantime, no unknown key must trigger the retrieval again");
    }

    // ===== What discovery says beyond the endpoints =====

    @Test
    @DisplayName("The client secret goes in a header unless the provider only takes it in the body")
    void clientSecretGoesWhereTheProviderWantsIt() {
        serveDiscovery(baseUrl);
        assertTrue(discover().effectiveDiscovery().secretInHeader(), "Silence means client_secret_basic");

        serveDiscovery(baseUrl, "\"token_endpoint_auth_methods_supported\": [\"client_secret_post\", \"private_key_jwt\"],");
        OidcProviderConfig postOnly = new OidcService().discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "client-secret")
                .withDisplayName("Provider 1"));
        assertFalse(postOnly.effectiveDiscovery().secretInHeader());
    }

    @Test
    @DisplayName("A provider taking the client secret in no way T10 knows is refused at discovery")
    void unknownClientAuthenticationIsRefused() {
        serveDiscovery(baseUrl, "\"token_endpoint_auth_methods_supported\": [\"private_key_jwt\"],");
        assertThrows(OidcVerificationException.class, this::discover);
    }

    @Test
    @DisplayName("client_secret_basic: the pair, form-encoded, in the header and not in the body")
    void codeExchangeWithBasicAuthentication() {
        serveDiscovery(baseUrl);
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        serveToken(authorization, body);
        OidcProviderConfig config = oidcService.discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client id", "s3cr:t&")
                .withDisplayName("Provider 1"));

        OidcService.TokenResponse tokens = oidcService.exchangeCodeForTokens(config, "the-code",
                "https://app.example.com/oidc-callback", "verifier");

        assertEquals("id-token", tokens.idToken());
        String expected = "Basic " + Base64.getEncoder().encodeToString(
                "client+id:s3cr%3At%26".getBytes(StandardCharsets.UTF_8));
        assertEquals(expected, authorization.get());
        assertFalse(body.get().contains("client_secret"), "The secret must not also travel in the body");
        assertTrue(body.get().contains("code=the-code"));
    }

    @Test
    @DisplayName("client_secret_post, and a provider not yet discovered again: the secret in the body")
    void codeExchangeWithPostAuthentication() {
        serveDiscovery(baseUrl);
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();
        serveToken(authorization, body);
        OidcProviderConfig legacy = discover().withDiscovery(null);

        oidcService.exchangeCodeForTokens(legacy, "the-code", "https://app.example.com/oidc-callback", "verifier");

        assertNull(authorization.get());
        assertTrue(body.get().contains("client_id=client-id"));
        assertTrue(body.get().contains("client_secret=client-secret"));
    }

    @Test
    @DisplayName("Sign-out at the provider: only when set, and only if it publishes where")
    void endSessionUrlFollowsTheSetting() {
        serveDiscovery(baseUrl, "\"end_session_endpoint\": \"" + baseUrl + "/logout\",");
        OidcProviderConfig config = discover();
        assertEquals(baseUrl + "/logout", config.effectiveDiscovery().endSessionEndpoint());

        assertNull(oidcService.buildEndSessionUrl(config, "id-token", "https://app.example.com/login"),
                "Off by default");

        String url = oidcService.buildEndSessionUrl(config.withLogoutAtProvider(true), "id-token",
                "https://app.example.com/login");
        assertTrue(url.startsWith(baseUrl + "/logout?client_id=client-id"));
        assertTrue(url.contains("&post_logout_redirect_uri=https%3A%2F%2Fapp.example.com%2Flogin"));
        assertTrue(url.contains("&id_token_hint=id-token"));

        serveDiscovery(baseUrl);
        OidcProviderConfig withoutEndpoint = new OidcService().discoverProvider(OidcProviderRequest.of("provider-1", baseUrl, "client-id", "client-secret")
                .withDisplayName("Provider 1")).withLogoutAtProvider(true);
        assertNull(oidcService.buildEndSessionUrl(withoutEndpoint, "id-token", "https://app.example.com/login"));
    }

    @Test
    @DisplayName("Another account: the provider is asked to let the user choose, this once")
    void selectAccountPromptOverridesTheSetting() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        assertTrue(oidcService.buildAuthorizationUrl(config, "https://app/cb", OidcPrompt.SELECT_ACCOUNT)
                .url().contains("&prompt=select_account"));
    }

    private static final String NONCE = "nonce-1";

    /** What the discovered provider says, for this sign-in, without expiry or issue time. */
    private jwtClaims.builder claims() {
        return jwtClaims.builder().issuer(baseUrl).audience("client-id").subject("user-123").nonce(NONCE)
                .claim("email", "alice@example.com").claim("email_verified", true);
    }

    /** Same, valid for an hour from now. */
    private jwtClaims.builder valid() {
        return claims().issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(3600));
    }

    private String idToken(jwsSigner keys) {
        return keys.sign(valid().build());
    }

    private static String jwks(jwsSigner... signers) {
        return jsonWebKeySet.of(Arrays.stream(signers).map(jwsSigner::publicKey).toList()).toJson();
    }

    /** A token endpoint keeping what it was sent. */
    private void serveToken(AtomicReference<String> authorization, AtomicReference<String> body) {
        server.createContext("/token", exchange -> {
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] payload = "{\"access_token\": \"access\", \"id_token\": \"id-token\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
    }

    /** Serves the JWKS currently held by {@code body}, counting the fetches. */
    private AtomicInteger serveJwks(AtomicReference<String> body) {
        AtomicInteger fetches = new AtomicInteger();
        server.createContext("/jwks", exchange -> {
            fetches.incrementAndGet();
            byte[] payload = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(payload);
            }
        });
        return fetches;
    }

    @Test
    @DisplayName("An address in clear is refused where the token goes, and left out where the browser signs out")
    void otherAddressesInClear() {
        serve("/.well-known/openid-configuration", """
                {"issuer": "%s", "authorization_endpoint": "%s/authorize", "token_endpoint": "%s/token",
                 "jwks_uri": "%s/jwks", "userinfo_endpoint": "http://idp.example.com/userinfo"}
                """.formatted(baseUrl, baseUrl, baseUrl, baseUrl));
        assertThrows(OidcVerificationException.class, this::discover);

        serveDiscovery(baseUrl, "\"end_session_endpoint\": \"http://idp.example.com/logout\",");
        assertNull(discover().effectiveDiscovery().endSessionEndpoint());
    }
}
