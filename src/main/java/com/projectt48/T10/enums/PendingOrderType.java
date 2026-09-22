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
    addKey,

    /**
     * Tell the application that this account has asked for its data, so it can hand over what it
     * holds of its own beside what T10 holds.
     * <p>
     * T10 only ever knew its own half. An application keying its tables on {@code idUser} — which is
     * what T10 tells it to do — had no way of learning that an export was asked for, so the export
     * was T10's data and nothing else, silently.
     */
    exportData,

    /**
     * Erase this account: the application's data first, then T10's.
     * <p>
     * <b>That order, and not the other.</b> If T10 erased first and the application then failed, the
     * application would be left holding personal data keyed on an identity that no longer exists —
     * unreachable, and unerasable. Going last also means T10's own erasure takes this very row away,
     * so nothing has to remember that the work is done.
     */
    eraseAccount;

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
            // A right is not lost by failing to come back soon enough, and an obligation towards the
            // application that holds somebody's data must be one nobody can outwait.
            case exportData, eraseAccount -> false;
        };
    }

    /**
     * Whether carrying this out needs the application's agreement before T10 considers it done.
     * <p>
     * The key orders are T10's alone: it mints, it shows, it is over. These two are not — they are
     * about data T10 has never seen, so what makes them done is the application saying so. Until it
     * does, the row stays and the next connection tries again.
     */
    public boolean needsTheHost() {
        return switch (this) {
            case resetKey, addKey -> false;
            case exportData, eraseAccount -> true;
        };
    }

}
