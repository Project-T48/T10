package com.projectt48.T10.enums;

/**
 * What an account has asked to have done at its next connection (see userPendingOrder).
 * <p>
 * Names are persisted as they are written here — a rename is a data migration, not a refactor.
 */
public enum PendingOrderType {

    /**
     * Throw away this account's rescue keys on this realm and hand over a fresh set.
     * <p>
     * What somebody asks for when they no longer trust the set they have, or no longer have it.
     * <b>It is not a revocation</b>: the old keys keep working until the order is carried out, which
     * is deliberate — killing them at the moment of asking would leave anybody who then fails to
     * reconnect with nothing at all.
     */
    resetKey,

    /**
     * Top this account's rescue keys up to a full set, keeping the ones it still has.
     * <p>
     * What an account with none needs — one created by a provider, by the API, or on a realm it was
     * given afterwards — and what an account that has spent most of its own needs. The keys already
     * held stay valid: nothing written down stops working.
     */
    addKey;

    /**
     * Whether this order is given up when nobody comes back for it.
     * <p>
     * A key order is: an unclaimed grant should not sleep for ever, so it lives as long as its
     * realm lets a half-made registration live. What a person is <b>owed</b> is not — a right is not
     * lost by failing to come back soon enough, and an obligation towards the application that holds
     * their data must be one nobody can outwait. That is the whole difference, and it is written
     * here rather than guessed at the call site.
     */
    public boolean expires() {
        return switch (this) {
            case resetKey, addKey -> true;
        };
    }

    /** Whether the order is about the identity as a whole rather than one of its accounts. */
    public boolean isGlobal() {
        return switch (this) {
            case resetKey, addKey -> false;
        };
    }
}
