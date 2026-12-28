package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * The account a validated request will create — the content of confAccountBlobVerif.blobAccount,
 * serialized as JSON via GlobalModel then sealed (see SecretCipher#seal) before it is stored.
 *
 * <p>Internal, and in this package for good: globalModel writes its class name in what T10 stores, and refuses a
 * document naming another.
 *
 * @param joinsExistingIdentity whether, when the request was filed, the address already belonged to
 * an identity on another realm
 * @param oidcIssuer with oidcSubject and oidcProviderId, the provider identity that filed it, linked
 * to the account once created (OidcIdentity) — null for any other registration, and in a document
 * sealed before 0.0.156
 * @param addressConfirmed whether a code sent to the address was typed back before this was settled: the
 * account is then created with its address confirmed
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
                             String oidcProviderId,
                             boolean addressConfirmed) implements Serializable {

    /** A registration no provider filed. */
    public PendingAccount(String realmId, String email, String username, String passwordIdHash,
                          String twoFactorSecret, String twoFactorSecretLevel, String twoFactorSecretAlgo,
                          String role, boolean joinsExistingIdentity) {
        this(realmId, email, username, passwordIdHash, twoFactorSecret, twoFactorSecretLevel, twoFactorSecretAlgo,
                role, joinsExistingIdentity, null, null, null, false);
    }

    /** The same, its address proven. */
    public PendingAccount withAddressConfirmed() {
        return new PendingAccount(realmId, email, username, passwordIdHash, twoFactorSecret, twoFactorSecretLevel,
                twoFactorSecretAlgo, role, joinsExistingIdentity, oidcIssuer, oidcSubject, oidcProviderId, true);
    }

    /** The provider identity that filed it, if one did. */
    public OidcIdentity oidcIdentity() {
        return (oidcIssuer == null || oidcSubject == null) ? null
                : new OidcIdentity(oidcIssuer, oidcSubject, oidcProviderId);
    }
}
