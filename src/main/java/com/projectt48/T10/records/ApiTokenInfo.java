package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.util.Set;

/**
 * What is known about an issued API token — everything except the secret, which exists in readable
 * form only once, in the response to its own creation (see {@link ApiTokenIssued}).
 * <p>
 * {@code publicId} is the half of the token stored in the clear. It is safe to display and to log:
 * it identifies the token without being able to authenticate anything on its own, which is what
 * makes "this token was used at 03:12" a statement you can put in an audit trail.
 *
 * @param roles      the subset of the owner's roles this token may use — intersected with the
 *                   account's CURRENT roles at verification, so it can only ever shrink
 * @param expiresAt  epoch millis, or -1 for a token with no term
 * @param lastUsedAt epoch millis of the last successful verification, or -1 if never used
 * @param revokedAt  epoch millis of revocation, or -1 while the token is still live
 */
public record ApiTokenInfo(String publicId,
                           String idUser,
                           String realmId,
                           String label,
                           Set<Role> roles,
                           long createdAt,
                           long lastUsedAt,
                           long expiresAt,
                           long revokedAt) {

    public boolean isRevoked() {
        return revokedAt != -1;
    }

    public boolean hasExpiry() {
        return expiresAt != -1;
    }

    /**
     * Whether the token is past its term at the given instant. A token without a term never is.
     */
    public boolean isExpiredAt(long epochMillis) {
        return hasExpiry() && epochMillis >= expiresAt;
    }

    /**
     * Whether this token would still be accepted — not revoked, not expired. Says nothing about
     * the account behind it, which may itself be blocked or have lost the roles the token names.
     */
    public boolean isUsableAt(long epochMillis) {
        return !isRevoked() && !isExpiredAt(epochMillis);
    }

    public boolean wasNeverUsed() {
        return lastUsedAt == -1;
    }
}
