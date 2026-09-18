package com.projectt48.T10.Service;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.projectt48.T10.enums.OidcPrompt;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.OidcProviderConfig;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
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
 * <ol>
 *   <li>The discovery issuer check normalized only the configured URL, not the one returned by the
 *       provider, so any IdP advertising its issuer with a trailing slash (oidctest.wsweet.org
 *       does) failed every registration with a mismatch that looked like a misconfiguration.</li>
 *   <li>flattenClaims turned a JSON {@code null} claim into the four-character string "null",
 *       which passed the caller's {@code isBlank()} check — a provider sending
 *       {@code "email": null} would have had an account created under the literal address
 *       "null".</li>
 * </ol>
 * And for the ID token itself, signed here with RSA keys served as a JWKS: a token without an expiry
 * is refused, and a key the provider rotated in is fetched at once — boundedly.
 * <p>
 * All of it needs a live discovery/UserInfo/JWKS endpoint, so this spins up the JDK's own HttpServer on
 * a loopback port rather than mocking the HTTP client — it exercises the real request path.
 */
class OidcServiceTest {

    private static final Gson GSON = new Gson();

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

    private void serve(String path, String body) {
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
        serve("/.well-known/openid-configuration", """
                {
                  "issuer": "%s",
                  "authorization_endpoint": "%s/authorize",
                  "token_endpoint": "%s/token",
                  "jwks_uri": "%s/jwks",
                  "userinfo_endpoint": "%s/userinfo"
                }
                """.formatted(advertisedIssuer, baseUrl, baseUrl, baseUrl, baseUrl));
    }

    private OidcProviderConfig discover() {
        return oidcService.discoverProvider("provider-1", "Provider 1", baseUrl,
                "client-id", "client-secret", null, true);
    }

    @Test
    @DisplayName("Discovery succeeds when the provider advertises its issuer with a trailing slash")
    void trailingSlashIssuerIsAccepted() {
        // The exact shape that used to fail: configured "http://host", advertised "http://host/".
        serveDiscovery(baseUrl + "/");

        OidcProviderConfig config = discover();

        assertNotNull(config, "Un issuer avec slash final doit être accepté");
        // The advertised form is what gets stored: JWT `iss` claims will carry it verbatim, so
        // trimming it here would break every subsequent token verification.
        assertEquals(baseUrl + "/", config.issuer(),
                "L'issuer stocké doit rester la forme exacte annoncée par le fournisseur");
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
        serveDiscovery("https://un-autre-emetteur.example.com");

        assertThrows(OidcVerificationException.class, this::discover,
                "Un émetteur réellement différent doit toujours être refusé");
    }

    @Test
    @DisplayName("An incomplete discovery document is rejected")
    void incompleteDiscoveryIsRejected() {
        serve("/.well-known/openid-configuration",
                "{\"issuer\": \"" + baseUrl + "\", \"authorization_endpoint\": \"" + baseUrl + "/authorize\"}");

        assertThrows(OidcVerificationException.class, this::discover,
                "Un document sans token_endpoint/jwks_uri doit être refusé");
    }

