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
        return DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE, host, 5432, user, password, 2, 10, 30_000L);
    }

    private static DbIdentity accounts(DbConfig config) {
        return DbManager.identityOf(T10Databases.ACCOUNTS, config);
    }

    private static DbIdentity vault(DbConfig config) {
        return DbManager.identityOf(T10Databases.VAULT, config);
    }

    @Test
    @DisplayName("Three machines, three logins, three passwords: accepted")
    void separateTargetsAreAccepted() {
        DbSeparation separation = new DbSeparation();

        assertDoesNotThrow(() -> {
            separation.check(T10Databases.ACCOUNTS, accounts(postgres("pg1.test", "t10_accounts", "a")));
            separation.check(T10Databases.VAULT, vault(postgres("pg2.test", "t10_vault", "b")));
            separation.check(T10Databases.CONFIGURATION,
                    DbManager.identityOf(T10Databases.CONFIGURATION, postgres("pg3.test", "t10_configuration", "c")));
        });
    }

    @Test
    @DisplayName("One server, one database, a schema and a login each: accepted")
    void oneServerSeparateLoginsAreAccepted() {
        // Each store's schema defaults to its own name: accounts, vault.
        assertNull(DbSeparation.conflict(accounts(postgres("pg.test", "t10_accounts", "a")),
                vault(postgres("pg.test", "t10_vault", "b"))));
    }

    @Test
    @DisplayName("The same login on the same server is refused, even in another schema")
    void sameLoginIsRefused() {
        String conflict = DbSeparation.conflict(accounts(postgres("pg.test", "t10", "a")),
                vault(postgres("pg.test", "t10", "b")));

        assertNotNull(conflict);
        assertTrue(conflict.contains("account"), conflict);
    }

    @Test
    @DisplayName("The same place is refused, whoever connects")
    void samePlaceIsRefused() {
        DbConfig shared = postgres("pg.test", "t10_accounts", "a").withSchema("t10");

        assertNotNull(DbSeparation.conflict(accounts(shared),
                vault(postgres("pg.test", "t10_vault", "b").withSchema("t10"))));
    }

    @Test
    @DisplayName("The same password is refused, even on two machines")
    void samePasswordIsRefused() {
        String conflict = DbSeparation.conflict(accounts(postgres("pg1.test", "t10_accounts", "secret")),
                vault(postgres("pg2.test", "t10_vault", "secret")));

        assertNotNull(conflict);
        assertTrue(conflict.contains("password"), conflict);
    }

    @Test
    @DisplayName("A refused database is not recorded, and the refusal names both")
    void refusalNamesBoth() {
        DbSeparation separation = new DbSeparation();
        separation.check(T10Databases.ACCOUNTS, accounts(postgres("pg.test", "t10", "a")));

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> separation.check(T10Databases.VAULT, vault(postgres("pg.test", "t10", "b"))));

        assertTrue(refused.getMessage().contains("accounts") && refused.getMessage().contains("vault"),
                refused.getMessage());
        assertDoesNotThrow(() -> separation.check(T10Databases.ACCOUNTS, accounts(postgres("pg.test", "t10", "a"))),
                "A database is compared with the others, not with itself");
    }
}
