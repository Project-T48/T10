package com.projectt48.T10.db;

import com.projectt48.T10.records.PrefInitialiseCommon;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where T10's database comes from: decided at first use and, when the application supplies it,
 * migrated without trampling the application's own history — and never closed by T10.
 * <p>
 * In-memory H2 throughout. The PostgreSQL side of a supplied database (engine detection, the
 * BIGSERIAL placeholder) and the TLS warning need a server this suite does not have.
 */
class AccountDbManagerTargetTest {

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
        // Under Quarkus the manager is built before the application calls commonPref(...). Asking for
        // the target at construction is what ran T10 on the H2 default whatever was configured.
        AtomicInteger asked = new AtomicInteger();
        DataSource supplied = freshH2();
        AccountDbManager manager = AccountDbManager.decidedAtFirstUse(() -> {
            asked.incrementAndGet();
            return PrefInitialiseCommon.of(supplied);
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

        new AccountDbManager(supplied).getConnection().close();

        assertTrue(tableExists(supplied, "confUser"), "Le schéma de T10 doit être créé malgré les tables de l'application");
        assertTrue(tableExists(supplied, AccountDbManager.SUPPLIED_HISTORY_TABLE), "Historique de T10 dans sa table dédiée");
        try (Connection connection = supplied.getConnection(); Statement statement = connection.createStatement();
             ResultSet count = statement.executeQuery("SELECT COUNT(*) FROM \"flyway_schema_history\"")) {
            count.next();
            assertEquals(0, count.getInt(1), "L'historique de l'application ne doit pas être touché");
        }
    }

    @Test
    @DisplayName("A database T10 already migrated keeps its history where it is")
    void databaseAlreadyMigratedByT10KeepsItsHistory() throws SQLException {
        // The database T10 used to reach through a description, now handed over by the application.
        // Moving its history to the dedicated table would replay every migration onto tables that exist.
        DataSource supplied = freshH2();
        Flyway.configure()
                .dataSource(supplied)
                .locations("classpath:db/migration/T10")
                .placeholders(Map.of("idColumnDefinition", "INT AUTO_INCREMENT PRIMARY KEY"))
                .load()
                .migrate();

        new AccountDbManager(supplied).getConnection().close();

        assertFalse(tableExists(supplied, AccountDbManager.SUPPLIED_HISTORY_TABLE),
                "Une base déjà migrée par T10 doit garder son historique dans la table par défaut");
    }

    @Test
    @DisplayName("T10 never closes a pool the application supplied")
    void suppliedPoolSurvivesClose() throws SQLException {
        HikariConfig poolConfig = new HikariConfig();
        poolConfig.setJdbcUrl(freshH2Url());
        poolConfig.setUsername("sa");
        poolConfig.setMaximumPoolSize(2);

        try (HikariDataSource applicationPool = new HikariDataSource(poolConfig)) {
            AccountDbManager manager = new AccountDbManager(applicationPool);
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
                () -> new AccountDbManager(mysql).getConnection());

        assertTrue(refused.getMessage().contains("MySQL"), refused.getMessage());
    }

    /**
     * A DataSource whose connections report this product name and support nothing else — so anything
     * T10 tried beyond reading the engine (a migration) would fail with something other than the
     * refusal under test.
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
        return (T) Proxy.newProxyInstance(AccountDbManagerTargetTest.class.getClassLoader(), new Class<?>[]{type}, handler);
    }
}
