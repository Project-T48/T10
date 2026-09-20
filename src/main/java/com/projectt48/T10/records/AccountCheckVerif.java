package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

/**
 * One row of confAccountBlobVerif — an account creation waiting for its validation (see
 * AccountVerifiedService).
 * <p>
 * {@code blobAccount} is the sealed {@link PendingAccount} (see the migration); it is empty on
 * every record read through the "no blob" queries, which is what screens and the API are handed:
 * the blob is read at exactly one point, validation, and emptied there.
 *
 * @param lastModif when the status last changed, or {@code null} while it never has
 */
public record AccountCheckVerif(String idRequest,
                                String realmId,
                                String email,
                                String blobAccount,
                                StatusAccountInVerify statusRequest,
                                Long createdAt,
                                Long lastModif) {

    /** Whether this request can still become an account — see StatusAccountInVerify. */
    public boolean isPending() {
        return statusRequest == StatusAccountInVerify.noVerified;
    }
}
