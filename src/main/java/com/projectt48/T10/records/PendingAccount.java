package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * The account a validated request will create — the content of confAccountBlobVerif.blobAccount,
 * serialized as JSON via GlobalModel then sealed (see SecretCipher#seal) before it is stored.
 *
 * @param joinsExistingIdentity whether, when the request was filed, the address already belonged to
 * an identity on another realm
 * @param oidcIssuer with oidcSubject and oidcProviderId, the provider identity that filed it, linked
 * to the account once created (OidcIdentity) — null for any other registration, and in a document
 * sealed before 0.0.156
 */
public record PendingAccount(String realmId,
                             String email,
                             String username,
                             String passwordIdHash,
                             String twoFactorSecret,
                             String twoFactorSecretLevel,
                             String twoFactorSecretAlgo,
                             String role,
                             boolean joinsExistingIdentity,
                             String oidcIssuer,
                             String oidcSubject,
                             String oidcProviderId) implements Serializable {

    /** A registration no provider filed. */
    public PendingAccount(String realmId, String email, String username, String passwordIdHash,
                          String twoFactorSecret, String twoFactorSecretLevel, String twoFactorSecretAlgo,
                          String role, boolean joinsExistingIdentity) {
        this(realmId, email, username, passwordIdHash, twoFactorSecret, twoFactorSecretLevel, twoFactorSecretAlgo,
                role, joinsExistingIdentity, null, null, null);
    }

    /** The provider identity that filed it, if one did. */
    public OidcIdentity oidcIdentity() {
        return (oidcIssuer == null || oidcSubject == null) ? null
                : new OidcIdentity(oidcIssuer, oidcSubject, oidcProviderId);
    }
}
