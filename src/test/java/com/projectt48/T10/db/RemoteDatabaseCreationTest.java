package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.records.DbConfig;
import org.h2.tools.Server;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A server target whose database name and schema are left empty: the defaults are tried — created
 * where the server allows it — and a refusal is said as what it is.
 */
@Tag("platform")
class RemoteDatabaseCreationTest {

    @TempDir
    Path baseDir;

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private Server h2Server(boolean mayCreate) throws SQLException, IOException {
        String[] withCreation = {"-tcpPort", String.valueOf(freePort()), "-baseDir", baseDir.toString(), "-ifNotExists"};
        String[] withoutCreation = {"-tcpPort", String.valueOf(freePort()), "-baseDir", baseDir.toString()};
        return Server.createTcpServer(mayCreate ? withCreation : withoutCreation).start();
    }

    private static DbConfig h2Remote(Server server) {
        return DbConfig.update(DatabaseType.H2_REMOTE, "127.0.0.1", server.getPort(), "sa", "", 1, 5, 10_000L);
    }

    private static boolean schemaHasTable(DbManager manager, String schema, String table) throws SQLException {
        try (Connection connection = manager.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            for (String candidate : new String[]{table, table.toUpperCase()}) {
                try (ResultSet tables = metaData.getTables(null, schema, candidate, new String[]{"TABLE"})) {
                    if (tables.next()) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @Test
    @DisplayName("Empty name and schema on an H2 server that may create: the database (prefixed) and the schema are made, then the tables")
    void emptyFieldsAreCreatedWhereTheServerAllows() throws Exception {
        Server server = h2Server(true);
        try {
            DbManager manager = new DbManager(T10Databases.VAULT, DbManager.withInstanceNames(T10Databases.VAULT, h2Remote(server)));

            // The vault is opened on the database named after it with this instance's prefix, in the schema named after it.
            assertTrue(schemaHasTable(manager, "vault", "confEncryptKeyVault"));
            assertTrue(baseDir.resolve("test_vault.mv.db").toFile().exists(), "The server made the database file");
            manager.close();
        } finally {
            server.stop();
        }
    }

    @Test
    @DisplayName("An H2 server that does not create databases: said as that, with what to do — not as a schema")
    void h2ServerWithoutCreationIsToldAsSuch() throws Exception {
        Server server = h2Server(false);
        try {
            DbManager manager = new DbManager(T10Databases.VAULT, DbManager.withInstanceNames(T10Databases.VAULT, h2Remote(server)));

            IllegalStateException refused = assertThrows(IllegalStateException.class, manager::getConnection);

            assertTrue(refused.getMessage().contains("'test_vault'") && refused.getMessage().contains("-ifNotExists"),
                    refused.getMessage());
            assertFalse(refused.getMessage().contains("Schema"), "Not a schema that cannot be created");
        } finally {
            server.stop();
        }
    }

    @Test
    @DisplayName("The panel's test says the same of an H2 server that does not create, and connects to one that does")
    void testerOnH2() throws Exception {
        Server closed = h2Server(false);
        try {
            DbConnectivityTester.Result result = DbConnectivityTester.testH2Remote("127.0.0.1", closed.getPort(),
                    "vault", "sa", "", Map.of());

            assertFalse(result.success());
            assertTrue(result.message().contains("-ifNotExists"), result.message());
        } finally {
            closed.stop();
        }
        Server open = h2Server(true);
        try {
            assertTrue(DbConnectivityTester.testH2Remote("127.0.0.1", open.getPort(), "vault", "sa", "", Map.of()).success());
        } finally {
            open.stop();
        }
    }

    @Test
    @DisplayName("Missing database: recognised by its SQL state, however deep it is wrapped")
    void missingDatabaseIsRecognised() {
        assertTrue(PostgresDatabases.isMissing(new SQLException("no such database", "3D000")));
        assertTrue(PostgresDatabases.isMissing(new RuntimeException(new SQLException("no such database", "3D000"))));
        assertFalse(PostgresDatabases.isMissing(new SQLException("login refused", "28P01")));
        assertFalse(PostgresDatabases.isMissing(new SQLException("no state")));
        assertFalse(PostgresDatabases.isMissing(null));
    }

    @Test
    @DisplayName("A name that could end the statement is refused before any connection")
    void unsafeNameIsRefused() {
        Properties properties = new Properties();
        for (String name : new String[]{"t10\"; DROP DATABASE postgres; --", "", "a b", "x".repeat(64)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> PostgresDatabases.create("127.0.0.1", 1, name, properties), name);
        }
    }

    @Test
    @DisplayName("Creation that cannot be done says so and what to do; the test says the same without creating")
    void creationThatCannotBeDone() {
        // Nothing listens on port 1: no maintenance database answers, as for an account kept out of them.
        Properties properties = new Properties();
        properties.setProperty("user", "t10");
        properties.setProperty("password", "x");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PostgresDatabases.create("127.0.0.1", 1, "t10", properties));
        assertTrue(refused.getMessage().contains("'t10' cannot be created") && refused.getMessage().contains("CREATEDB"),
                refused.getMessage());
        assertNotNull(refused.getCause());

        String why = PostgresDatabases.whyNotCreatable("127.0.0.1", 1, properties);
        assertNotNull(why);
        assertTrue(why.contains("no maintenance database answered"), why);
    }

    @Test
    @DisplayName("An absent PostgreSQL server is still told as unreachable by the panel's test, not as a missing database")
    void absentServerIsNotAMissingDatabase() {
        DbConnectivityTester.Result result = DbConnectivityTester.testPostgres("127.0.0.1", 1, "t10", "t10", "x", Map.of());

        assertFalse(result.success());
        assertTrue(result.message().contains("unreachable"), result.message());
        assertEquals(false, result.message().contains("CREATEDB"));
    }
}
