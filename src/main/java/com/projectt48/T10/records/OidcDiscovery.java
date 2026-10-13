package com.projectt48.T10.records;

import java.io.Serializable;
import java.util.List;

/**
 * What a provider's discovery document says beyond its endpoints: how it wants the client secret,
 * how it signs ID tokens, and where it ends its own session.
 *
 * @param tokenEndpointAuthMethod {@link #CLIENT_SECRET_BASIC} or {@link #CLIENT_SECRET_POST}
 * @param idTokenSigningAlgorithms the algorithms it signs ID tokens with, as it names them
 * @param endSessionEndpoint where a sign-out at the provider goes, or null when it publishes none
 */
public record OidcDiscovery(String tokenEndpointAuthMethod, List<String> idTokenSigningAlgorithms,
                            String endSessionEndpoint) implements Serializable {

    /** The secret in an Authorization header — what a provider that says nothing expects. */
    public static final String CLIENT_SECRET_BASIC = "client_secret_basic";

    /** The secret in the request body. */
    public static final String CLIENT_SECRET_POST = "client_secret_post";

    /** What OIDC requires every provider to sign with. */
    public static final List<String> DEFAULT_ALGORITHMS = List.of("RS256");

    /**
     * What a provider registered before T10 read these fields is used with until it is discovered
     * again: the secret in the body, as T10 always sent it, and RS256.
     */
    public static final OidcDiscovery LEGACY = new OidcDiscovery(CLIENT_SECRET_POST, DEFAULT_ALGORITHMS, null);

    public OidcDiscovery {
        if (!CLIENT_SECRET_POST.equals(tokenEndpointAuthMethod)) {
            tokenEndpointAuthMethod = CLIENT_SECRET_BASIC;
        }
        idTokenSigningAlgorithms = (idTokenSigningAlgorithms == null || idTokenSigningAlgorithms.isEmpty())
                ? DEFAULT_ALGORITHMS : List.copyOf(idTokenSigningAlgorithms);
        endSessionEndpoint = (endSessionEndpoint == null || endSessionEndpoint.isBlank()) ? null : endSessionEndpoint;
    }

    /** Whether the client secret goes in an Authorization header. */
    public boolean secretInHeader() {
        return CLIENT_SECRET_BASIC.equals(tokenEndpointAuthMethod);
    }
}
