package com.projectt48.T10.records;


import java.util.Set;

/**
 * What is known about an issued API token — everything except the secret, which exists in readable
 * form only once, in the response to its own creation (see {@link ApiTokenIssued}).
 *
 * @param permissions the subset of the owner's permissions this token may use (docs/PLAN-PERMISSIONS.md)
 * @param expiresAt epoch millis, or -1 for a token with no term
 * @param lastUsedAt epoch millis of the last successful verification, or -1 if never used
 * @param revokedAt epoch millis of revocation, or -1 while the token is still live
 */
public record ApiTokenInfo(String publicId,
                           String idUser,
                           String realmId,
                           String label,
                           Set<String> permissions,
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

    /** Whether the token is past its term at the given instant. */
    public boolean isExpiredAt(long epochMillis) {
        return hasExpiry() && epochMillis >= expiresAt;
    }

    /** Whether this token would still be accepted — not revoked, not expired. */
    public boolean isUsableAt(long epochMillis) {
        return !isRevoked() && !isExpiredAt(epochMillis);
    }

    public boolean wasNeverUsed() {
        return lastUsedAt == -1;
    }
}
