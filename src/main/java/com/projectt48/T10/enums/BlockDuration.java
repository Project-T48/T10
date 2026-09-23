package com.projectt48.T10.enums;

/**
 * Options for the admin "block this user" duration picker (see view/part/UserAdminDetail and
 * Service/UserBlockService#setBlock).
 */
public enum BlockDuration {
    UNBLOCK(0L, "T10BlockDurationUnblock"),
    ONE_HOUR(3_600_000L, "T10BlockDurationOneHour"),
    ONE_DAY(86_400_000L, "T10BlockDurationOneDay"),
    SEVEN_DAYS(604_800_000L, "T10BlockDurationSevenDays"),
    THIRTY_DAYS(2_592_000_000L, "T10BlockDurationThirtyDays"),
    PERMANENT(-1L, "T10BlockDurationPermanent");

    private final long millis;
    private final String labelKey;

    BlockDuration(long millis, String labelKey) {
        this.millis = millis;
        this.labelKey = labelKey;
    }

    public long getMillis() {
        return millis;
    }

    public String getLabelKey() {
        return labelKey;
    }
}
