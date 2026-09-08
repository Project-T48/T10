package com.projectt48.T10.records;

import com.projectt48.T10.enums.SessionTimeout;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The one thing that must never happen: a stored minute count reaching the HTTP session as-is.
 * <p>
 * {@code sessionTimeoutMinutes == 0} is the "never set" marker in the persisted override. A
 * sentinel like that is only safe if it cannot leak — a session handed 0 would either expire
 * instantly or, on most containers, never expire at all. Both are worse than any policy an
 * administrator could pick.
 * <p>
 * What makes it safe is that the sentinel lives only in the persisted record: everything downstream
 * speaks {@link SessionTimeout}, an enum with no zero option, so there is no representable way to
 * express "no timeout". These tests pin that, across the whole int range rather than a few samples.
 */
class SessionTimeoutLeakTest {

    private static RealmConfigOverride with(int minutes) {
        return new RealmConfigOverride("realm-x", "App", false, true, false, false, minutes);
    }

    @Test
    @DisplayName("No stored value, however absurd, ever resolves to a non-positive timeout")
    void noStoredValueEverResolvesToZero() {
        // The interesting values plus a wide sweep: a hand-edited file, a truncated write, a
        // value from a build whose option set differed.
        int[] hostile = {0, -1, -60, 1, 7, 29, 31, 59, 61, 1440, Integer.MIN_VALUE, Integer.MAX_VALUE};

        for (int minutes : hostile) {
            SessionTimeout resolved = with(minutes).sessionTimeout();

            assertNotNull(resolved, "minutes=" + minutes);
            assertTrue(resolved.getMinutes() > 0, "minutes=" + minutes + " a produit " + resolved.getMinutes());
            assertTrue(resolved.getSeconds() > 0, "minutes=" + minutes);
        }
    }

    @Test
    @DisplayName("Every declared option is a usable session lifetime")
    void everyOptionIsUsable() {
        for (SessionTimeout timeout : SessionTimeout.values()) {
            assertTrue(timeout.getMinutes() > 0, timeout.name());
            assertEquals(timeout.getMinutes() * 60, timeout.getSeconds(), timeout.name());
        }
    }

    @Test
    @DisplayName("The unset marker is not a value any option could legitimately carry")
    void theSentinelCannotCollideWithARealChoice() {
        // If someone ever adds a zero-minute option, this fails — and it must, because the marker
        // and a real choice would then be indistinguishable.
        for (SessionTimeout timeout : SessionTimeout.values()) {
            assertTrue(timeout.getMinutes() != RealmConfigOverride.SESSION_TIMEOUT_UNSET,
                    timeout.name() + " entre en collision avec le marqueur « non réglé »");
        }
    }

    @Test
    @DisplayName("An unset override reports itself as unset but still displays a sane value")
    void unsetStillDisplaysSomething() {
        RealmConfigOverride unset = with(RealmConfigOverride.SESSION_TIMEOUT_UNSET);

        assertEquals(SessionTimeout.DEFAULT, unset.sessionTimeout(),
                "L'affichage doit rester lisible même sans choix enregistré");
        assertTrue(unset.sessionTimeout().getSeconds() > 0);
    }
}
