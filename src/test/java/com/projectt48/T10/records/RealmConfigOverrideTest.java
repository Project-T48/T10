package com.projectt48.T10.records;

import com.projectt48.T10.enums.SessionTimeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin override, and the one distinction it has to keep: a value the admin never set versus a
 * value the admin deliberately set to the default.
 */
@Tag("platform")
class RealmConfigOverrideTest {

    private static RealmConfigOverride with(int sessionTimeoutMinutes) {
        return new RealmConfigOverride("realm-x", "App", false, true, false, false, sessionTimeoutMinutes, 0, 0, null, null, null, null, null);
    }

    @Test
    @DisplayName("An absent session timeout stays absent, it does not become the default")
    void absentTimeoutIsNotTurnedIntoTheDefault() {
        // A file written before the field existed deserializes to 0.
        RealmConfigOverride legacy = with(0);

        assertEquals(0, legacy.sessionTimeoutMinutes());
        assertFalse(legacy.hasSessionTimeout(), "0 must read as \"never set\"");
    }

    @Test
    @DisplayName("A deliberate value is kept and reads as set")
    void deliberateValueIsKept() {
        RealmConfigOverride explicit = with(5);

        assertEquals(5, explicit.sessionTimeoutMinutes());
        assertTrue(explicit.hasSessionTimeout());
        assertEquals(SessionTimeout.FIVE_MINUTES, explicit.sessionTimeout());
    }

    @Test
    @DisplayName("A deliberate 30 is distinguishable from an absent value")
    void deliberateDefaultIsNotAbsent() {
        RealmConfigOverride explicit = with(30);

        assertTrue(explicit.hasSessionTimeout(), "A 30 set on purpose must remain a choice, not a void");
        assertEquals(SessionTimeout.THIRTY_MINUTES, explicit.sessionTimeout());
    }

    @Test
    @DisplayName("A value no option matches is repaired rather than kept")
    void unknownValueFallsBackToTheDefault() {
        // 7 minutes matches no SessionTimeout constant
        assertEquals(SessionTimeout.DEFAULT, with(7).sessionTimeout());
        assertEquals(SessionTimeout.DEFAULT, with(-1).sessionTimeout());
    }

    @Test
    @DisplayName("A blank realmId is refused: an override that names no realm applies to nothing")
    void realmIdIsMandatory() {
        assertThrows(IllegalArgumentException.class,
                () -> new RealmConfigOverride(null, "App", false, true, false, false, 30, 0, 0, null, null, null, null, null));
        assertThrows(IllegalArgumentException.class,
                () -> new RealmConfigOverride("  ", "App", false, true, false, false, 30, 0, 0, null, null, null, null, null));
    }
}
