package com.projectt48.T10.records;

/**
 * Whether and how a realm lets a REST client renew its session by token, never by password
 * (api.SessionRenewals). Declared once by the realm's class (RestSupport#sessionRenewal), then kept
 * by T10 and changed on its screen only.
 *
 * @param enabled whether this realm renews sessions at all — switched off, every lineage of the realm
 * is revoked
 * @param requireOtp whether an account with a second factor gives its code at each renewal (an
 * account without one renews on its token alone)
 * @param days how long after the login of origin a lineage may still renew
 * @param idleHours how long a lineage stays good unused
 */
public record RenewalPolicy(boolean enabled, boolean requireOtp, int days, int idleHours) {

    /** The longest a lineage may last: beyond it, an API token is the credential to issue. */
    public static final int MAX_DAYS = 365;
    /** What a realm declares unless its class says otherwise: no renewal. */
    public static final RenewalPolicy DISABLED = new RenewalPolicy(false, true, 7, 24);

    public RenewalPolicy {
        if (days < 1 || days > MAX_DAYS) {
            throw new IllegalArgumentException("[T10] Renewal lifetime out of range: " + days + " days, from 1 to "
                    + MAX_DAYS + ".");
        }
        if (idleHours < 1 || idleHours > MAX_DAYS * 24) {
            throw new IllegalArgumentException("[T10] Renewal idle lifetime out of range: " + idleHours
                    + " hours, from 1 to " + MAX_DAYS * 24 + ".");
        }
    }

    /** Renewal on, the second factor asked of the accounts that have one. */
    public static RenewalPolicy enabled(int days, int idleHours) {
        return new RenewalPolicy(true, true, days, idleHours);
    }

    public RenewalPolicy withEnabled(boolean value) {
        return new RenewalPolicy(value, requireOtp, days, idleHours);
    }

    public RenewalPolicy withRequireOtp(boolean value) {
        return new RenewalPolicy(enabled, value, days, idleHours);
    }
}
