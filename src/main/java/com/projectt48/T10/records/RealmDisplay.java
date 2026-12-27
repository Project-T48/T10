package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

import java.io.Serializable;

/**
 * How a realm's pages look to whoever chose nothing (Prefs#setCompactDisplay, #setAccent).
 *
 * @param compact whether the compact look is proposed; false leaves it to the application
 * @param accent  the name the front end gives the accent colour (vaadinUi's Accent in T10-vaadin), empty
 *                for the application's
 */
public record RealmDisplay(boolean compact, String accent) implements Serializable {

    /** Everything left to the application. */
    public static final RealmDisplay NONE = new RealmDisplay(false, "");

    public RealmDisplay {
        accent = accent == null ? "" : accent;
        if (!isAccentName(accent)) {
            throw new IllegalArgumentException("[T10] Not the name of an accent colour: letters, digits, « _ » "
                    + "and « - », 40 at most.");
        }
    }

    /** Whether this text may name a colour, an empty one naming none. */
    public static boolean isAccentName(@Nullable String accent) {
        return accent != null && accent.matches("[A-Za-z0-9_-]{0,40}");
    }
}
