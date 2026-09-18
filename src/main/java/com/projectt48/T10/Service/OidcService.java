package com.projectt48.T10.Service;

import com.projectt48.T10.enums.OidcPrompt;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.projectt48.T10.interfaces.OidcVerificationException;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.logFacility.LogAPI;
import org.jspecify.annotations.NonNull;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side OIDC/OAuth2 identity federation (Authorization Code + PKCE), via
 * java.net.http.HttpClient — no extra third-party dependency. Mirrors WebAuthnService's split
 * into a "build" step (prepares the redirect to the provider, kept in session) and a
 * "callback" step (exchanges the code, verifies the ID token).
 * <p>
 * ID token signature verification is RS256-only (see verifyIdToken) — the default for nearly
 * all mainstream OIDC providers (Google, Microsoft, Okta, Auth0...). A provider signing with
 * ES256/EdDSA is explicitly rejected rather than silently mis-verified: an accepted v1
 * limitation, not a security shortcut.
 */
public class OidcService {

    private static final Duration JWKS_CACHE_TTL = Duration.ofMinutes(10);
    /**
     * Shortest time between two JWKS fetches forced by a key id the cached set does not hold — see
     * resolveSigningKey.
     */
    private static final Duration JWKS_FORCED_REFRESH_INTERVAL = Duration.ofMinutes(1);

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();
    private final Gson gson = new Gson();
    private final Map<String, CachedJwks> jwksCache = new ConcurrentHashMap<>();
    private final SecureRandom secureRandom = new SecureRandom();
    private final Duration jwksForcedRefreshInterval;

    public OidcService() {
        this(JWKS_FORCED_REFRESH_INTERVAL);
    }

    /** With another interval between forced JWKS fetches — for a test that cannot wait a minute. */
    OidcService(Duration jwksForcedRefreshInterval) {
        this.jwksForcedRefreshInterval = jwksForcedRefreshInterval;
    }

    private static @NonNull JsonObject getChosen(OidcProviderConfig config, String kid, JsonArray keys) {
        JsonObject matched = null;
        JsonObject fallbackSingleRsaKey = null;
        int rsaKeyCount = 0;

        for (JsonElement element : keys) {
            JsonObject jwk = element.getAsJsonObject();
            String kty = jwk.has("kty") ? jwk.get("kty").getAsString() : null;
            if (!"RSA".equals(kty)) {
                continue;
            }
            rsaKeyCount++;
            fallbackSingleRsaKey = jwk;
            String jwkKid = jwk.has("kid") ? jwk.get("kid").getAsString() : null;
            if (kid != null && kid.equals(jwkKid)) {
                matched = jwk;
                break;
            }
        }

        JsonObject chosen = matched != null ? matched : (rsaKeyCount == 1 ? fallbackSingleRsaKey : null);
        if (chosen == null) {
            throw new OidcVerificationException("[T10] Aucune clé de signature JWKS correspondante (kid=" + kid
                    + ") pour le fournisseur " + config.providerId());
        }
        return chosen;
    }

