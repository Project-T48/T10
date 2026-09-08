package com.projectt48.T10.records;

import com.projectt48.T10.enums.Role;

import java.io.Serializable;
import java.util.Set;

/**
 * One API token as it appears in a GDPR export (see {@link RGPD}).
 * <p>
 * Deliberately not {@link ApiTokenInfo}: that one is the runtime shape, carrying idUser and realmId
 * that the enclosing RGPD entry already states, and using -1 to mean "none" on its timestamps. A
 * document a person — or an authority — reads should not contain -1 where it means "never used", so
 * the absent cases are null here and render as an empty value in every format ModelUnify emits.
 * <p>
 * Two fields are the reason tokens belong in the export at all, and neither has an equivalent
 * elsewhere in it: {@code label} is text the account holder wrote themselves, and {@code lastUsedAt}
 * is a record of when they were active. The rest of the export states credential shapes and counts
 * ({@code numberOfKey}, hash algorithm) — never anything authored or behavioural.
 * <p>
 * No secret appears here, and none could: only the token's hash is stored. {@code publicId} is not
 * a secret either — identifying a token in a log without being able to authenticate is its purpose.
 *
 * @param lastUsedAt null if the token was never used
 * @param expiresAt  null for a token with no term
 * @param revokedAt  null while the token is still live
 */
public record ApiTokenExport(String publicId,
                             String label,
                             Set<Role> roles,
                             long createdAt,
                             Long lastUsedAt,
                             Long expiresAt,
                             Long revokedAt) implements Serializable {

    /**
     * Converts the runtime shape, turning its -1 sentinels into absent values.
     */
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
