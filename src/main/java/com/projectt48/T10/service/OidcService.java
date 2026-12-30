package com.projectt48.T10.service;

import com.projectt48.T10.enums.OidcPrompt;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.projectt48.T10.exceptions.OidcVerificationException;
import com.projectt48.T10.records.OidcDiscovery;
import com.projectt48.T10.records.OidcProviderConfig;
import com.projectt48.T10.records.OidcProviderRequest;
import com.projectt48.T10.security.ClientAddress;
import com.projectt48.globalEncryptCore.enumClass.enumJwsAlgorithm;
import com.projectt48.globalEncryptVector.api.certificate.joseException;
import com.projectt48.globalEncryptVector.api.certificate.jsonWebKeySet;
import com.projectt48.globalEncryptVector.api.certificate.jwtClaims;
import com.projectt48.globalEncryptVector.api.certificate.jwtVerifier;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side OIDC/OAuth2 identity federation (Authorization Code + PKCE), via
 * java.net.http.HttpClient. Every token check — signature, key choice, claims — is
 * globalEncrypt-vector's (jwtVerifier); this class only fetches what it needs and says what to
 * expect.
 */
public class OidcService {

    private static final Duration JWKS_CACHE_TTL = Duration.ofMinutes(10);
    /**
     * Shortest time between two JWKS fetches forced by a key id the cached set does not hold — see
     * verifyIdToken.
     */
    private static final Duration JWKS_FORCED_REFRESH_INTERVAL = Duration.ofMinutes(1);

    /** What T10 accepts an ID token signed with, among what the provider says it uses. */
    private static final Set<enumJwsAlgorithm> SUPPORTED_ALGORITHMS =
            EnumSet.of(enumJwsAlgorithm.RS256, enumJwsAlgorithm.PS256, enumJwsAlgorithm.ES256);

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

    private static String optString(JsonObject json, String key) {
        return (json.has(key) && !json.get(key).isJsonNull()) ? json.get(key).getAsString() : null;
    }

    private static List<String> optStrings(JsonObject json, String key) {
        if (!json.has(key) || !json.get(key).isJsonArray()) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (JsonElement element : json.getAsJsonArray(key)) {
            if (element.isJsonPrimitive()) {
                values.add(element.getAsString());
            }
        }
        return values;
    }

    private static String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    /**
     * Builds a full OidcProviderConfig by fetching {@code issuerUrl}'s
     * {@code /.well-known/openid-configuration} document — the generic connector this class exists
     * to support: a host supplies only the issuer, clientId/clientSecret and scopes;
     * authorization_endpoint/token_endpoint/jwks_uri are resolved automatically, never typed by
     * hand.
     *
     * @throws OidcVerificationException if the discovery document can't be fetched/parsed, is
     * missing a required endpoint, or its issuer doesn't match issuerUrl
     */
    public OidcProviderConfig discoverProvider(OidcProviderRequest request) {
        String providerId = request.providerId();
        String issuerUrl = request.issuerUrl();
        if (issuerUrl == null || issuerUrl.isBlank()) {
            throw new OidcVerificationException("[T10] issuerUrl is required for the OIDC discovery of provider " + providerId);
        }
        requireSecure(issuerUrl, "issuerUrl", providerId);
        String normalizedIssuer = issuerUrl.replaceAll("/+$", "");
        String discoveryUrl = normalizedIssuer + "/.well-known/openid-configuration";
        JsonObject document = fetchJson(get(discoveryUrl), "OIDC discovery (" + discoveryUrl + ")", providerId);

        String discoveredIssuer = optString(document, "issuer");
        String normalizedDiscoveredIssuer = discoveredIssuer == null ? null : discoveredIssuer.replaceAll("/+$", "");
        if (normalizedDiscoveredIssuer == null || !normalizedDiscoveredIssuer.equals(normalizedIssuer)) {
            throw new OidcVerificationException("[T10] The issuer of the discovery document (" + discoveredIssuer
                    + ") does not match the expected issuerUrl (" + normalizedIssuer + ") for provider " + providerId);
        }

        String authorizationEndpoint = optString(document, "authorization_endpoint");
        String tokenEndpoint = optString(document, "token_endpoint");
        String jwksUri = optString(document, "jwks_uri");
        if (authorizationEndpoint == null || tokenEndpoint == null || jwksUri == null) {
            throw new OidcVerificationException("[T10] OIDC discovery document incomplete (authorization_endpoint/token_endpoint/jwks_uri) for provider " + providerId);
        }
        requireSecure(authorizationEndpoint, "authorization_endpoint", providerId);
        requireSecure(tokenEndpoint, "token_endpoint", providerId);
        requireSecure(jwksUri, "jwks_uri", providerId);
        // Optional: not all providers expose one, and it's only a fallback for when the ID token
        // itself omits email/email_verified (see fetchUserInfoClaims + Oidc#handleOidcCallback).
        String userinfoEndpoint = optString(document, "userinfo_endpoint");
        if (userinfoEndpoint != null) {
            // The access token goes there.
            requireSecure(userinfoEndpoint, "userinfo_endpoint", providerId);
        }
        return new OidcProviderConfig(providerId, request.displayName(), request.clientId(), request.clientSecret(),
                authorizationEndpoint, tokenEndpoint, jwksUri, discoveredIssuer, request.scopes(), userinfoEndpoint,
                request.requireEmailVerified()).withPrompt(request.prompt()).withDiscovery(discoveryOf(document, providerId))
                .withLogoutAtProvider(request.logoutAtProvider());
    }