    private static String optString(JsonObject json, String key) {
        return (json.has(key) && !json.get(key).isJsonNull()) ? json.get(key).getAsString() : null;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * Builds a full OidcProviderConfig by fetching {@code issuerUrl}'s
     * {@code /.well-known/openid-configuration} document — the generic connector this class
     * exists to support: a host supplies only the issuer, clientId/clientSecret and scopes;
     * authorization_endpoint/token_endpoint/jwks_uri are resolved automatically, never typed by
     * hand. Per the OIDC Discovery spec, the document's own "issuer" field MUST equal
     * issuerUrl exactly — a mismatch means either a misconfigured provider or the discovery
     * document was served from the wrong place, and is rejected rather than trusted.
     *
     * @throws OidcVerificationException if the discovery document can't be fetched/parsed, is
     *                                   missing a required endpoint, or its issuer doesn't match issuerUrl
     */
    public OidcProviderConfig discoverProvider(String providerId, String displayName, String issuerUrl,
                                               String clientId, String clientSecret, List<String> scopes,
                                               boolean requireEmailVerified) {
        return discoverProvider(providerId, displayName, issuerUrl, clientId, clientSecret, scopes,
                requireEmailVerified, OidcPrompt.DEFAULT);
    }

    /** Same as the overload without prompt, with what the provider is asked at each sign-in (OidcPrompt). */
    public OidcProviderConfig discoverProvider(String providerId, String displayName, String issuerUrl,
                                               String clientId, String clientSecret, List<String> scopes,
                                               boolean requireEmailVerified, OidcPrompt prompt) {
        if (issuerUrl == null || issuerUrl.isBlank()) {
            throw new OidcVerificationException("[T10] issuerUrl est obligatoire pour la découverte OIDC du fournisseur " + providerId);
        }
        String normalizedIssuer = issuerUrl.replaceAll("/+$", "");
        String discoveryUrl = normalizedIssuer + "/.well-known/openid-configuration";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(discoveryUrl))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new OidcVerificationException("[T10] Échec réseau lors de la découverte OIDC (" + discoveryUrl + ") pour le fournisseur " + providerId, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OidcVerificationException("[T10] Découverte OIDC interrompue pour le fournisseur " + providerId, e);
        }

        if (response.statusCode() != 200) {
            throw new OidcVerificationException("[T10] Document de découverte OIDC refusé (HTTP " + response.statusCode()
                    + ") pour le fournisseur " + providerId + " à " + discoveryUrl);
        }

        JsonObject document;
        try {
            document = gson.fromJson(response.body(), JsonObject.class);
        } catch (RuntimeException e) {
            throw new OidcVerificationException("[T10] Document de découverte OIDC illisible pour le fournisseur " + providerId, e);
        }

        String discoveredIssuer = optString(document, "issuer");
        String normalizedDiscoveredIssuer = discoveredIssuer == null ? null : discoveredIssuer.replaceAll("/+$", "");
        if (normalizedDiscoveredIssuer == null || !normalizedDiscoveredIssuer.equals(normalizedIssuer)) {
            throw new OidcVerificationException("[T10] L'émetteur du document de découverte (" + discoveredIssuer
                    + ") ne correspond pas à l'issuerUrl attendu (" + normalizedIssuer + ") pour le fournisseur " + providerId);
        }

        String authorizationEndpoint = optString(document, "authorization_endpoint");
        String tokenEndpoint = optString(document, "token_endpoint");
        String jwksUri = optString(document, "jwks_uri");
        if (authorizationEndpoint == null || tokenEndpoint == null || jwksUri == null) {
            throw new OidcVerificationException("[T10] Document de découverte OIDC incomplet (authorization_endpoint/token_endpoint/jwks_uri) pour le fournisseur " + providerId);
        }
        // Optional: not all providers expose one, and it's only a fallback for when the ID token
        // itself omits email/email_verified (see fetchUserInfoClaims + Oidc#handleOidcCallback).
        String userinfoEndpoint = optString(document, "userinfo_endpoint");

        return new OidcProviderConfig(providerId, displayName, clientId, clientSecret,
                authorizationEndpoint, tokenEndpoint, jwksUri, discoveredIssuer, scopes, userinfoEndpoint, requireEmailVerified,
                prompt);
    }

    public AuthorizationRequest buildAuthorizationUrl(OidcProviderConfig config, String redirectUri) {
        String state = randomUrlSafeToken();
        String nonce = randomUrlSafeToken();
        String codeVerifier = randomUrlSafeToken();
        String codeChallenge = sha256Base64Url(codeVerifier);

        String url = config.authorizationEndpoint()
                + "?response_type=code"
                + "&client_id=" + urlEncode(config.clientId())
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&scope=" + urlEncode(String.join(" ", config.scopes()))
                + "&state=" + urlEncode(state)
                + "&nonce=" + urlEncode(nonce)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";
        // Only when the provider's settings ask for it: without it, a provider still holding its own
        // session sends the same account straight back, as single sign-on intends (OidcPrompt).
        String prompt = config.prompt().getParameter();
        if (prompt != null) {
            url += "&prompt=" + urlEncode(prompt);
        }

        return new AuthorizationRequest(url, state, nonce, codeVerifier, redirectUri);
    }

