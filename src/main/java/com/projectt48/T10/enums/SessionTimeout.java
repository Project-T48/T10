package com.projectt48.T10.enums;

/**
 * How long a session may stay idle before the container drops it, as a closed set of choices
 * rather than a free-form number (see AppConfig#withSessionTimeout and the realm configuration
 * screen, view/part/RealmConfig).
 * <p>
 * A closed set on purpose: a session timeout is a security parameter with a narrow band of sane
 * values, and a free field invites both the useless (2 seconds, which logs everyone out mid-form)
 * and the dangerous (a day, which is no timeout at all). Six options cover every realistic policy
 * from a kiosk to an internal back-office.
 * <p>
 * {@link #DEFAULT} is thirty minutes — the servlet container's own customary default, so a realm
 * that never sets one keeps exactly the behaviour it had before this setting existed.
 * <p>
 * labelKey is a translation key (see Prefs#translate), not a display string — same
 * convention as {@link BlockDuration}.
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
        return minutes * 60L * 1000L;
    }

    /** Servlet unit: what HttpSession#setMaxInactiveInterval expects. */
    public int getSeconds() {
        return minutes * 60;
    }

    public String getLabelKey() {
        return labelKey;
    }

    /**
     * Resolves a persisted minute count back to its constant, falling back to {@link #DEFAULT}
     * for anything unrecognized.
     * <p>
     * The fallback is what makes the persisted override backward-compatible: a realm
     * configuration file written before this setting existed has no value at all and deserializes
     * to 0, which lands here and yields the default rather than a zero-minute session that would
     * expire instantly.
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
