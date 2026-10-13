package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * Who a provider says signed in: the issuer and the subject it gives that person — what stays the
 * same when their address changes, unlike the address itself.
 *
 * @param providerId the provider of this realm it came through, kept for display only: the link
 * holds on the issuer, so a provider registered again under another id still finds it
 */
public record OidcIdentity(String issuer, String subject, String providerId) implements Serializable {

    public OidcIdentity {
        if (issuer == null || issuer.isBlank() || subject == null || subject.isBlank()) {
            throw new IllegalArgumentException("[T10] An OIDC identity needs its issuer and its subject.");
        }
    }
}
