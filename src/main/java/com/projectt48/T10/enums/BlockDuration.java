package com.projectt48.T10.enums;

import jakarta.annotation.Nullable;
import java.time.Duration;

/**
 * Options for the admin "block this user" duration picker (see view/part/UserAdminDetail and
 * UserBlockService#setBlock).
 */
public enum BlockDuration {
    UNBLOCK(Duration.ZERO, "T10BlockDurationUnblock"),
    ONE_HOUR(Duration.ofHours(1), "T10BlockDurationOneHour"),
    ONE_DAY(Duration.ofDays(1), "T10BlockDurationOneDay"),
    SEVEN_DAYS(Duration.ofDays(7), "T10BlockDurationSevenDays"),
    THIRTY_DAYS(Duration.ofDays(30), "T10BlockDurationThirtyDays"),
    /** No end: its length in milliseconds is -1, as it is stored. */
    PERMANENT(null, "T10BlockDurationPermanent");

    private final long millis;
    private final String labelKey;

    BlockDuration(@Nullable Duration length, String labelKey) {
        this.millis = length == null ? -1 : length.toMillis();
        this.labelKey = labelKey;
    }

    public long getMillis() {
        return millis;
    }

    public String getLabelKey() {
        return labelKey;
    }
}