    /**
     * Refuses an address in clear: the client secret and the keys that sign the logins go through it. This
     * machine and a bare IP address are left alone — a provider on trial, or inside a closed network, which
     * no public certificate can name.
     */
    static void requireSecure(String url, String what, String providerId) {
        URI address;
        try {
            address = URI.create(url.trim());
        } catch (IllegalArgumentException unreadable) {
            throw new OidcVerificationException("[T10] " + what + " unreadable for provider " + providerId + ".");
        }
        String host = address.getHost();
        boolean secure = "https".equalsIgnoreCase(address.getScheme());
        boolean allowedInClear = "http".equalsIgnoreCase(address.getScheme()) && host != null
                && (host.equalsIgnoreCase("localhost") || ClientAddress.isLiteral(host));
        if (!secure && !allowedInClear) {
            throw new OidcVerificationException("[T10] " + what + " of provider " + providerId + " refused: https is "
                    + "required, except for localhost and a bare IP address (" + url + ").");
        }
    }

    /**
     * What a known provider's discovery document says today beyond its endpoints — for a provider
     * registered before T10 read it.
     *
     * @throws OidcVerificationException if the document can't be fetched or read
     */
    public OidcDiscovery rediscover(OidcProviderConfig config) {
        String discoveryUrl = config.issuer().replaceAll("/+$", "") + "/.well-known/openid-configuration";
        return discoveryOf(fetchJson(get(discoveryUrl), "OIDC discovery (" + discoveryUrl + ")", config.providerId()),
                config.providerId());
    }

    /**
     * The secret goes in a header unless the provider only takes it in the body; a provider that
     * says nothing takes it in a header (OIDC Discovery, token_endpoint_auth_methods_supported).
     *
     * @throws OidcVerificationException the provider takes neither way T10 knows
     */
    private static OidcDiscovery discoveryOf(JsonObject document, String providerId) {
        List<String> methods = optStrings(document, "token_endpoint_auth_methods_supported");
        String method;
        if (methods == null || methods.isEmpty() || methods.contains(OidcDiscovery.CLIENT_SECRET_BASIC)) {
            method = OidcDiscovery.CLIENT_SECRET_BASIC;
        } else if (methods.contains(OidcDiscovery.CLIENT_SECRET_POST)) {
            method = OidcDiscovery.CLIENT_SECRET_POST;
        } else {
            throw new OidcVerificationException("[T10] Provider " + providerId + " accepts its client secret only as "
                    + methods + ": T10 sends it as client_secret_basic or client_secret_post.");
        }
        return new OidcDiscovery(method, optStrings(document, "id_token_signing_alg_values_supported"),
                endSessionEndpoint(document, providerId));
    }

