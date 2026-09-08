package com.projectt48.T10.enums;

/**
 * Options for the admin "block this user" duration picker (see view/part/UserAdminDetail and
 * Service/UserBlockService#setBlock). millis feeds setBlock() directly: -1 is the permanent-block
 * sentinel, 0 means "unblock" (caller must route that case to UserBlockService#clearBlock instead
 * of setBlock — see UserAdminDetail's save handler).
 * <p>
 * labelKey is a translation key (see Prefs#translate), not a display string — this enum
 * has no display language of its own, unlike OidcWellKnownProvider's proper-noun provider names.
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
