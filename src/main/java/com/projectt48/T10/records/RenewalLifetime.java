package com.projectt48.T10.records;

/**
 * How long a realm lets a REST client renew its session by token, never by password
 * (api.SessionRenewals).
 *
 * @param days how long after the login of origin a lineage may still renew — 0: no renewal on this
 * realm, a client logs in again once its session ends
 * @param idleHours how long a renewal token stays good unused
 */
public record RenewalLifetime(int days, int idleHours) {

    /** What a realm allows until its screen says otherwise. */
    public static final RenewalLifetime DEFAULT = new RenewalLifetime(7, 24);
    /** The longest a lineage may last: beyond it, an API token is the credential to issue. */
    public static final int MAX_DAYS = 365;

    public RenewalLifetime {
        if (days < 0 || days > MAX_DAYS) {
            throw new IllegalArgumentException("[T10] Renewal lifetime out of range: " + days + " days, from 0 to "
                    + MAX_DAYS + ".");
        }
        if (idleHours < 1 || idleHours > MAX_DAYS * 24) {
            throw new IllegalArgumentException("[T10] Renewal idle lifetime out of range: " + idleHours
                    + " hours, from 1 to " + MAX_DAYS * 24 + ".");
        }
    }

    /** Whether this realm renews sessions at all. */
    public boolean enabled() {
        return days > 0;
    }
}
