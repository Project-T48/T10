package com.projectt48.T10.records;

import com.projectt48.T10.enums.SessionTimeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The admin override, and the one distinction it has to keep: <b>a value the admin never set</b>
 * versus <b>a value the admin deliberately set to the default</b>.
 * <p>
 * Losing that distinction is not cosmetic. The override always wins over the host's static
 * AppConfig (see AppContext#mergeRealmOverride) — so a field that reads as "set to the default"
 * when it is merely absent silently overwrites whatever the host configured in code. That is
 * exactly what happened to sessionTimeout: every installation whose override file predated the
 * field had {@code AppConfig.withSessionTimeout(...)} quietly ignored until an administrator
 * happened to save the realm form.
 * <p>
 * Zero is the "never set" marker, and it must survive construction untouched.
 */
class RealmConfigOverrideTest {

    private static RealmConfigOverride with(int sessionTimeoutMinutes) {
        return new RealmConfigOverride("realm-x", "App", false, true, false, false, sessionTimeoutMinutes);
    }

    @Test
    @DisplayName("An absent session timeout stays absent, it does not become the default")
    void absentTimeoutIsNotTurnedIntoTheDefault() {
        // A file written before the field existed deserializes to 0. Normalizing that to 30 here
        // would make it indistinguishable from a deliberate 30 — and the merge would then apply
        // it over the host's own value.
        RealmConfigOverride legacy = with(0);

        assertEquals(0, legacy.sessionTimeoutMinutes());
        assertFalse(legacy.hasSessionTimeout(), "0 doit se lire comme « jamais réglé »");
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

        assertTrue(explicit.hasSessionTimeout(), "30 posé exprès doit rester un choix, pas un vide");
        assertEquals(SessionTimeout.THIRTY_MINUTES, explicit.sessionTimeout());
    }

    @Test
    @DisplayName("A value no option matches is repaired rather than kept")
    void unknownValueFallsBackToTheDefault() {
        // 7 minutes matches no SessionTimeout constant — a hand-edited file, or a value from a
        // build where the option set differed. It must not reach the session as-is.
        assertEquals(SessionTimeout.DEFAULT, with(7).sessionTimeout());
        assertEquals(SessionTimeout.DEFAULT, with(-1).sessionTimeout());
    }

    @Test
    @DisplayName("A blank realmId is refused: an override that names no realm applies to nothing")
    void realmIdIsMandatory() {
        assertThrows(IllegalArgumentException.class,
                () -> new RealmConfigOverride(null, "App", false, true, false, false, 30));
        assertThrows(IllegalArgumentException.class,
                () -> new RealmConfigOverride("  ", "App", false, true, false, false, 30));
    }
}
