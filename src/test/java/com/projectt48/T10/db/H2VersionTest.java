package com.projectt48.T10.db;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The H2 versions that lose committed writes, told apart from the others — T10's own among those. */
@Tag("database")
class H2VersionTest {

    @Test
    @DisplayName("2.5 is told, the versions around it are not, and T10 itself is not built on it")
    void onlyTheFaultyVersionsAreTold() throws SQLException {
        assertTrue(DbManager.losesWrites("2.5.250 (2026-08-20)"));
        assertTrue(DbManager.losesWrites("2.5.252 (2026-10-02)"));
        assertFalse(DbManager.losesWrites("2.4.240 (2025-09-22)"));
        assertFalse(DbManager.losesWrites("2.6.260 (2026-12-01)"));
        assertFalse(DbManager.losesWrites(null));
        try (var connection = java.sql.DriverManager.getConnection("jdbc:h2:mem:version")) {
            assertFalse(DbManager.losesWrites(connection.getMetaData().getDatabaseProductVersion()));
        }
    }
}
