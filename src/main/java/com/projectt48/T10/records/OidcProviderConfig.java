package com.projectt48.T10.records;

import com.projectt48.T10.enums.OidcPrompt;

import java.io.Serializable;
import java.util.List;

/**
 * Static OIDC/OAuth2 identity provider config for a realm, supplied by the host at startup
 * (AppContext#registerOidcProvider), never modified at runtime. A realm may register several
 * providers (distinct providerId, e.g. "google", "microsoft") — providerId is the technical id
 * used in callback URLs, distinct from clientId (the provider-side OAuth2 id).
 * <p>
 * prompt is what the provider is asked at each sign-in (see OidcPrompt); null reads as DEFAULT.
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
        List<String> usernameClaims
) implements Serializable {

    /** What OIDC says an address is called. Tried first, and enough for a provider that follows it. */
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

    /**
     * Returns a NEW config reading the address, its verified flag and the name under other claim
     * names — other fields unchanged.
     * <p>
     * <b>Why this exists.</b> OIDC names an address {@code email}, but a provider is free to send it
     * as {@code upn}, {@code mail}, {@code unique_name} — and many do. T10 used to read the standard
     * names and nothing else, so a provider that named things its own way failed at the very last
     * step, with "identifiants incorrects" for a sign-in where everything had in fact worked.
     * <p>
     * Ordered, and tried in order: {@code withClaimNames(List.of("email", "upn", "mail"), …)} takes
     * the first one present. Null or empty keeps the standard name.
     */
    public OidcProviderConfig withClaimNames(List<String> emailClaims, List<String> emailVerifiedClaims,
                                             List<String> usernameClaims) {
        return new OidcProviderConfig(providerId, displayName, clientId, clientSecret, authorizationEndpoint,
                tokenEndpoint, jwksUri, issuer, scopes, userinfoEndpoint, requireEmailVerified, prompt,
                emailClaims, emailVerifiedClaims, usernameClaims);
    }

    public OidcProviderConfig {
        prompt = (prompt == null) ? OidcPrompt.DEFAULT : prompt;
        // Never empty: the reading code walks these lists and must always have a name to try. A
        // host that passes nothing gets the standard names, which is what a conforming provider
        // sends — the lists exist for the others.
        emailClaims = claimNames(emailClaims, DEFAULT_EMAIL_CLAIMS);
        emailVerifiedClaims = claimNames(emailVerifiedClaims, DEFAULT_EMAIL_VERIFIED_CLAIMS);
        usernameClaims = claimNames(usernameClaims, DEFAULT_USERNAME_CLAIMS);
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("providerId est obligatoire pour un OidcProviderConfig.");
        }
        if (displayName == null || displayName.isBlank()) {
            displayName = providerId;
        }
        if (clientId == null || clientId.isBlank()) {
            throw new IllegalArgumentException("clientId est obligatoire pour un OidcProviderConfig.");
        }
        if (authorizationEndpoint == null || tokenEndpoint == null || jwksUri == null || issuer == null) {
            throw new IllegalArgumentException("authorizationEndpoint, tokenEndpoint, jwksUri et issuer sont obligatoires.");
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
        // it through would leave the reading code with nothing to look for — every sign-in refused
        // for want of an address nobody ever asked for.
        return usable.isEmpty() ? fallback : usable;
    }
}
