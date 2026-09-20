package com.projectt48.T10.records;

import java.io.Serializable;

/**
 * The account a validated request will create — the content of confAccountBlobVerif.blobAccount,
 * serialized as JSON via ModelUnify then sealed (see SecretCipher#seal) before it is stored.
 * <p>
 * <b>No password.</b> The password was hashed when the request was filed, with the realm's own
 * policy and through the same {@link com.projectt48.T10.policy.PasswordHasher} a real account goes
 * through: the vault holds the hash, and this record carries only the opaque {@code passwordIdHash}
 * that answers to it. A request that expires takes that vault entry with it (see
 * AccountRequestPurge), and nothing anywhere ever holds the password in a readable form — the same
 * rule as an account that exists.
 * <p>
 * {@code twoFactorSecret} follows the same discipline for the other direction: it must stay
 * readable (OTP codes are computed from it), so it is encrypted at request time through
 * {@link com.projectt48.T10.functions.GlobalEncryptCipher} — key in the vault, ciphertext here —
 * and moves into confUserRealm as it is, without ever being decrypted in between.
 * <p>
 * No idUser: which identity the account joins is resolved again at validation, from the e-mail.
 * One recorded at request time could name an identity deleted in the meantime.
 *
 * @param joinsExistingIdentity whether, when the request was filed, the address already belonged to
 *                              an identity on another realm — what makes the request the owner's to
 *                              approve. Informative (for screens and logs); validation re-derives it.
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
