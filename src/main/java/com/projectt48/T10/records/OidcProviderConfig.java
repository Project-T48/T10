package com.projectt48.T10.records;

import java.io.Serializable;
import java.util.List;

/**
 * Static OIDC/OAuth2 identity provider config for a realm, supplied by the host at startup
 * (AppContext#registerOidcProvider), never modified at runtime. A realm may register several
 * providers (distinct providerId, e.g. "google", "microsoft") — providerId is the technical id
 * used in callback URLs, distinct from clientId (the provider-side OAuth2 id).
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
        boolean requireEmailVerified
) implements Serializable {

    public OidcProviderConfig {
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
