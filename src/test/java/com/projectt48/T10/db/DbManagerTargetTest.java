package com.projectt48.T10.db;

import com.projectt48.T10.records.DbTarget;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import javax.sql.DataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where T10's database comes from: decided at first use and, when the application supplies it,
 * migrated without trampling the application's own history — and never closed by T10.
 */
@Tag("platform")
class DbManagerTargetTest {

    private static String freshH2Url() {
        return "jdbc:h2:mem:t10-target-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1";
    }

    private static JdbcDataSource freshH2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(freshH2Url());
        dataSource.setUser("sa");
        return dataSource;
    }

    /** As stored: H2 folds T10's unquoted names to upper case, Flyway quotes its table as given. */
    private static boolean tableExists(DataSource dataSource, String name) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metaData = connection.getMetaData();
            for (String candidate : new String[]{name, name.toUpperCase()}) {
                try (ResultSet tables = metaData.getTables(null, null, candidate, new String[]{"TABLE"})) {
                    if (tables.next()) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    @Test
    @DisplayName("The database is chosen when first used, not when the manager is built")
    void targetIsDecidedAtFirstUse() throws SQLException {
        // Under Quarkus the manager is built before the application calls databases(...).
        AtomicInteger asked = new AtomicInteger();
        DataSource supplied = freshH2();
        DbManager manager = DbManager.decidedAtFirstUse(T10Databases.ACCOUNTS, () -> {
            asked.incrementAndGet();
            return DbTarget.of(supplied);
        });

        assertEquals(0, asked.get(), "La cible ne doit pas être demandée à la construction");
        assertFalse(manager.isResolved());

        manager.getConnection().close();
        manager.getConnection().close();

        assertEquals(1, asked.get(), "Décidée une fois, à la première utilisation");
        assertTrue(manager.isSuppliedByApplication());
        assertTrue(manager.describedConfig().isEmpty(), "Une base fournie n'a pas de description");
    }

    @Test
    @DisplayName("A supplied database gets T10's schema next to the application's, with its own history table")
    void suppliedDatabaseIsMigratedIntoItsOwnHistory() throws SQLException {
        DataSource supplied = freshH2();
        // The application was here first: its tables, and a Flyway history of its own.
        try (Connection connection = supplied.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE app_invoice (id INT PRIMARY KEY)");
            statement.execute("CREATE TABLE \"flyway_schema_history\" (installed_rank INT PRIMARY KEY)");
        }

        new DbManager(T10Databases.ACCOUNTS, supplied).getConnection().close();

        assertTrue(tableExists(supplied, "confUser"), "Le schéma de T10 doit être créé malgré les tables de l'application");
        assertTrue(tableExists(supplied, T10Databases.ACCOUNTS.historyTable()), "Historique de T10 dans sa table dédiée");
        try (Connection connection = supplied.getConnection(); Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM \"flyway_schema_history\"")) {
            count.next();
            assertEquals(0, count.getInt(1), "L'historique de l'application ne doit pas être touché");
        }
    }

    @Test
    @DisplayName("Data left without its history (the single database of a T10 before its three) is refused")
    void dataWithoutItsHistoryIsRefused() throws SQLException {
        // No migration from the single database (the plan's decision): opening over it would mix
        // two models, so it is said rather than used.
        DataSource supplied = freshH2();
        try (Connection connection = supplied.getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE confUser (id INT PRIMARY KEY)");
        }

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new DbManager(T10Databases.ACCOUNTS, supplied).getConnection());

        assertTrue(refused.getMessage().contains("ancienne base unique"), refused.getMessage());
        assertFalse(tableExists(supplied, T10Databases.ACCOUNTS.historyTable()), "Rien n'est écrit par-dessus");
    }

    @Test
    @DisplayName("Outside a set (no DbSeparation), databases on one pool each keep their own history")
    void storesKeepTheirOwnHistory() throws SQLException {
        DataSource supplied = freshH2();

        for (DbStore store : List.of(T10Databases.ACCOUNTS, T10Databases.VAULT, T10Databases.CONFIGURATION)) {
            new DbManager(store, supplied).getConnection().close();
        }

        for (DbStore store : List.of(T10Databases.ACCOUNTS, T10Databases.VAULT, T10Databases.CONFIGURATION)) {
            assertTrue(tableExists(supplied, store.historyTable()), "Historique de " + store.name());
            for (String table : store.tables()) {
                assertTrue(tableExists(supplied, table), table + " (" + store.name() + ")");
            }
        }
    }

    @Test
    @DisplayName("Two databases of one set on the same supplied pool: the second is refused, nothing written")
    void oneSetRefusesASharedPool() throws SQLException {
        DataSource supplied = freshH2();
        T10Databases databases = T10Databases.decidedAtFirstUse(store -> DbTarget.of(supplied));

        databases.accounts().getConnection().close();
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> databases.vault().getConnection());

        assertTrue(refused.getMessage().contains("vault") && refused.getMessage().contains("accounts"),
                refused.getMessage());
        assertFalse(tableExists(supplied, T10Databases.VAULT.historyTable()), "Le coffre n'est pas créé à côté");
    }

    @Test
    @DisplayName("A schema already there is found, by its exact name, before any attempt to create it")
    void existingSchemaIsFound() throws SQLException {
        // PostgreSQL checks the right to create before IF NOT EXISTS: a login given its own schema,
        // without that right, must not be asked to create it.
        try (Connection connection = freshH2().getConnection(); Statement statement = connection.createStatement()) {
            statement.execute("CREATE SCHEMA \"accounts\"");

            assertTrue(DbManager.schemaExists(connection, "accounts"));
            assertFalse(DbManager.schemaExists(connection, "vault"));
            assertFalse(DbManager.schemaExists(connection, "account"), "Le nom exact, pas un motif");
        }
    }

    @Test
    @DisplayName("An unreachable server is an outage, said as one; the target is not asked again, and is told without opening")
    void unreachableServerIsAnOutage() {
        // Nothing listens on port 1: the connection is refused, as from a server that is down.
        com.projectt48.T10.records.DbConfig unreachable = com.projectt48.T10.records.DbConfig.update(
                        com.projectt48.T10.enums.DatabaseType.POSTGRESQL_REMOTE, "127.0.0.1", 1, "t10_vault", "x", 0, 1, 10_000L)
                .withParameter("connectTimeout", "2");
        AtomicInteger asked = new AtomicInteger();
        DbManager manager = DbManager.decidedAtFirstUse(T10Databases.VAULT, () -> {
            asked.incrementAndGet();
            return new DbTarget(unreachable);
        });

        // What the screen that changes a target shows, the database being down.
        assertEquals(java.util.Optional.of(unreachable), manager.describedConfig());
        assertFalse(manager.isSuppliedByApplication());
        assertTrue(manager.isPostgreSql());

        com.projectt48.T10.interfaces.DatabaseAccessException outage = assertThrows(
                com.projectt48.T10.interfaces.DatabaseAccessException.class, manager::getConnection);
        assertTrue(outage.getMessage().contains("vault") && outage.getMessage().contains("injoignable"), outage.getMessage());
        assertFalse(outage.getMessage().contains("Créez-le"), "Un serveur absent n'est pas un droit manquant");

        // Tried again at the next call, on the same target: one saved meanwhile waits for the
        // restart.
        assertThrows(com.projectt48.T10.interfaces.DatabaseAccessException.class, manager::getConnection);
        assertEquals(1, asked.get());
    }

    @Test
    @DisplayName("After an opening failed as an outage, the next calls are told so without trying again for a short rest; then it opens")
    void outageRestsThenOpens() throws SQLException {
        JdbcDataSource real = freshH2();
        AtomicInteger tries = new AtomicInteger();
        AtomicBoolean down = new AtomicBoolean(true);
        DataSource switchable = proxy(DataSource.class, (self, method, args) -> {
            if (method.getName().equals("getConnection")) {
                tries.incrementAndGet();
                if (down.get()) {
                    throw new SQLException("Connexion refusée (essai)", "08001");
                }
            }
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
        DbManager manager = new DbManager(T10Databases.ACCOUNTS, switchable);

        assertThrows(com.projectt48.T10.interfaces.DatabaseAccessException.class, manager::getConnection);
        int afterTheFirst = tries.get();

        // Back up, but the rest is not over: the same outage, and nothing tried.
        down.set(false);
        com.projectt48.T10.interfaces.DatabaseAccessException resting = assertThrows(
                com.projectt48.T10.interfaces.DatabaseAccessException.class, manager::getConnection);
        assertTrue(resting.getMessage().contains("injoignable"), resting.getMessage());
        assertEquals(afterTheFirst, tries.get(), "Pendant le repos, la base n'est pas retentée");

        manager.setOutageRestMillis(0);
        try (Connection connection = manager.getConnection()) {
            assertTrue(connection.isValid(2));
        }
        assertTrue(tries.get() > afterTheFirst);
    }

    @Test
    @DisplayName("A supplied pool that refuses connections is an outage too")
    void suppliedPoolDownIsAnOutage() {
        DataSource down = proxy(DataSource.class, (self, method, args) -> switch (method.getName()) {
            case "getConnection" -> throw new SQLException("Connexion refusée (essai)", "08001");
            default -> unsupported(self, method.getName(), args);
        });

        assertThrows(com.projectt48.T10.interfaces.DatabaseAccessException.class,
                () -> new DbManager(T10Databases.ACCOUNTS, down).getConnection());
    }

    @Test
    @DisplayName("T10 never closes a pool the application supplied")
    void suppliedPoolSurvivesClose() throws SQLException {
        HikariConfig poolConfig = new HikariConfig();
        poolConfig.setJdbcUrl(freshH2Url());
        poolConfig.setUsername("sa");
        poolConfig.setMaximumPoolSize(2);

        try (HikariDataSource applicationPool = new HikariDataSource(poolConfig)) {
            DbManager manager = new DbManager(T10Databases.ACCOUNTS, applicationPool);
            manager.getConnection().close();

            manager.close();

            assertFalse(applicationPool.isClosed(), "Le pool de l'application doit rester ouvert");
            try (Connection stillUsable = applicationPool.getConnection()) {
                assertTrue(stillUsable.isValid(1));
            }
            assertThrows(IllegalStateException.class, manager::getConnection, "Le gestionnaire, lui, est fermé");
        }
    }

    @Test
    @DisplayName("A supplied database on an engine T10 is not written for is refused before anything is written")
    void unsupportedEngineIsRefused() {
        DataSource mysql = dataSourceReporting("MySQL");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new DbManager(T10Databases.ACCOUNTS, mysql).getConnection());

        assertTrue(refused.getMessage().contains("MySQL"), refused.getMessage());
    }

    /**
     * A DataSource whose connections report this product name and support nothing else — so
     * anything T10 tried beyond reading the engine (a migration) would fail with something other
     * than the refusal under test.
     */
    private static DataSource dataSourceReporting(String product) {
        DatabaseMetaData metaData = proxy(DatabaseMetaData.class, (self, method, args) -> switch (method.getName()) {
            case "getDatabaseProductName" -> product;
            case "getDatabaseProductVersion" -> "8.0";
            default -> unsupported(self, method.getName(), args);
        });
        Connection connection = proxy(Connection.class, (self, method, args) -> switch (method.getName()) {
            case "getMetaData" -> metaData;
            case "close" -> null;
            default -> unsupported(self, method.getName(), args);
        });
        return proxy(DataSource.class, (self, method, args) -> switch (method.getName()) {
            case "getConnection" -> connection;
            default -> unsupported(self, method.getName(), args);
        });
    }

    private static Object unsupported(Object self, String method, Object[] args) {
        return switch (method) {
            case "toString" -> "fake";
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            default -> throw new UnsupportedOperationException(method);
        };
    }

    @SuppressWarnings("unchecked")
    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(DbManagerTargetTest.class.getClassLoader(), new Class<?>[]{type}, handler);
    }
}
