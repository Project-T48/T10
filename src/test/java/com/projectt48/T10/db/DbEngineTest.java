package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The header an export carries to say which engines it suits, and the engine a database type runs on. */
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
    void headerIsStable() {
        assertEquals("h2-postgres", DbEngine.names(EnumSet.of(DbEngine.POSTGRES, DbEngine.H2)));
        assertEquals("-- T10 moteurs : h2\n", DbEngine.header(EnumSet.of(DbEngine.H2)));
        assertEquals("-- T10 moteurs : h2-postgres\n", DbEngine.header(EnumSet.allOf(DbEngine.class)));
    }

    @Test
    @DisplayName("An export suits at least one engine")
    void headerNeedsAnEngine() {
        assertThrows(IllegalArgumentException.class, () -> DbEngine.names(Set.of()));
    }

    @Test
    @DisplayName("What a header names is read back, wherever the line is in the file")
    void headerIsReadBack() {
        String content = "-- T10 data export.\n-- T10 base : accounts\n-- T10 moteurs : h2-postgres\nBEGIN;\n";

        assertEquals(Optional.of(EnumSet.allOf(DbEngine.class)), DbEngine.declaredBy(content));
        assertEquals(Optional.of(EnumSet.of(DbEngine.POSTGRES)), DbEngine.declaredBy("-- T10 moteurs : postgres\n"));
    }

    @Test
    @DisplayName("A file without the header says nothing about its engines: it is not guessed")
    void noHeaderIsEmpty() {
        assertTrue(DbEngine.declaredBy("-- T10 base : accounts\nBEGIN;\nCOMMIT;\n").isEmpty());
        // Not a header: the line must start with the text, and name its engines alone.
        assertTrue(DbEngine.declaredBy("  -- T10 moteurs : h2\n").isEmpty());
        assertTrue(DbEngine.declaredBy("INSERT INTO t VALUES ('-- T10 moteurs : h2');\n").isEmpty());
    }

    @Test
    @DisplayName("An engine this T10 does not know means a newer export: refused, not ignored")
    void unknownEngineIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> DbEngine.declaredBy("-- T10 moteurs : h2-oracle\n"));

        assertTrue(refused.getMessage().contains("oracle"), refused.getMessage());
        assertTrue(refused.getMessage().contains("newer version"), refused.getMessage());
    }
}
