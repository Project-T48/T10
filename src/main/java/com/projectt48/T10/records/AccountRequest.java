package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

import java.util.Optional;

/**
 * What a registration answers with (see Accounts#registerAccount): the request that was filed, and
 * the account if it already exists.
 *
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

    /** Whether the request was refused — by the owner of the address, or by an administrator. */
    public boolean isRejected() {
        return status == StatusAccountInVerify.rejected;
    }

    public Optional<String> idUserIfCreated() {
        return isCreated() ? Optional.of(idUser) : Optional.empty();
    }
}