    /** Where the provider's own session is ended — ignored in clear: the browser leaves with who signed out. */
    private static String endSessionEndpoint(JsonObject document, String providerId) {
        String endpoint = optString(document, "end_session_endpoint");
        if (endpoint == null) {
            return null;
        }
        try {
            requireSecure(endpoint, "end_session_endpoint", providerId);
            return endpoint;
        } catch (OidcVerificationException inClear) {
            LogAPI.warnFor("T10", "OidcService", inClear.getMessage() + " Signing out of T10 leaves the provider's session open.");
            return null;
        }
    }

    public AuthorizationRequest buildAuthorizationUrl(OidcProviderConfig config, String redirectUri) {
        return buildAuthorizationUrl(config, redirectUri, config.prompt());
    }

    /**
     * Same, asking the provider {@code prompt} this once whatever its settings say — « Autre
     * compte » asks it to offer the choice of account.
     */
    public AuthorizationRequest buildAuthorizationUrl(OidcProviderConfig config, String redirectUri, OidcPrompt prompt) {
        String state = randomUrlSafeToken();
        String nonce = randomUrlSafeToken();
        String codeVerifier = randomUrlSafeToken();
        String codeChallenge = sha256Base64Url(codeVerifier);

        // Some already carry parameters of their own (Azure AD B2C).
        String url = config.authorizationEndpoint()
                + (config.authorizationEndpoint().indexOf('?') < 0 ? "?" : "&") + "response_type=code"
                + "&client_id=" + urlEncode(config.clientId())
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&scope=" + urlEncode(String.join(" ", config.scopes()))
                + "&state=" + urlEncode(state)
                + "&nonce=" + urlEncode(nonce)
                + "&code_challenge=" + urlEncode(codeChallenge)
                + "&code_challenge_method=S256";
        // Only when asked: without it, a provider still holding its own session sends the same
        // account straight back, as single sign-on intends (OidcPrompt).
        String promptParameter = (prompt == null ? OidcPrompt.DEFAULT : prompt).getParameter();
        if (promptParameter != null) {
            url += "&prompt=" + urlEncode(promptParameter);
        }

        return new AuthorizationRequest(url, state, nonce, codeVerifier, redirectUri);
    }

    /**
     * Where the browser goes to end the provider's own session (OIDC RP-Initiated Logout), or null
     * when this provider is not set to or publishes no such address.
     *
     * @param idToken the ID token of the sign-in being ended, sent as a hint when known
     */
    public String buildEndSessionUrl(OidcProviderConfig config, String idToken, String postLogoutRedirectUri) {
        String endpoint = config.effectiveDiscovery().endSessionEndpoint();
        if (!config.logoutAtProvider() || endpoint == null) {
            return null;
        }
        StringBuilder url = new StringBuilder(endpoint).append(endpoint.contains("?") ? '&' : '?')
                .append("client_id=").append(urlEncode(config.clientId()))
                .append("&post_logout_redirect_uri=").append(urlEncode(postLogoutRedirectUri));
        if (idToken != null) {
            url.append("&id_token_hint=").append(urlEncode(idToken));
        }
        return url.toString();
    }

    /**
     * @throws OidcVerificationException if the exchange fails (network, non-200 response, missing
     * id_token)
     */
    public TokenResponse exchangeCodeForTokens(OidcProviderConfig config, String code, String redirectUri, String codeVerifier) {
        String form = "grant_type=authorization_code"
                + "&code=" + urlEncode(code)
                + "&redirect_uri=" + urlEncode(redirectUri)
                + "&code_verifier=" + urlEncode(codeVerifier);

        HttpRequest request = tokenRequest(config, form, Duration.ofSeconds(15));
        JsonObject json = fetchJson(request, "OIDC code exchange", config.providerId());
        String idToken = optString(json, "id_token");
        if (idToken == null) {
            throw new OidcVerificationException("[T10] Response of OIDC provider " + config.providerId() + " without id_token.");
        }
        return new TokenResponse(optString(json, "access_token"), idToken, optString(json, "refresh_token"));
    }

