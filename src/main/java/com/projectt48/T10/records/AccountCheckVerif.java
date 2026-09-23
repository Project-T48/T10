package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

/**
 * One row of confAccountBlobVerif — an account creation waiting for its validation, or the trace of
 * one that was settled (see AccountVerifiedService).
 *
 * @param usernameRequested the identifier the registration asked for
 * @param browserContext what the browser declared at the registration ("Firefox · Windows ·
 * fr-FR"), or {@code null}.
 * @param passwordHashRef the vault entry holding the hash of the password filed, while it is
 * neither taken over by an account nor deleted
 * @param secretVaultRef same, for the key of the second factor filed
 * @param lastModif when the status last changed, or {@code null} while it never has
 */
public record AccountCheckVerif(String idRequest,
                                String realmId,
                                String email,
                                String blobAccount,
                                StatusAccountInVerify statusRequest,
                                String usernameRequested,
                                String browserContext,
                                String passwordHashRef,
                                String secretVaultRef,
                                Long createdAt,
                                Long lastModif) {

    /** Whether this request can still become an account — see StatusAccountInVerify. */
    public boolean isPending() {
        return statusRequest == StatusAccountInVerify.noVerified;
    }

    /** Whether it was refused and not yet lifted — the one status that blocks with no end date. */
    public boolean isRejected() {
        return statusRequest == StatusAccountInVerify.rejected;
    }

    /**
     * Whether vault material filed with this request is still waiting to be taken over or deleted.
     */
    public boolean holdsVaultMaterial() {
        return passwordHashRef != null || secretVaultRef != null;
    }

    /** When the status last changed, falling back to the creation for a request nothing touched. */
    public long lastChange() {
        return lastModif != null ? lastModif : createdAt;
    }
}
