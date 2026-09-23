package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * The account a validated request will create — the content of confAccountBlobVerif.blobAccount,
 * serialized as JSON via ModelUnify then sealed (see SecretCipher#seal) before it is stored.
 *
 * @param joinsExistingIdentity whether, when the request was filed, the address already belonged to
 * an identity on another realm
 */
public record PendingAccount(String realmId,
                             String email,
                             String username,
                             String passwordIdHash,
                             String twoFactorSecret,
                             String twoFactorSecretLevel,
                             String twoFactorSecretAlgo,
                             String role,
                             boolean joinsExistingIdentity) implements Serializable {
}
