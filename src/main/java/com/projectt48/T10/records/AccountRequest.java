package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

import java.util.Optional;

/**
 * What a registration answers with (see Accounts#registerAccount): the request that was filed, and
 * the account if it already exists.
 *
 * @param status where the request as a whole stands: waiting, created, refused, or refusal lifted
 * @param requestApprovalUser the agreement of the owner of the address: {@code noVerified} while
 * awaited, {@code verified} once given or when none was needed (the address belonged to no
 * identity), {@code rejected} / {@code reopened} for a refusal and its lifting
 * @param requestApprovalAdmin the same, for an administrator of the realm (needed when the realm
 * validates its registrations)
 * @param usernameRequested the identifier the registration asked for
 * @param browserContext what the browser declared when it was filed ("Firefox · Windows · fr-FR"),
 * or {@code null}.
 * @param expiresAt when this request stops blocking a new registration of the address, never for a
 * refusal (see AccountVerifiedService.BLOCKED_UNTIL_LIFTED)
 */
public record AccountRequest(String idRequest,
                             String realmId,
                             String email,
                             StatusAccountInVerify status,
                             StatusAccountInVerify requestApprovalUser,
                             StatusAccountInVerify requestApprovalAdmin,
                             String idUser,
                             String usernameRequested,
                             String browserContext,
                             long createdAt,
                             long expiresAt,
                             boolean alreadyFiled) {

    /** Whether the account exists — {@link #idUser()} is then the identity it belongs to. */
    public boolean isCreated() {
        return status == StatusAccountInVerify.verified && idUser != null;
    }

    /** Whether the request is still waiting for somebody to validate it. */
    public boolean isPending() {
        return status == StatusAccountInVerify.noVerified;
    }

    /**
     * Whether the request was refused — {@link #refusedByUser} and {@link #refusedByAdmin} say by
     * whom.
     */
    public boolean isRejected() {
        return status == StatusAccountInVerify.rejected;
    }

    /** Waiting, among others, for the owner of the address. */
    public boolean awaitsUser() {
        return isPending() && requestApprovalUser == StatusAccountInVerify.noVerified;
    }

    /** Waiting, among others, for an administrator of the realm. */
    public boolean awaitsAdmin() {
        return isPending() && requestApprovalAdmin == StatusAccountInVerify.noVerified;
    }

    /** Refused by the owner of the address, and not taken back. */
    public boolean refusedByUser() {
        return requestApprovalUser == StatusAccountInVerify.rejected;
    }

    /** Refused by an administrator of the realm, and not taken back. */
    public boolean refusedByAdmin() {
        return requestApprovalAdmin == StatusAccountInVerify.rejected;
    }

    public Optional<String> idUserIfCreated() {
        return isCreated() ? Optional.of(idUser) : Optional.empty();
    }
}
