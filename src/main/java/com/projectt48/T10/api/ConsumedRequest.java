package com.projectt48.T10.api;

import com.projectt48.T10.internal.ConsumedDocument;
import jakarta.annotation.Nullable;

/**
 * An account request whose detail its owner has just read ({@link Accounts#consumeAccountRequestDetails}):
 * refused by that reading, until it is given back to {@link Accounts#approveConsumedAccountRequest}. It
 * only comes from T10, and says what a screen shows — the password and the second factor it carries are
 * out of the application's reach.
 */
public final class ConsumedRequest {

    private final ConsumedDocument consumed;

    ConsumedRequest(ConsumedDocument consumed) {
        this.consumed = consumed;
    }

    ConsumedDocument document() {
        return consumed;
    }

    /** The realm the account would be created on. */
    public String realmId() {
        return consumed.request().realmId();
    }

    /** The address it was filed for. */
    public String email() {
        return consumed.email();
    }

    public String idRequest() {
        return consumed.idRequest();
    }

    /** The name the account would bear. */
    public String usernameRequested() {
        return consumed.request().usernameRequested();
    }

    /** What the browser declared when it was filed ("Firefox · Windows · fr-FR"), or {@code null}. */
    public @Nullable String browserContext() {
        return consumed.request().browserContext();
    }

    /** When it was filed — epoch millis. */
    public long createdAt() {
        return consumed.request().createdAt();
    }

    /** Whether whoever filed it set a second factor up. */
    public boolean hasSecondFactor() {
        return consumed.document().twoFactorSecret() != null;
    }

    @Override
    public String toString() {
        return "ConsumedRequest[" + idRequest() + " on " + realmId() + "]";
    }
}
