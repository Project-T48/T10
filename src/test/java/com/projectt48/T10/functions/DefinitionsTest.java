package com.projectt48.T10.functions;

import com.projectt48.T10.realm.T10;
import com.projectt48.T10.realm.T11;
import com.projectt48.T10.interfaces.FullRealmDefinition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * realmId defaults to the class's simple name (RealmDefinition#getRealmId), which makes a
 * collision genuinely easy to hit: two realm classes with the same simple name in different
 * packages silently share one realmId, and therefore one set of accounts, session keys and role
 * assignments. Definitions turns that into a startup exception instead — this pins that guard.
 */
class DefinitionsTest {

    /** Two distinct classes deliberately claiming the same realmId. */
    public static final class Colliding implements FullRealmDefinition {
        @Override
        public String getRealmId() {
            return "id-en-collision";
        }

        @Override
        public List<Locale> getAvailableLocales() {
            return new ArrayList<>(List.of(Locale.FRANCE));
        }
    }

    public static final class AlsoColliding implements FullRealmDefinition {
        @Override
        public String getRealmId() {
            return "id-en-collision";
        }

        @Override
        public List<Locale> getAvailableLocales() {
            return new ArrayList<>(List.of(Locale.FRANCE));
        }
    }

    public static final class BlankId implements FullRealmDefinition {
        @Override
        public String getRealmId() {
            return "   ";
        }

        @Override
        public List<Locale> getAvailableLocales() {
            return new ArrayList<>(List.of(Locale.FRANCE));
        }
    }

    @Test
    @DisplayName("realmId defaults to the class simple name")
    void realmIdDefaultsToSimpleName() {
        assertEquals("T10", Definitions.idOf(T10.class));
        assertEquals("T11", Definitions.idOf(T11.class));
    }

    @Test
    @DisplayName("Two realm classes never share a realmId")
    void distinctClassesHaveDistinctIds() {
        assertNotEquals(Definitions.idOf(T10.class), Definitions.idOf(T11.class));
    }

    @Test
    @DisplayName("Instances are cached, not rebuilt on each lookup")
    void instancesAreCached() {
        // AppConfig.getRealmId() calls this on every access rather than storing the id, so a
        // non-cached implementation would reflectively instantiate a realm class per call.
        assertSame(Definitions.of(T11.class), Definitions.of(T11.class));
    }

    @Test
    @DisplayName("A realmId collision fails loudly instead of silently merging two realms")
    void collisionIsRejected() {
        assertEquals("id-en-collision", Definitions.idOf(Colliding.class));

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> Definitions.idOf(AlsoColliding.class));

        assertTrue(failure.getMessage().contains("Collision"),
                "Le message doit nommer explicitement la collision : " + failure.getMessage());
        assertTrue(failure.getMessage().contains("id-en-collision"),
                "Le message doit citer l'identifiant fautif");
    }

    @Test
    @DisplayName("A blank realmId is rejected")
    void blankRealmIdIsRejected() {
        // An empty id would collapse into the DEFAULT_REALM fallback inside SecurityContext,
        // quietly mixing this realm's sessions with another's.
        assertThrows(IllegalStateException.class, () -> Definitions.idOf(BlankId.class));
    }
}
