package com.projectt48.T10.records;

import com.projectt48.T10.enums.StatusAccountInVerify;

import java.util.Optional;

/**
 * What a registration answers with (see Accounts#registerAccount): the request that was filed, and
 * the account if it already exists.
 * <p>
 * Two outcomes, one type. A realm that asks for no validation and an address nobody else uses give
 * a request already validated — {@code idUser} is there, the account exists, the visitor can log in
 * and the rescue keys can be shown. Anything else gives a request still waiting: {@code idUser} is
 * empty, and the screen says so ("compte en cours de validation") instead of pretending an account
 * was created.
 *
 * An address registers once on a realm: a second registration files nothing and answers with the
 * request already there — {@code alreadyFiled} says so, and {@link #status()} says whether it is
 * still waiting or was refused. The account appears, or it does not; nobody gets to try again with
 * another username until the request has been deleted.
 *
 * @param usernameRequested the identifier the registration asked for — what lets the owner of the
 *                          address recognise their own registration
 * @param browserContext    what the browser declared when it was filed ("Firefox sur Windows ·
 *                          fr-FR"), or {@code null}. An indication, never a proof
 * @param expiresAt         when a waiting request is deleted (see AutomaticDeleteVerifiedAccount) —
 *                          epoch millis; a settled request is kept, and this is only when it stops
 *                          standing in the way of a new registration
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
