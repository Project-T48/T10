package com.projectt48.T10.functions;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a database target saved from the panel may carry. */
@Tag("platform")
class DbTargetRulesTest {

    private static DbConfig postgres(String host) {
        return DbConfig.update(DatabaseType.POSTGRESQL_REMOTE, host, 5432, "t10", "secret", 2, 10, 30_000L);
    }

    @Test
    @DisplayName("A host is a host name or an IP address, and nothing more")
    void hosts() {
        for (String valid : List.of("localhost", "db.interne", "db-1.example.com", "10.0.0.5", "[::1]", "[2001:db8::1]")) {
            assertTrue(DbTargetRules.isValidHost(valid), valid);
        }
        for (String invalid : Arrays.asList(null, "", " ", "db.test/evil", "db:5432", "host?socketFactory=x",
                "host;INIT=RUNSCRIPT FROM 'x'", "-db", "a b", "[::1]/x", "db.")) {
            assertFalse(DbTargetRules.isValidHost(invalid), String.valueOf(invalid));
        }
    }

    @Test
    @DisplayName("PostgreSQL keeps TLS and timeouts, never a class to load or a file to write")
    void postgresParameters() {
        Map<String, String> parameters = new LinkedHashMap<>();
        parameters.put("sslmode", "verify-full");
        parameters.put("connectTimeout", "5");
        parameters.put("socketFactory", "org.exemple.Usine");
        parameters.put("sslfactory", "org.exemple.Usine");
        parameters.put("loggerFile", "C:/temp/pg.log");
        parameters.put("authenticationPluginClassName", "org.exemple.Greffon");

        assertEquals(Set.of("socketFactory", "sslfactory", "loggerFile", "authenticationPluginClassName"),
                DbTargetRules.refusedParameters(DatabaseType.POSTGRESQL_REMOTE, parameters));
    }

    @Test
    @DisplayName("An H2 server takes no setting from the panel: INIT runs SQL")
    void h2Parameters() {
        assertEquals(Set.of("INIT"), DbTargetRules.refusedParameters(DatabaseType.H2_REMOTE, Map.of("INIT", "RUNSCRIPT FROM 'x'")));
        // Ignored for a local H2 anyway (DbManager): nothing to refuse.
        assertEquals(Set.of(), DbTargetRules.refusedParameters(DatabaseType.H2_LOCAL, Map.of("INIT", "x")));
    }

    @Test
    @DisplayName("A refused target says what is refused; an ordinary one passes")
    void requireAllowed() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DbTargetRules.requireAllowed(postgres("db.test").withParameter("socketFactory", "x")));
        assertTrue(refused.getMessage().contains("socketFactory"), refused.getMessage());

        assertThrows(IllegalArgumentException.class, () -> DbTargetRules.requireAllowed(
                DbConfig.update(DatabaseType.H2_REMOTE, "db.test/x", 9092, "sa", "", 2, 10, 30_000L)));
        assertDoesNotThrow(() -> DbTargetRules.requireAllowed(postgres("db.test").withParameter("sslmode", "verify-full")));
        assertDoesNotThrow(() -> DbTargetRules.requireAllowed(DbConfig.h2Local()));
    }

    @Test
    @DisplayName("A database name and a schema: nothing that could change the URL or escape the quotes")
    void databaseAndSchema() {
        assertDoesNotThrow(() -> DbTargetRules.requireAllowed(postgres("db.test").withDatabase("t10_prod").withSchema("accounts")));
        // Blank: T10's default.
        assertDoesNotThrow(() -> DbTargetRules.requireAllowed(postgres("db.test").withDatabase("").withSchema(" ")));

        assertThrows(IllegalArgumentException.class,
                () -> DbTargetRules.requireAllowed(postgres("db.test").withDatabase("t10?sslmode=disable")));
        assertThrows(IllegalArgumentException.class,
                () -> DbTargetRules.requireAllowed(postgres("db.test").withSchema("Accounts")));
        assertThrows(IllegalArgumentException.class,
                () -> DbTargetRules.requireAllowed(postgres("db.test").withSchema("x\"; DROP SCHEMA public; --")));
    }

    @Test
    @DisplayName("The connection test refuses the same targets, before connecting to anything")
    void testerRefusesBeforeConnecting() {
        DbConnectivityTester.Result parameter = DbConnectivityTester.testPostgres("db.test", 5432, "dbConfiguration",
                "t10", "x", Map.of("socketFactory", "x"));
        assertFalse(parameter.success());
        assertTrue(parameter.message().contains("not allowed"), parameter.message());

        DbConnectivityTester.Result host = DbConnectivityTester.testH2Remote("db.test/x;INIT=x", 9092, "dbConfiguration",
                "sa", "", Map.of());
        assertFalse(host.success());
        assertTrue(host.message().startsWith("Invalid host"), host.message());
    }

    @Test
    @DisplayName("A failed connection says what kind of failure, not what the other end answered")
    void failureKinds() {
        assertTrue(DbConnectivityTester.failureKind("28P01").contains("authentication"));
        assertTrue(DbConnectivityTester.failureKind("08001").contains("unreachable"));
        assertEquals("Connection failed.", DbConnectivityTester.failureKind(null));
    }

    @Test
    @DisplayName("A name is held to 63 characters, the instance's prefix included — and the refusal says so")
    void nameLength() {
        assertEquals(63 - "test_".length(), DbTargetRules.lengthAfterPrefix());
        String longest = "test_" + "a".repeat(DbTargetRules.lengthAfterPrefix());
        DbConfig postgres = DbConfig.update(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432, "u", "p", 1, 5, 30_000L);
        assertDoesNotThrow(() -> DbTargetRules.requireAllowed(postgres.withSchema(longest)));

        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> DbTargetRules.requireAllowed(postgres.withSchema(longest + "a")));
        assertTrue(refused.getMessage().contains("at most 63") && refused.getMessage().contains("prefix"),
                refused.getMessage());
    }
}
