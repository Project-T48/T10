package com.projectt48.T10.records;

import com.projectt48.T10.enums.OidcPrompt;

import java.io.Serializable;
import java.util.List;

/**
 * Static OIDC/OAuth2 identity provider config for a realm, supplied by the host at startup
 * (AppContext#registerOidcProvider), never modified at runtime.
 */
public record OidcProviderConfig(
        String providerId,
        String displayName,
        String clientId,
        String clientSecret,
        String authorizationEndpoint,
        String tokenEndpoint,
        String jwksUri,
        String issuer,
        List<String> scopes,
        String userinfoEndpoint,
        boolean requireEmailVerified,
        OidcPrompt prompt,
        List<String> emailClaims,
        List<String> emailVerifiedClaims,
        List<String> usernameClaims,
        OidcDiscovery discovery,
        boolean logoutAtProvider
) implements Serializable {
    /** Without its secrets: what is logged is read by others. */
    @Override
    public String toString() {
        return "OidcProviderConfig[providerId=" + providerId + ", displayName=" + displayName + ", clientId=" + clientId + ", clientSecret=" + (clientSecret == null ? "null" : "******") + ", issuer=" + issuer + ", scopes=" + scopes + "]";
    }

    /** What OIDC says an address is called. */
    public static final List<String> DEFAULT_EMAIL_CLAIMS = List.of("email");

    /** Same, for whether that address was verified. */
    public static final List<String> DEFAULT_EMAIL_VERIFIED_CLAIMS = List.of("email_verified");

    /** Same, for the name to derive an identifier from. */
    public static final List<String> DEFAULT_USERNAME_CLAIMS = List.of("preferred_username");

    /** Without a prompt: the provider's own session decides (OidcPrompt#DEFAULT). */
    public OidcProviderConfig(String providerId, String displayName, String clientId, String clientSecret,
                              String authorizationEndpoint, String tokenEndpoint, String jwksUri, String issuer,
                              List<String> scopes, String userinfoEndpoint, boolean requireEmailVerified) {
        this(providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, jwksUri,
                issuer, scopes, userinfoEndpoint, requireEmailVerified, OidcPrompt.DEFAULT);
    }

    /** With a prompt, and the standard claim names. */
    public OidcProviderConfig(String providerId, String displayName, String clientId, String clientSecret,
                              String authorizationEndpoint, String tokenEndpoint, String jwksUri, String issuer,
                              List<String> scopes, String userinfoEndpoint, boolean requireEmailVerified,
                              OidcPrompt prompt) {
        this(providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, jwksUri,
                issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt, null, null, null);
    }

    /** With claim names, nothing discovered beyond the endpoints, no sign-out at the provider. */
    public OidcProviderConfig(String providerId, String displayName, String clientId, String clientSecret,
                              String authorizationEndpoint, String tokenEndpoint, String jwksUri, String issuer,
                              List<String> scopes, String userinfoEndpoint, boolean requireEmailVerified,
                              OidcPrompt prompt, List<String> emailClaims, List<String> emailVerifiedClaims,
                              List<String> usernameClaims) {
        this(providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, jwksUri,
                issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt, emailClaims, emailVerifiedClaims,
                usernameClaims, null, false);
    }

    /**
     * Returns a NEW config reading the address, its verified flag and the name under other claim
     * names — other fields unchanged.
     */
    public OidcProviderConfig withClaimNames(List<String> emailClaims, List<String> emailVerifiedClaims,
                                             List<String> usernameClaims) {
        return new OidcProviderConfig(providerId, displayName, clientId, clientSecret, authorizationEndpoint,
                tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt,
                emailClaims, emailVerifiedClaims, usernameClaims, discovery, logoutAtProvider);
    }

    /** Returns a NEW config with what discovery said beyond the endpoints — other fields unchanged. */
    public OidcProviderConfig withDiscovery(OidcDiscovery discovery) {
        return new OidcProviderConfig(providerId, displayName, clientId, clientSecret, authorizationEndpoint,
                tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt,
                emailClaims, emailVerifiedClaims, usernameClaims, discovery, logoutAtProvider);
    }

    /**
     * Returns a NEW config that also ends the provider's own session when T10 signs out — only
     * once T10's address after sign-out is declared at the provider, which otherwise shows an
     * error page.
     */
    public OidcProviderConfig withLogoutAtProvider(boolean logoutAtProvider) {
        return new OidcProviderConfig(providerId, displayName, clientId, clientSecret, authorizationEndpoint,
                tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt,
                emailClaims, emailVerifiedClaims, usernameClaims, discovery, logoutAtProvider);
    }

    /** Returns a NEW config without its client secret: what api.Oidc hands over. */
    public OidcProviderConfig withoutSecret() {
        return new OidcProviderConfig(providerId, displayName, clientId, null, authorizationEndpoint,
                tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt,
                emailClaims, emailVerifiedClaims, usernameClaims, discovery, logoutAtProvider);
    }

    /** What discovery said, or what a provider not yet discovered again is used with. */
    public OidcDiscovery effectiveDiscovery() {
        return discovery != null ? discovery : OidcDiscovery.LEGACY;
    }

    public OidcProviderConfig {
        prompt = (prompt == null) ? OidcPrompt.DEFAULT : prompt;
        // Never empty: the reading code walks these lists and must always have a name to try.
        emailClaims = claimNames(emailClaims, DEFAULT_EMAIL_CLAIMS);
        emailVerifiedClaims = claimNames(emailVerifiedClaims, DEFAULT_EMAIL_VERIFIED_CLAIMS);
        usernameClaims = claimNames(usernameClaims, DEFAULT_USERNAME_CLAIMS);
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("providerId is required for an OidcProviderConfig.");
        }
        if (displayName == null || displayName.isBlank()) {
            displayName = providerId;
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("clientId is required for an OidcProviderConfig.");
        }
        if (authorizationEndpoint == null || tokenEndpoint == null || jwksUri == null || issuer == null) {
            throw new IllegalArgumentException("authorizationEndpoint, tokenEndpoint, jwksUri and issuer are required.");
        }
        scopes = (scopes == null || scopes.isEmpty()) ? List.of("openid", "email", "profile") : List.copyOf(scopes);
    }

    /** The first of {@code names} the claims carry, or null — see {@link #withClaimNames}. */
    public static Object firstPresent(java.util.Map<String, Object> claims, List<String> names) {
        if (claims == null || names == null) {
            return null;
        }
        for (String name : names) {
            Object value = claims.get(name);
            // A provider sending "email": null is saying it has none, not that the name is wrong:
            // keep looking rather than stop on a name that is present but empty.
            if (value != null && !String.valueOf(value).isBlank() && !"null".equals(String.valueOf(value))) {
                return value;
            }
        }
        return null;
    }

    private static List<String> claimNames(List<String> given, List<String> fallback) {
        if (given == null) {
            return fallback;
        }
        List<String> usable = given.stream().filter(name -> name != null && !name.isBlank()).distinct().toList();
        // Checked AFTER filtering, not before: a list of blanks is not a list of names, and letting
        // it through would leave the reading code with nothing to look for
        return usable.isEmpty() ? fallback : usable;
    }
}
