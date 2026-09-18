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
        OidcPrompt prompt
) implements Serializable {

    /** Without a prompt: the provider's own session decides (OidcPrompt#DEFAULT). */
    public OidcProviderConfig(String providerId, String displayName, String clientId, String clientSecret,
                              String authorizationEndpoint, String tokenEndpoint, String jwksUri, String issuer,
                              List<String> scopes, String userinfoEndpoint, boolean requireEmailVerified) {
        this(providerId, displayName, clientId, clientSecret, authorizationEndpoint, tokenEndpoint, jwksUri,
                issuer, scopes, userinfoEndpoint, requireEmailVerified, OidcPrompt.DEFAULT);
    }

    public OidcProviderConfig {
        prompt = (prompt == null) ? OidcPrompt.DEFAULT : prompt;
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
}
