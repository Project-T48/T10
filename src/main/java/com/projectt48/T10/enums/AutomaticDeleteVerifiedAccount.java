package com.projectt48.T10.enums;

import java.util.concurrent.TimeUnit;

/**
 * How long an unverified account request or its temporary blob remains in the database before
 * being automatically purged by the retention worker.
 * <p>
 * A closed set on purpose: retention policies for unverified account data must balance user experience
 * (giving users enough time to confirm their email) and database cleanliness or GDPR/privacy limits.
 * <p>
 * {@link #DEFAULT} is one day — a reasonable grace period for users to click their confirmation link
 * while keeping stale entries from accumulating indefinitely.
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