package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engines an export's header names, and the engine a database type runs on. */
@Tag("platform")
class DbEngineTest {

    @Test
    @DisplayName("A PostgreSQL target runs on PostgreSQL; every other type, local or server, runs on H2")
    void typesMapToTheirEngine() {
        assertEquals(DbEngine.POSTGRES, DbEngine.of(DatabaseType.POSTGRESQL_REMOTE));
        assertEquals(DbEngine.H2, DbEngine.of(DatabaseType.H2_LOCAL));
        assertEquals(DbEngine.H2, DbEngine.of(DatabaseType.H2_REMOTE));
    }

    @Test
    @DisplayName("The header names the engines in a fixed order, whatever order they were given in")
    void namesAreStable() {
        assertEquals("h2-postgres", DbEngine.names(EnumSet.of(DbEngine.POSTGRES, DbEngine.H2)));
        assertEquals("h2", DbEngine.names(EnumSet.of(DbEngine.H2)));
    }

    @Test
    @DisplayName("An export suits at least one engine")
    void namesNeedAnEngine() {
        assertThrows(IllegalArgumentException.class, () -> DbEngine.names(Set.of()));
    }

    @Test
    @DisplayName("What a header names is read back")
    void namesAreReadBack() {
        assertEquals(EnumSet.allOf(DbEngine.class), DbEngine.parse("h2-postgres"));
        assertEquals(EnumSet.of(DbEngine.POSTGRES), DbEngine.parse("postgres"));
    }

    @Test
    @DisplayName("An engine this T10 does not know means a newer export: refused, not ignored")
    void unknownEngineIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> DbEngine.parse("h2-oracle"));

        assertTrue(refused.getMessage().contains("oracle"), refused.getMessage());
        assertTrue(refused.getMessage().contains("newer version"), refused.getMessage());
    }
}
