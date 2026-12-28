package com.projectt48.T10.enums;

import java.time.Duration;

/**
 * How long a session may stay idle before the container drops it, as a closed set of choices rather
 * than a free-form number (see RealmSettingsSupport#sessionTimeout and the realm configuration screen,
 * view/part/RealmConfig).
 */
public enum SessionTimeout {
    FIVE_MINUTES(5, "T10SessionTimeoutFive"),
    TEN_MINUTES(10, "T10SessionTimeoutTen"),
    FIFTEEN_MINUTES(15, "T10SessionTimeoutFifteen"),
    TWENTY_MINUTES(20, "T10SessionTimeoutTwenty"),
    THIRTY_MINUTES(30, "T10SessionTimeoutThirty"),
    SIXTY_MINUTES(60, "T10SessionTimeoutSixty");

    /** Applied wherever nothing else is configured — see the class javadoc. */
    public static final SessionTimeout DEFAULT = THIRTY_MINUTES;

    private final int minutes;
    private final String labelKey;

    SessionTimeout(int minutes, String labelKey) {
        this.minutes = minutes;
        this.labelKey = labelKey;
    }

    public int getMinutes() {
        return minutes;
    }

    /** Milliseconds — for anything comparing against an epoch stamp. */
    public long getMillis() {
        return Duration.ofMinutes(minutes).toMillis();
    }

    /** Servlet unit: what HttpSession#setMaxInactiveInterval expects. */
    public int getSeconds() {
        return minutes * 60;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /**
     * Resolves a persisted minute count back to its constant, falling back to {@link #DEFAULT} for
     * anything unrecognized.
     */
    public static SessionTimeout fromMinutes(int minutes) {
        for (SessionTimeout timeout : values()) {
            if (timeout.minutes == minutes) {
                return timeout;
            }
        }
        return DEFAULT;
    }
}
