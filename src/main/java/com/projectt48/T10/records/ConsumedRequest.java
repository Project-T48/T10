package com.projectt48.T10.records;

/**
 * A request whose document has been taken out of the table to be shown to the owner of the address
 * (see AccountVerifiedService#consumeDetails).
 * <p>
 * The row is already refused at that point — the safe answer is written first, before anybody is
 * asked anything. What is held here is the only remaining copy of the document, and it lives in the
 * screen's session: a window closed, a session lost, a server restarted, and the refusal is what
 * stands. Nothing has to be undone for that to be true.
 * <p>
 * Passing this back to {@code validateConsumed} is therefore the one way a refused request becomes
 * an account, and it only works while the screen that consumed it is still there.
 */
public record ConsumedRequest(AccountCheckVerif request, PendingAccount document) {

    /** The realm the account would be created on. */
    public String realmId() {
        return request.realmId();
    }

    public String email() {
        return request.email();
    }

    public String idRequest() {
        return request.idRequest();
    }
}