    @Test
    @DisplayName("The authorization URL carries the provider's prompt, and none by default")
    void authorizationUrlCarriesThePrompt() {
        serveDiscovery(baseUrl);
        OidcProviderConfig singleSignOn = discover();
        OidcProviderConfig askingAgain = oidcService.discoverProvider("provider-1", "Provider 1", baseUrl,
                "client-id", "client-secret", null, true, OidcPrompt.LOGIN);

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
                () -> oidcService.discoverProvider("p", "P", "  ", "id", "secret", null, true));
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
                "Un claim JSON null doit être absent de la map, pas présent avec la valeur \"null\"");
        assertNull(claims.get("email"));
        // Had it been stringified, "null".isBlank() would be false and handleOidcCallback would
        // have created an account under the literal email address "null".
        assertEquals("Alice", claims.get("name"), "Les claims réels doivent rester intacts");
        assertEquals("user-123", claims.get("sub"));
    }

    @Test
    @DisplayName("A UserInfo response describing another subject is rejected")
    void mismatchedSubjectIsRejected() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        serve("/userinfo", "{\"sub\": \"quelqu-un-d-autre\", \"email\": \"alice@example.com\"}");

        // The access token is opaque to T10, so comparing `sub` against the already-verified ID
        // token is the only thing standing between a misrouted token and account takeover.
        assertThrows(OidcVerificationException.class,
                () -> oidcService.fetchUserInfoClaims(config, "access-token", "user-123"),
                "Un sub différent de celui de l'ID token doit être refusé");
    }

    @Test
    @DisplayName("Scopes fall back to the OIDC defaults when unspecified")
    void scopesFallBackToDefaults() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        assertTrue(config.scopes().contains("openid"), "openid est obligatoire en OIDC");
        assertTrue(config.scopes().contains("email"),
                "email doit être demandé par défaut, sinon aucun compte ne peut être résolu");
    }

    @Test
    @DisplayName("The authorization URL carries PKCE and the anti-replay parameters")
    void authorizationUrlCarriesPkceAndState() {
        serveDiscovery(baseUrl);
        OidcProviderConfig config = discover();

        OidcService.AuthorizationRequest request =
                oidcService.buildAuthorizationUrl(config, "https://app.example.com/oidc-callback");

        assertTrue(request.url().contains("code_challenge="), "PKCE : code_challenge attendu");
        assertTrue(request.url().contains("code_challenge_method=S256"), "PKCE : méthode S256 attendue");
        assertTrue(request.url().contains("state="), "state anti-CSRF attendu");
        assertTrue(request.url().contains("nonce="), "nonce anti-rejeu attendu");
        assertNotNull(request.codeVerifier(), "Le verifier doit être conservé pour l'échange de code");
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
        assertFalse(first.state().equals(second.state()), "state doit être unique par tentative");
        assertFalse(first.nonce().equals(second.nonce()), "nonce doit être unique par tentative");
        assertFalse(first.codeVerifier().equals(second.codeVerifier()), "codeVerifier doit être unique");
    }

    // ===== ID tokens, signed here and checked against a served JWKS =====

    @Test
    @DisplayName("A properly signed ID token is verified")
    void signedIdTokenIsVerified() throws Exception {
        serveDiscovery(baseUrl);
        KeyPair keys = rsaKeys();
        serveJwks(new AtomicReference<>(jwks(Map.of("k1", keys))));
        OidcProviderConfig config = discover();

        Map<String, Object> claims = oidcService.verifyIdToken(config, idToken(keys, "k1", inAnHour()), NONCE);

        assertEquals("user-123", claims.get("sub"));
    }

    @Test
    @DisplayName("An ID token without an expiry is refused")
    void idTokenWithoutExpiryIsRefused() throws Exception {
        // Accepted as it came, a token without `exp` never stopped being valid.
        serveDiscovery(baseUrl);
        KeyPair keys = rsaKeys();
        serveJwks(new AtomicReference<>(jwks(Map.of("k1", keys))));
        OidcProviderConfig config = discover();
        String token = idToken(keys, "k1", null);

        assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, token, NONCE));
    }

    @Test
    @DisplayName("A key the provider rotated in is fetched at once, not when the cache expires")
    void rotatedKeyIsFetchedAtOnce() throws Exception {
        // Before: up to ten minutes of refused logins after the provider rotated its signing key.
        serveDiscovery(baseUrl);
        KeyPair before = rsaKeys();
        KeyPair after = rsaKeys();
        AtomicReference<String> published = new AtomicReference<>(jwks(Map.of("k1", before)));
        serveJwks(published);
        OidcService service = new OidcService(Duration.ZERO);
        OidcProviderConfig config = service.discoverProvider("provider-1", "Provider 1", baseUrl,
                "client-id", "client-secret", null, true);

        service.verifyIdToken(config, idToken(before, "k1", inAnHour()), NONCE);
        published.set(jwks(Map.of("k2", after)));

        Map<String, Object> claims = service.verifyIdToken(config, idToken(after, "k2", inAnHour()), NONCE);
        assertEquals("user-123", claims.get("sub"), "La nouvelle clé doit être récupérée sans attendre");
    }

    @Test
    @DisplayName("Tokens naming unknown key ids do not make every login fetch the key set again")
    void unknownKeyIdsAreNotFetchedWithinTheInterval() throws Exception {
        serveDiscovery(baseUrl);
        KeyPair first = rsaKeys();
        KeyPair second = rsaKeys();
        KeyPair stranger = rsaKeys();
        AtomicInteger fetches = serveJwks(new AtomicReference<>(jwks(Map.of("k1", first, "k2", second))));
        OidcProviderConfig config = discover();

        oidcService.verifyIdToken(config, idToken(first, "k1", inAnHour()), NONCE);
        for (int i = 0; i < 3; i++) {
            String token = idToken(stranger, "inconnue-" + i, inAnHour());
            assertThrows(OidcVerificationException.class, () -> oidcService.verifyIdToken(config, token, NONCE));
        }

        assertEquals(1, fetches.get(), "Dans l'intervalle, aucune clé inconnue ne doit relancer la récupération");
    }

    private static final String NONCE = "nonce-1";

    private static KeyPair rsaKeys() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }

    private static long inAnHour() {
        return Instant.now().plusSeconds(3600).getEpochSecond();
    }

    private static String base64Url(byte[] value) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    /** A JWK integer: big-endian, without the sign byte BigInteger adds. */
    private static String unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            bytes = Arrays.copyOfRange(bytes, 1, bytes.length);
        }
        return base64Url(bytes);
    }

    private static String jwks(Map<String, KeyPair> keysById) {
        JsonArray keys = new JsonArray();
        keysById.forEach((kid, pair) -> {
            RSAPublicKey key = (RSAPublicKey) pair.getPublic();
            JsonObject jwk = new JsonObject();
            jwk.addProperty("kty", "RSA");
            jwk.addProperty("kid", kid);
            jwk.addProperty("n", unsigned(key.getModulus()));
            jwk.addProperty("e", unsigned(key.getPublicExponent()));
            keys.add(jwk);
        });
        JsonObject document = new JsonObject();
        document.add("keys", keys);
        return GSON.toJson(document);
    }

    /** An ID token from the discovered provider, signed with these keys — no expiry when expiresAt is null. */
    private String idToken(KeyPair keys, String kid, Long expiresAt) throws GeneralSecurityException {
        JsonObject header = new JsonObject();
        header.addProperty("alg", "RS256");
        header.addProperty("kid", kid);
        JsonObject payload = new JsonObject();
        payload.addProperty("iss", baseUrl);
        payload.addProperty("aud", "client-id");
        payload.addProperty("sub", "user-123");
        payload.addProperty("nonce", NONCE);
        if (expiresAt != null) {
            payload.addProperty("exp", expiresAt);
        }
        String signingInput = base64Url(GSON.toJson(header).getBytes(StandardCharsets.UTF_8))
                + "." + base64Url(GSON.toJson(payload).getBytes(StandardCharsets.UTF_8));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());
        signer.update(signingInput.getBytes(StandardCharsets.US_ASCII));
        return signingInput + "." + base64Url(signer.sign());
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
}