    /**
     * @throws OidcVerificationException if the exchange fails (network, non-200 response,
     *                                   missing id_token) — not categorized further since Oidc#handleOidcCallback converts this to
     *                                   AuthResult.InvalidCredentials anyway.
     */
    public TokenResponse exchangeCodeForTokens(OidcProviderConfig config, String code, String redirectUri, String codeVerifier) {
        String form = "grant_type=authorization_code"
                + "&code=" + urlEncode(code)
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&client_id=" + urlEncode(config.clientId())
                + "&client_secret=" + urlEncode(config.clientSecret())
                + "&code_verifier=" + urlEncode(codeVerifier);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.tokenEndpoint()))
                .timeout(Duration.ofSeconds(15))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new OidcVerificationException("[T10] Échec réseau lors de l'échange de code OIDC pour le fournisseur " + config.providerId(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OidcVerificationException("[T10] Échange de code OIDC interrompu pour le fournisseur " + config.providerId(), e);
        }

        if (response.statusCode() != 200) {
            LogAPI.warn("OidcService", "[T10] Échange de code OIDC refusé par " + config.providerId()
                    + " (HTTP " + response.statusCode() + ") : " + response.body());
            throw new OidcVerificationException("[T10] Échange de code OIDC refusé par le fournisseur " + config.providerId());
        }

        JsonObject json;
        try {
            json = gson.fromJson(response.body(), JsonObject.class);
        } catch (RuntimeException e) {
            throw new OidcVerificationException("[T10] Réponse de token OIDC illisible pour le fournisseur " + config.providerId(), e);
        }

        String idToken = optString(json, "id_token");
        if (idToken == null) {
            throw new OidcVerificationException("[T10] Réponse du fournisseur OIDC " + config.providerId() + " sans id_token.");
        }
        return new TokenResponse(optString(json, "access_token"), idToken, optString(json, "refresh_token"));
    }

    /**
     * Verifies signature (RS256 only, see class javadoc), issuer, audience, nonce and
     * expiration, then returns all claims (email, sub, name, etc. — caller picks what it needs).
     *
     * @throws OidcVerificationException if any check fails
     */
    public Map<String, Object> verifyIdToken(OidcProviderConfig config, String idToken, String expectedNonce) {
        String[] parts = idToken.split("\\.");
        if (parts.length != 3) {
            throw new OidcVerificationException("[T10] ID token OIDC malformé pour le fournisseur " + config.providerId());
        }

        JsonObject header = parseJsonSegment(parts[0], config, "en-tête");
        String alg = header.has("alg") ? header.get("alg").getAsString() : null;
        if (!"RS256".equals(alg)) {
            throw new OidcVerificationException("[T10] Algorithme de signature ID token non supporté (" + alg
                    + ") — seul RS256 est implémenté, fournisseur " + config.providerId());
        }
        String kid = header.has("kid") ? header.get("kid").getAsString() : null;

        RSAPublicKey signingKey = resolveSigningKey(config, kid);
        verifySignature(signingKey, parts, config);

        JsonObject payload = parseJsonSegment(parts[1], config, "charge utile");
        validateClaims(config, payload, expectedNonce);

        return flattenClaims(payload);
    }

    /**
     * Fallback for providers that don't put email/email_verified in the ID token itself (common
     * for Keycloak-style providers unless explicitly configured otherwise) — fetches the
     * standard OIDC UserInfo endpoint with the access token and returns its claims.
     * <p>
     * Verifies "sub" matches expectedSub before returning anything: an access token is opaque to
     * us, so this is the only way to confirm the UserInfo response actually describes the same
     * subject as the already-verified ID token, not a different one from a misrouted or reused
     * token.
     *
     * @throws OidcVerificationException if the endpoint call fails or its "sub" doesn't match
     */
    public Map<String, Object> fetchUserInfoClaims(OidcProviderConfig config, String accessToken, String expectedSub) {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.userinfoEndpoint()))
                .timeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new OidcVerificationException("[T10] Échec réseau lors de l'appel UserInfo OIDC pour le fournisseur " + config.providerId(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OidcVerificationException("[T10] Appel UserInfo OIDC interrompu pour le fournisseur " + config.providerId(), e);
        }

        if (response.statusCode() != 200) {
            throw new OidcVerificationException("[T10] Endpoint UserInfo OIDC refusé (HTTP " + response.statusCode()
                    + ") pour le fournisseur " + config.providerId());
        }

        JsonObject document;
        try {
            document = gson.fromJson(response.body(), JsonObject.class);
        } catch (RuntimeException e) {
            throw new OidcVerificationException("[T10] Réponse UserInfo OIDC illisible pour le fournisseur " + config.providerId(), e);
        }

        String sub = optString(document, "sub");
        if (sub == null || !sub.equals(expectedSub)) {
            throw new OidcVerificationException("[T10] Le \"sub\" de la réponse UserInfo (" + sub
                    + ") ne correspond pas à l'ID token (" + expectedSub + ") pour le fournisseur " + config.providerId());
        }

        return flattenClaims(document);
    }

    private void verifySignature(RSAPublicKey signingKey, String[] parts, OidcProviderConfig config) {
        byte[] signedContent = (parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII);
        byte[] signature;
        try {
            signature = Base64.getUrlDecoder().decode(parts[2]);
        } catch (IllegalArgumentException e) {
            throw new OidcVerificationException("[T10] Signature ID token illisible pour le fournisseur " + config.providerId(), e);
        }

        try {
            Signature verifier = Signature.getInstance("SHA256withRSA");
            verifier.initVerify(signingKey);
            verifier.update(signedContent);
            if (!verifier.verify(signature)) {
                throw new OidcVerificationException("[T10] Signature ID token OIDC invalide pour le fournisseur " + config.providerId());
            }
        } catch (GeneralSecurityException e) {
            throw new OidcVerificationException("[T10] Échec technique de vérification de signature ID token pour " + config.providerId(), e);
        }
    }

    private void validateClaims(OidcProviderConfig config, JsonObject payload, String expectedNonce) {
        String issuer = payload.has("iss") ? payload.get("iss").getAsString() : null;
        if (!config.issuer().equals(issuer)) {
            throw new OidcVerificationException("[T10] Émetteur ID token inattendu (" + issuer + ") pour le fournisseur " + config.providerId());
        }

        if (!audienceContains(payload, config.clientId())) {
            throw new OidcVerificationException("[T10] Audience ID token inattendue pour le fournisseur " + config.providerId());
        }

        String nonce = payload.has("nonce") ? payload.get("nonce").getAsString() : null;
        if (expectedNonce != null && !expectedNonce.equals(nonce)) {
            throw new OidcVerificationException("[T10] Nonce ID token invalide (rejeu possible ?) pour le fournisseur " + config.providerId());
        }

        // Required, as OIDC Core makes it: a token without an expiry never stops being valid, and was
        // accepted as such.
        if (!payload.has("exp")) {
            throw new OidcVerificationException("[T10] ID token OIDC sans date d'expiration (exp) pour le fournisseur " + config.providerId());
        }
        long exp;
        try {
            exp = payload.get("exp").getAsLong();
        } catch (RuntimeException unreadable) {
            throw new OidcVerificationException("[T10] Date d'expiration (exp) illisible dans l'ID token du fournisseur " + config.providerId(), unreadable);
        }
        if (Instant.now().getEpochSecond() > exp) {
            throw new OidcVerificationException("[T10] ID token OIDC expiré pour le fournisseur " + config.providerId());
        }
    }

    private boolean audienceContains(JsonObject payload, String clientId) {
        if (!payload.has("aud")) {
            return false;
        }
        JsonElement audEl = payload.get("aud");
        if (audEl.isJsonArray()) {
            for (JsonElement entry : audEl.getAsJsonArray()) {
                if (clientId.equals(entry.getAsString())) {
                    return true;
                }
            }
            return false;
        }
        return audEl.isJsonPrimitive() && clientId.equals(audEl.getAsString());
    }

    private Map<String, Object> flattenClaims(JsonObject payload) {
        Map<String, Object> claims = new HashMap<>();
        for (String key : payload.keySet()) {
            JsonElement value = payload.get(key);
            // JsonNull isn't a JsonPrimitive — value.toString() on it yields the 4-char string
            // "null", not an absent/Java-null entry, which previously let a literal "null" claim
            // (e.g. a provider sending "email": null instead of omitting the field) pass the
            // callers' blank/null checks as if it were real data.
            if (value.isJsonNull()) {
                continue;
            }
            claims.put(key, value.isJsonPrimitive() ? value.getAsString() : value.toString());
        }
        return claims;
    }

    private JsonObject parseJsonSegment(String base64UrlSegment, OidcProviderConfig config, String segmentLabel) {
        try {
            byte[] decoded = Base64.getUrlDecoder().decode(base64UrlSegment);
            return gson.fromJson(new String(decoded, StandardCharsets.UTF_8), JsonObject.class);
        } catch (RuntimeException e) {
            throw new OidcVerificationException("[T10] " + segmentLabel + " de l'ID token illisible pour le fournisseur " + config.providerId(), e);
        }
    }

    private RSAPublicKey resolveSigningKey(OidcProviderConfig config, String kid) {
        JsonArray keys = getJwks(config, false);
        // A key id the cached set does not hold is what a provider rotating its keys looks like: the set
        // is fetched again at once, rather than every login signed with the new key being refused until
        // the cache expires — up to ten minutes. At most once per jwksForcedRefreshInterval, so tokens
        // naming unknown key ids cannot turn each login into a request to the provider.
        if (kid != null && !containsKeyId(keys, kid)) {
            keys = getJwks(config, true);
        }

        JsonObject chosen = getChosen(config, kid, keys);

        try {
            BigInteger modulus = new BigInteger(1, Base64.getUrlDecoder().decode(chosen.get("n").getAsString()));
            BigInteger exponent = new BigInteger(1, Base64.getUrlDecoder().decode(chosen.get("e").getAsString()));
            KeyFactory keyFactory = KeyFactory.getInstance("RSA");
            return (RSAPublicKey) keyFactory.generatePublic(new RSAPublicKeySpec(modulus, exponent));
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new OidcVerificationException("[T10] Clé de signature JWKS invalide pour le fournisseur " + config.providerId(), e);
        }
    }

    private static boolean containsKeyId(JsonArray keys, String kid) {
        for (JsonElement element : keys) {
            if (element.isJsonObject() && kid.equals(optString(element.getAsJsonObject(), "kid"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The provider's key set — from the cache while it is fresh.
     *
     * @param unknownKeyId asked because a token names a key id the cached set lacks: the cache then only
     *                     stands if it was fetched less than jwksForcedRefreshInterval ago
     */
    private JsonArray getJwks(OidcProviderConfig config, boolean unknownKeyId) {
        CachedJwks cached = jwksCache.get(config.jwksUri());
        if (cached != null) {
            boolean usable = unknownKeyId
                    ? Instant.now().isBefore(cached.fetchedAt().plus(jwksForcedRefreshInterval))
                    : cached.isFresh();
            if (usable) {
                return cached.keys();
            }
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(config.jwksUri()))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new OidcVerificationException("[T10] Récupération JWKS refusée par le fournisseur " + config.providerId() + " (HTTP " + response.statusCode() + ")");
            }
            JsonObject json = gson.fromJson(response.body(), JsonObject.class);
            JsonArray keys = json.getAsJsonArray("keys");
            jwksCache.put(config.jwksUri(), new CachedJwks(keys, Instant.now()));
            return keys;
        } catch (IOException e) {
            throw new OidcVerificationException("[T10] Échec réseau lors de la récupération JWKS pour le fournisseur " + config.providerId(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OidcVerificationException("[T10] Récupération JWKS interrompue pour le fournisseur " + config.providerId(), e);
        }
    }

    private String randomUrlSafeToken() {
        byte[] bytes = new byte[32];
        secureRandom.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String sha256Base64Url(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("[T10] SHA-256 indisponible", e);
        }
    }

    private record CachedJwks(JsonArray keys, Instant fetchedAt) {
        boolean isFresh() {
            return Instant.now().isBefore(fetchedAt.plus(JWKS_CACHE_TTL));
        }
    }

    /**
     * Redirect URL for the provider, plus state/nonce/codeVerifier/redirectUri to keep in
     * session (same idea as SecurityContext#setAwaiting2Fa) until exchangeCodeForTokens()/
     * verifyIdToken() for this same attempt. redirectUri must be resent identically to
     * exchangeCodeForTokens (OAuth2 requirement), hence kept here rather than only in the URL.
     */
    public record AuthorizationRequest(String url, String state, String nonce, String codeVerifier, String redirectUri)
            implements java.io.Serializable {
    }

    public record TokenResponse(String accessToken, String idToken, String refreshToken) {
    }
}
