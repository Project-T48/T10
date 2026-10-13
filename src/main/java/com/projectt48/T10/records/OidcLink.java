package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * An account of a realm a provider's identity signs in to — see userOidcLink.
 *
 * @param lastUsedAt the last sign-in through it, null before the first
 */
public record OidcLink(String realmId, String idUser, OidcIdentity identity, long linkedAt, Long lastUsedAt)
        implements Serializable {
}
