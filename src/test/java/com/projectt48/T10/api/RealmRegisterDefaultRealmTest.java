package com.projectt48.T10.api;

import com.projectt48.T10.interfaces.FullRealmDefinition;
import com.projectt48.T10.records.T10DbTargets;
import com.projectt48.T10.realm.T20;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** application() and databases() are said once for the application: by its default realm. */
@Tag("platform")
class RealmRegisterDefaultRealmTest {

    public static final class NamesTheApplication implements FullRealmDefinition {
        @Override
        public String application() {
            return "boutique";
        }
    }

    public static final class PlacesTheDatabases implements FullRealmDefinition {
        @Override
        public T10DbTargets databases() {
            return T10DbTargets.none();
        }
    }

    @AfterEach
    void forgetWhatTheseTestsDeclared() {
        RealmRegister.takeFromDefaultRealm(new T20());
    }

    @Test
    @DisplayName("A realm other than the default one cannot name the application")
    void anotherRealmCannotNameTheApplication() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new RealmRegister().realm(NamesTheApplication.class).register());
        assertTrue(refused.getMessage().contains("application()"));
    }

    @Test
    @DisplayName("A realm other than the default one cannot place the databases")
    void anotherRealmCannotPlaceTheDatabases() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new RealmRegister().realm(PlacesTheDatabases.class).register());
        assertTrue(refused.getMessage().contains("databases()"));
    }

    @Test
    @DisplayName("What the default realm declares is what T10 reads, a blank name being none")
    void defaultRealmDeclarationsAreTaken() {
        T10DbTargets targets = new T10DbTargets(null, null, null);
        RealmRegister.takeFromDefaultRealm(new T20() {
            @Override
            public String application() {
                return "  boutique ";
            }

            @Override
            public T10DbTargets databases() {
                return targets;
            }
        });
        assertEquals("boutique", RealmRegister.getApplicationName());
        assertEquals(targets, RealmRegister.getDbTargets());

        RealmRegisterTesting.application("  ");
        assertNull(RealmRegister.getApplicationName());
    }
}
