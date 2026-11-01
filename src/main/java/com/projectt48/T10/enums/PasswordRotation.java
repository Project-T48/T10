package com.projectt48.T10.enums;

/**
 * How long a password lasts before its holder must choose another, as a closed set of choices (see
 * PasswordPolicySupport#passwordRotation and the password rule's screen). The age is looked at when a
 * password is used to log in: that login goes through the choice of a new one before anything else.
 */
public enum PasswordRotation {
    NONE(0, "T10PasswordRotationNone"),
    DAYS_30(30, "T10PasswordRotationDays30"),
    DAYS_60(60, "T10PasswordRotationDays60"),
    DAYS_90(90, "T10PasswordRotationDays90"),
    DAYS_180(180, "T10PasswordRotationDays180"),
    DAYS_365(365, "T10PasswordRotationDays365");

    private static final long MILLIS_PER_DAY = 24L * 60 * 60 * 1000;

    private final int days;
    private final String labelKey;

    PasswordRotation(int days, String labelKey) {
        this.days = days;
        this.labelKey = labelKey;
    }

    public int getDays() {
        return days;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /** Whether a password written at {@code changedAt} has had its time at {@code now}. */
    public boolean hasExpired(long changedAt, long now) {
        return this != NONE && now - changedAt >= days * MILLIS_PER_DAY;
    }

    /** Whether this rotation asks at least as much as {@code other}: a shorter life, or the same. */
    public boolean atLeastAsStrictAs(PasswordRotation other) {
        return other == NONE || (this != NONE && days <= other.days);
    }

    /** Resolves a persisted day count back to its constant, {@link #NONE} for anything else. */
    public static PasswordRotation fromDays(int days) {
        for (PasswordRotation rotation : values()) {
            if (rotation.days == days) {
                return rotation;
            }
        }
        return NONE;
    }
}
