package com.projectt48.T10.enums;

import java.util.concurrent.TimeUnit;

/**
 * The longest an account request may be kept in confAccountBlobVerif — the delay the host sets per
 * realm (AppConfig#withAccountRequestMaxKeep).
 * <p>
 * Not a retention hint and not a best effort: once this delay has passed since the request was
 * filed, the row must be gone. The sweep deletes it with its vault entries (AccountRequestPurge),
 * and until the sweep next runs, a request past its delay is refused everywhere it can be read —
 * nothing becomes an account on an expired request just because the deletion has not happened yet.
 * The delay applies whatever the request's state: one waiting, one validated, one refused.
 * <p>
 * A closed set on purpose, like {@link SessionTimeout}: the delay decides how long a document
 * describing an account-to-be sits in the database, so it is a choice among named answers, not a
 * number somebody types.
 * <p>
 * {@link #DEFAULT} is one day — long enough for somebody to act on a confirmation they were sent,
 * short enough that nothing lingers.
 * <p>
 * labelKey is a translation key (see Prefs#translate), not a display string — same
 * convention as {@link SessionTimeout}.
 */
public enum AutomaticDeleteVerifiedAccount {
    FIFTEEN_MINUTES(15, TimeUnit.MINUTES, "T10AutoDeleteFifteenMinutes"),
    THIRTY_MINUTES(30, TimeUnit.MINUTES, "T10AutoDeleteThirtyMinutes"),
    ONE_HOUR(1, TimeUnit.HOURS, "T10AutoDeleteOneHour"),
    FIVE_HOURS(5, TimeUnit.HOURS, "T10AutoDeleteFiveHours"),
    TWELVE_HOURS(12, TimeUnit.HOURS, "T10AutoDeleteTwelveHours"),
    ONE_DAY(1, TimeUnit.DAYS, "T10AutoDeleteOneDay"),
    SEVEN_DAYS(7, TimeUnit.DAYS, "T10AutoDeleteSevenDays");

    /** Applied wherever nothing else is configured — see the class javadoc. */
    public static final AutomaticDeleteVerifiedAccount DEFAULT = ONE_DAY;

    private final long duration;
    private final TimeUnit unit;
    private final String labelKey;

    AutomaticDeleteVerifiedAccount(long duration, TimeUnit unit, String labelKey) {
        this.duration = duration;
        this.unit = unit;
        this.labelKey = labelKey;
    }

    public long getDuration() {
        return duration;
    }

    public TimeUnit getUnit() {
        return unit;
    }

    /** Returns the duration converted to milliseconds, useful for epoch time calculations. */
    public long getMillis() {
        return unit.toMillis(duration);
    }

    /** Returns the duration converted to seconds. */
    public long getSeconds() {
        return unit.toSeconds(duration);
    }

    /** Returns the duration converted to minutes. */
    public long getMinutes() {
        return unit.toMinutes(duration);
    }

    public String getLabelKey() {
        return labelKey;
    }

    /**
     * Resolves a persisted millisecond duration back to its matching constant,
     * falling back to {@link #DEFAULT} for anything unrecognized.
     * <p>
     * The fallback ensures backward compatibility for realm configurations created
     * prior to this setting where the persisted field might be missing or set to 0.
     */
    public static AutomaticDeleteVerifiedAccount fromMillis(long millis) {
        for (AutomaticDeleteVerifiedAccount retention : values()) {
            if (retention.getMillis() == millis) {
                return retention;
            }
        }
        return DEFAULT;
    }

    /**
     * Resolves a persisted minute count back to its matching constant,
     * falling back to {@link #DEFAULT} if non-matching.
     */
    public static AutomaticDeleteVerifiedAccount fromMinutes(long minutes) {
        for (AutomaticDeleteVerifiedAccount retention : values()) {
            if (retention.getMinutes() == minutes) {
                return retention;
            }
        }
        return DEFAULT;
    }
}