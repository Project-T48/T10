package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;
import com.projectt48.T10.testing.T10TestInstance;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * On a server, a name of this instance begins with it (docs/PLAN-STRUCTURE-BASES.md, decision 47):
 * the schema on PostgreSQL, the database on an H2 server — the prefix added when it lacks it, refused
 * where T10 cannot add it.
 */
@Tag("platform")
class InstanceNamesTest {

    private static final DbConfig POSTGRES = DbConfig.remote(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432,
            "t10_user", "secret", 1, 5, 30_000L);
    private static final DbConfig H2_SERVER = DbConfig.remote(DatabaseType.H2_REMOTE, "db.test", 9092,
            "t10_user", "secret", 1, 5, 30_000L);

    @Test
    @DisplayName("On PostgreSQL the schema is prefixed — blank, given, or given with its prefix — the database left as it is")
    void postgresSchemaIsPrefixed() {
        DbStore accounts = T10Databases.ACCOUNTS;

        DbConfig blank = DbManager.withInstanceNames(accounts, POSTGRES);
        assertEquals("test_accounts", blank.schema());
        assertNull(blank.database(), "The database stays T10's default, t10");
        assertEquals("test_comptes", DbManager.withInstanceNames(accounts, POSTGRES.withSchema("comptes")).schema());
        assertEquals("test_comptes", DbManager.withInstanceNames(accounts, POSTGRES.withSchema("test_comptes")).schema(),
                "Never prefixed twice");
        assertEquals("t10g", DbManager.withInstanceNames(accounts, POSTGRES.withDatabase("t10g")).database());
    }

    @Test
    @DisplayName("On an H2 server the database is prefixed; T10's local file needs no prefix")
    void h2ServerDatabaseIsPrefixed() {
        assertEquals("test_vault", DbManager.withInstanceNames(T10Databases.VAULT, H2_SERVER).database());
        assertEquals("test_coffre", DbManager.withInstanceNames(T10Databases.VAULT, H2_SERVER.withDatabase("coffre")).database());
        DbConfig local = DbConfig.h2Local();
        assertSame(local, DbManager.withInstanceNames(T10Databases.VAULT, local));
        assertNull(DbManager.prefixProblem(T10Databases.VAULT, local));
    }

    @Test
    @DisplayName("A server name without the prefix is said, with the name it should have")
    void nameWithoutPrefixIsSaid() {
        String problem = DbManager.prefixProblem(T10Databases.CONFIGURATION, POSTGRES.withSchema("configuration"));

        assertNotNull(problem);
        assertTrue(problem.contains("schema configuration") && problem.contains("test_configuration"), problem);
        assertNull(DbManager.prefixProblem(T10Databases.CONFIGURATION, POSTGRES.withSchema("test_configuration")));
        assertTrue(T10Instance.isPrefixed("TEST_CONFIGURATION"), "Whatever its case: H2 folds names up");
        assertTrue(DbManager.prefixProblem(T10Databases.CONFIGURATION, H2_SERVER).contains("database configuration"));
    }

    @Test
    @DisplayName("A pool of the application working outside a schema of this instance is refused at its first use")
    void suppliedPoolWithoutPrefixIsRefused() {
        JdbcDataSource publicSchema = new JdbcDataSource();
        publicSchema.setURL("jdbc:h2:mem:t10-public-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        DbManager refused = DbManager.decidedAtFirstUse(T10Databases.ACCOUNTS, () -> DbTarget.of(publicSchema));

        IllegalStateException failure = assertThrows(IllegalStateException.class, refused::getConnection);

        assertTrue(failure.getMessage().contains("schema PUBLIC") && failure.getMessage().contains("test_"),
                failure.getMessage());

        JdbcDataSource prefixed = new JdbcDataSource();
        prefixed.setURL(T10TestInstance.h2MemoryUrl("t10-prefixed-" + UUID.randomUUID(), "accounts"));
        DbManager accepted = DbManager.decidedAtFirstUse(T10Databases.ACCOUNTS, () -> DbTarget.of(prefixed));
        assertDoesNotThrow(() -> accepted.getConnection().close(), "A pool in test_accounts is taken");
    }

    @Test
    @DisplayName("A pool working in no schema is told so, never « schema null »")
    void poolWithoutSchemaIsExplained() {
        String problem = DbManager.suppliedPrefixProblem(T10Databases.ACCOUNTS, null);
        assertNotNull(problem);
        assertTrue(problem.contains("no schema") && problem.contains("does not exist"), problem);
        assertTrue(!problem.contains("schema null"), problem);
        assertTrue(problem.contains("test_accounts"), "It names what to create: " + problem);
    }
}
