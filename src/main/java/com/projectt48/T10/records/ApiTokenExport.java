package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.io.Serializable;
import java.util.Set;

/**
 * One API token as it appears in a GDPR export (see {@link RgpdRealmData}).
 *
 * @param lastUsedAt null if the token was never used
 * @param expiresAt null for a token with no term
 * @param revokedAt null while the token is still live
 */
public record ApiTokenExport(String publicId,
                             String label,
                             Set<Role> roles,
                             long createdAt,
                             Long lastUsedAt,
                             Long expiresAt,
                             Long revokedAt) implements Serializable {

    /** Converts the runtime shape, turning its -1 sentinels into absent values. */
    public static ApiTokenExport from(ApiTokenInfo info) {
        return new ApiTokenExport(
                info.publicId(),
                info.label(),
                info.roles(),
                info.createdAt(),
                info.wasNeverUsed() ? null : info.lastUsedAt(),
                info.hasExpiry() ? info.expiresAt() : null,
                info.isRevoked() ? info.revokedAt() : null);
    }
}
