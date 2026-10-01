package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T10's databases kept apart: one place, one login, one password each — one leaked credential must
 * never open two of them.
 */
@Tag("platform")
class DbSeparationTest {

    private static DbConfig postgres(String host, String user, String password) {
        return DbConfig.update(DatabaseType.POSTGRESQL_REMOTE, host, 5432, user, password, 2, 10, 30_000L);
    }

    private static DbIdentity comptes(DbConfig config) {
        return DbManager.identityOf(T10Databases.COMPTES, config);
    }

    private static DbIdentity coffre(DbConfig config) {
        return DbManager.identityOf(T10Databases.COFFRE, config);
    }

    @Test
    @DisplayName("Three machines, three logins, three passwords: accepted")
    void separateTargetsAreAccepted() {
        DbSeparation separation = new DbSeparation();

        assertDoesNotThrow(() -> {
            separation.check(T10Databases.COMPTES, comptes(postgres("pg1.test", "t10_comptes", "a")));
            separation.check(T10Databases.COFFRE, coffre(postgres("pg2.test", "t10_coffre", "b")));
            separation.check(T10Databases.CONFIGURATION,
                    DbManager.identityOf(T10Databases.CONFIGURATION, postgres("pg3.test", "t10_configuration", "c")));
        });
    }

    @Test
    @DisplayName("One server, one database, a schema and a login each: accepted")
    void oneServerSeparateLoginsAreAccepted() {
        // Each store's schema defaults to its own name: comptes, coffre.
        assertNull(DbSeparation.conflict(comptes(postgres("pg.test", "t10_comptes", "a")),
                coffre(postgres("pg.test", "t10_coffre", "b"))));
    }

    @Test
    @DisplayName("The same login on the same server is refused, even in another schema")
    void sameLoginIsRefused() {
        String conflict = DbSeparation.conflict(comptes(postgres("pg.test", "t10", "a")),
                coffre(postgres("pg.test", "t10", "b")));

        assertNotNull(conflict);
        assertTrue(conflict.contains("compte"), conflict);
    }

    @Test
    @DisplayName("The same place is refused, whoever connects")
    void samePlaceIsRefused() {
        DbConfig shared = postgres("pg.test", "t10_comptes", "a").withSchema("t10");

        assertNotNull(DbSeparation.conflict(comptes(shared),
                coffre(postgres("pg.test", "t10_coffre", "b").withSchema("t10"))));
    }

    @Test
    @DisplayName("The same password is refused, even on two machines")
    void samePasswordIsRefused() {
        String conflict = DbSeparation.conflict(comptes(postgres("pg1.test", "t10_comptes", "secret")),
                coffre(postgres("pg2.test", "t10_coffre", "secret")));

        assertNotNull(conflict);
        assertTrue(conflict.contains("mot de passe"), conflict);
    }

    @Test
    @DisplayName("A refused database is not recorded, and the refusal names both")
    void refusalNamesBoth() {
        DbSeparation separation = new DbSeparation();
        separation.check(T10Databases.COMPTES, comptes(postgres("pg.test", "t10", "a")));

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> separation.check(T10Databases.COFFRE, coffre(postgres("pg.test", "t10", "b"))));

        assertTrue(refused.getMessage().contains("comptes") && refused.getMessage().contains("coffre"),
                refused.getMessage());
        assertDoesNotThrow(() -> separation.check(T10Databases.COMPTES, comptes(postgres("pg.test", "t10", "a"))),
                "Une base se compare aux autres, pas à elle-même");
    }
}
