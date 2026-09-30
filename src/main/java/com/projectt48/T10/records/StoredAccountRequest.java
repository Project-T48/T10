package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

/**
 * One row of confAccountBlobVerif — an account creation waiting for its validation, or the trace of
 * one that was settled (see AccountVerifiedService).
 * <p>
 * Each agreement the request may need has its own column: {@code requestApprovalUser} for the
 * owner of the address, {@code requestApprovalAdmin} for an administrator of the realm. Filed
 * {@code verified} when that agreement is not needed, {@code noVerified} when it is; moved by its
 * party only. The request waits while it holds its document; once the document is gone it is
 * settled, and the two columns say how ({@link #statusRequest}).
 *
 * @param blobAccount the sealed document, when the row was read with it — {@code null} otherwise,
 * which says nothing: {@link #documentHeld} does
 * @param documentHeld whether the row still holds its document, that is whether it is still waiting
 * @param usernameRequested the identifier the registration asked for
 * @param browserContext what the browser declared at the registration ("Firefox · Windows ·
 * fr-FR"), or {@code null}.
 * @param passwordHashRef the vault entry holding the hash of the password filed, while it is
 * neither taken over by an account nor deleted
 * @param secretVaultRef same, for the key of the second factor filed
 * @param lastModif when an agreement or the document last changed, or {@code null} while none has
 */
public record StoredAccountRequest(String idRequest,
                                   String realmId,
                                   String email,
                                   String blobAccount,
                                   StatusAccountInVerify requestApprovalUser,
                                   StatusAccountInVerify requestApprovalAdmin,
                                   boolean documentHeld,
                                   String usernameRequested,
                                   String browserContext,
                                   String passwordHashRef,
                                   String secretVaultRef,
                                   Long createdAt,
                                   Long lastModif) {

    /**
     * Where the request stands, from its two agreements: waiting while it holds its document; then
     * refused if either party refused, reopened once that refusal was taken back, and created when
     * both agreed. A document gone with neither of those can no longer become an account: refused.
     */
    public StatusAccountInVerify statusRequest() {
        if (documentHeld) {
            return StatusAccountInVerify.noVerified;
        }
        if (requestApprovalUser == StatusAccountInVerify.rejected
                || requestApprovalAdmin == StatusAccountInVerify.rejected) {
            return StatusAccountInVerify.rejected;
        }
        if (requestApprovalUser == StatusAccountInVerify.reopened
                || requestApprovalAdmin == StatusAccountInVerify.reopened) {
            return StatusAccountInVerify.reopened;
        }
        if (requestApprovalUser == StatusAccountInVerify.verified
                && requestApprovalAdmin == StatusAccountInVerify.verified) {
            return StatusAccountInVerify.verified;
        }
        return StatusAccountInVerify.rejected;
    }

    /** Whether this request can still become an account — it still holds its document. */
    public boolean isPending() {
        return documentHeld;
    }

    /** Whether it was refused and not yet lifted — the one status that blocks with no end date. */
    public boolean isRejected() {
        return statusRequest() == StatusAccountInVerify.rejected;
    }

    /** Waiting, among others, for the owner of the address. */
    public boolean awaitsUser() {
        return documentHeld && requestApprovalUser == StatusAccountInVerify.noVerified;
    }

    /** Waiting, among others, for an administrator of the realm. */
    public boolean awaitsAdmin() {
        return documentHeld && requestApprovalAdmin == StatusAccountInVerify.noVerified;
    }

    /** Refused by the owner of the address, and not taken back. */
    public boolean refusedByUser() {
        return requestApprovalUser == StatusAccountInVerify.rejected;
    }

    /** Refused by an administrator of the realm, and not taken back. */
    public boolean refusedByAdmin() {
        return requestApprovalAdmin == StatusAccountInVerify.rejected;
    }
}