    /**
     * A POST of {@code form} to the provider's token endpoint, the client authenticated the way the
     * provider takes it — the code exchange and OidcConnectivityTester alike.
     */
    static HttpRequest tokenRequest(OidcProviderConfig config, String form, Duration timeout) {
        HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create(config.tokenEndpoint()))
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json");
        if (config.effectiveDiscovery().secretInHeader()) {
            // RFC 6749, 2.3.1: each part form-encoded before the pair is.
            String credentials = urlEncode(config.clientId()) + ":" + urlEncode(nullToEmpty(config.clientSecret()));
            request.header("Authorization", "Basic "
                    + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        } else {
            form += "&client_id=" + urlEncode(config.clientId())
                    + "&client_secret=" + urlEncode(nullToEmpty(config.clientSecret()));
        }
        return request.POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8)).build();
    }

    /**
     * Verifies the ID token — signature by one of the provider's keys, issuer, audience and
     * authorized party, expiry, not-before and issued-at within a minute's clock skew, nonce —
     * through globalEncrypt-vector, then returns all its claims (email, sub, name, etc.).
     *
     * @throws OidcVerificationException if any check fails
     */
    public Map<String, Object> verifyIdToken(OidcProviderConfig config, String idToken, String expectedNonce) {
        Set<enumJwsAlgorithm> algorithms = acceptedAlgorithms(config);
        try {
            return claimsOf(verifier(config, algorithms, getJwks(config, false)).verify(idToken, expectedNonce));
        } catch (joseException refused) {
            if (refused.reason() != joseException.reason.UNKNOWN_KEY) {
                throw refusedToken(config, refused);
            }
            // A key id the cached set does not hold is what a provider rotating its keys looks
            // like: the set is fetched again at once, rather than every login signed with the new
            // key being refused until the cache expires.
            try {
                return claimsOf(verifier(config, algorithms, getJwks(config, true)).verify(idToken, expectedNonce));
            } catch (joseException stillRefused) {
                throw refusedToken(config, stillRefused);
            }
        }
    }

    private static jwtVerifier verifier(OidcProviderConfig config, Set<enumJwsAlgorithm> algorithms, jsonWebKeySet keys) {
        enumJwsAlgorithm[] others = algorithms.stream().skip(1).toArray(enumJwsAlgorithm[]::new);
        return jwtVerifier.builder(keys)
                .algorithms(algorithms.iterator().next(), others)
                .issuer(config.issuer())
                .idToken(config.clientId())
                .build();
    }

    /**
     * What the provider says it signs with and T10 can check; RS256, which OIDC requires of every
     * provider, when that leaves nothing.
     */
    static Set<enumJwsAlgorithm> acceptedAlgorithms(OidcProviderConfig config) {
        Set<enumJwsAlgorithm> accepted = EnumSet.noneOf(enumJwsAlgorithm.class);
        for (String name : config.effectiveDiscovery().idTokenSigningAlgorithms()) {
            try {
                enumJwsAlgorithm algorithm = enumJwsAlgorithm.fromJoseName(name);
                if (SUPPORTED_ALGORITHMS.contains(algorithm)) {
                    accepted.add(algorithm);
                }
            } catch (IllegalArgumentException unknown) {
                // An algorithm vector does not know (HS256, none…) is never accepted.
            }
        }
        return accepted.isEmpty() ? EnumSet.of(enumJwsAlgorithm.RS256) : accepted;
    }

    private static OidcVerificationException refusedToken(OidcProviderConfig config, joseException refused) {
        return new OidcVerificationException("[T10] ID token of provider " + config.providerId() + " refused ("
                + refused.reason() + "): " + refused.getMessage(), refused);
    }

    /**
     * The claims as the rest of T10 reads them: text, booleans and numbers as such, anything
     * nested as its JSON.
     */
    private Map<String, Object> claimsOf(jwtClaims claims) {
        Map<String, Object> flat = new HashMap<>();
        claims.asMap().forEach((name, value) -> {
            if (value == null) {
                return;
            }
            if (value instanceof String || value instanceof Boolean) {
                flat.put(name, value);
            } else if (value instanceof BigDecimal number) {
                flat.put(name, number.toPlainString());
            } else {
                flat.put(name, gson.toJson(value));
            }
        });
        return flat;
    }

    /**
     * Fallback for providers that don't put email/email_verified in the ID token itself (common for
     * Keycloak-style providers unless explicitly configured otherwise) — fetches the standard OIDC
     * UserInfo endpoint with the access token and returns its claims.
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
        JsonObject document = fetchJson(request, "OIDC UserInfo call", config.providerId());

        String sub = optString(document, "sub");
        if (sub == null || !sub.equals(expectedSub)) {
            throw new OidcVerificationException("[T10] The \"sub\" of the UserInfo response (" + sub
                    + ") does not match the ID token's (" + expectedSub + ") for provider " + config.providerId());
        }

        Map<String, Object> claims = new HashMap<>();
        for (String key : document.keySet()) {
            JsonElement value = document.get(key);
            // JsonNull isn't a JsonPrimitive
            if (value.isJsonNull()) {
                continue;
            }
            claims.put(key, value.isJsonPrimitive() ? value.getAsString() : value.toString());
        }
        return claims;
    }

    /**
     * The provider's key set — from the cache while it is fresh.
     *
     * @param unknownKeyId asked because a token names a key id the cached set lacks: the cache then
     * only stands if it was fetched less than jwksForcedRefreshInterval ago
     */
    private jsonWebKeySet getJwks(OidcProviderConfig config, boolean unknownKeyId) {
        CachedJwks cached = jwksCache.get(config.jwksUri());
        if (cached != null) {
            boolean usable = unknownKeyId
                    ? Instant.now().isBefore(cached.fetchedAt().plus(jwksForcedRefreshInterval))
                    : cached.isFresh();
            if (usable) {
                return cached.keys();
            }
        }
        String body = send(get(config.jwksUri()), "JWKS retrieval", config.providerId());
        jsonWebKeySet keys;
        try {
            keys = jsonWebKeySet.parse(body);
        } catch (joseException unreadable) {
            throw new OidcVerificationException("[T10] JWKS of provider " + config.providerId() + " refused ("
                    + unreadable.reason() + "): " + unreadable.getMessage(), unreadable);
        }
        jwksCache.put(config.jwksUri(), new CachedJwks(keys, Instant.now()));
        return keys;
    }

    private static HttpRequest get(String url) {
        return HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();
    }

    /** The answer to {@code request}, read as a JSON object. */
    private JsonObject fetchJson(HttpRequest request, String action, String providerId) {
        String body = send(request, action, providerId);
        try {
            JsonObject json = gson.fromJson(body, JsonObject.class);
            if (json == null) {
                throw new OidcVerificationException("[T10] " + action + " answered nothing for provider " + providerId);
            }
            return json;
        } catch (RuntimeException e) {
            if (e instanceof OidcVerificationException refused) {
                throw refused;
            }
            throw new OidcVerificationException("[T10] " + action + " answered something unreadable for provider "
                    + providerId, e);
        }
    }

    /**
     * The body of a 200 answer to {@code request}.
     *
     * @throws OidcVerificationException network failure, interruption, or any other status
     */
    private String send(HttpRequest request, String action, String providerId) {
        HttpResponse<String> response;
        try {
            response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new OidcVerificationException("[T10] Network failure during the " + action + " for provider " + providerId, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OidcVerificationException("[T10] " + action + " interrupted for provider " + providerId, e);
        }
        if (response.statusCode() != 200) {
            LogAPI.warnFor("T10", "OidcService", "[T10] " + action + " refused by " + providerId
                    + " (HTTP " + response.statusCode() + "): " + response.body());
            throw new OidcVerificationException("[T10] " + action + " refused (HTTP " + response.statusCode()
                    + ") by provider " + providerId);
        }
        return response.body();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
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
            throw new IllegalStateException("[T10] SHA-256 unavailable", e);
        }
    }

    private record CachedJwks(jsonWebKeySet keys, Instant fetchedAt) {
        boolean isFresh() {
            return Instant.now().isBefore(fetchedAt.plus(JWKS_CACHE_TTL));
        }
    }

    /**
     * Redirect URL for the provider, plus state/nonce/codeVerifier/redirectUri to keep in session
     * (same idea as SecurityContext#setAwaiting2Fa) until exchangeCodeForTokens()/ verifyIdToken()
     * for this same attempt.
     */
    public record AuthorizationRequest(String url, String state, String nonce, String codeVerifier, String redirectUri)
            implements java.io.Serializable {
    }

    public record TokenResponse(String accessToken, String idToken, String refreshToken) {
    }
}
