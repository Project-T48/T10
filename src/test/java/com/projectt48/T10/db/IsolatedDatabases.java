package com.projectt48.T10.db;

import com.projectt48.T10.testing.T10TestInstance;
import com.projectt48.T10.records.DbTarget;
import org.h2.jdbcx.JdbcDataSource;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Three databases of their own, each in its own memory H2 and handed over as the application's pools
 * — kept apart as in production, and apart from the shared test databases (DatabaseTestBase).
 */
final class IsolatedDatabases {

    final Map<DbStore, JdbcDataSource> sources;
    final T10Databases databases;
    private final Map<DbStore, DatabaseTransferService> transfers = new HashMap<>();

    private IsolatedDatabases(Map<DbStore, JdbcDataSource> sources) {
        this.sources = sources;
        this.databases = open(sources);
    }

    /** Three new ones, built by T10 at their first use. */
    static IsolatedDatabases create() {
        return new IsolatedDatabases(newSources());
    }

    /** Three new pools, nothing built in them yet. */
    static Map<DbStore, JdbcDataSource> newSources() {
        String run = UUID.randomUUID().toString();
        Map<DbStore, JdbcDataSource> sources = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            JdbcDataSource source = new JdbcDataSource();
            source.setURL(T10TestInstance.h2MemoryUrl("t10-isolated-" + store.name() + "-" + run, store.name()));
            source.setUser("sa_" + store.name());
            sources.put(store, source);
        }
        return sources;
    }

    /** T10's databases on these pools. */
    static T10Databases open(Map<DbStore, ? extends DataSource> sources) {
        return T10Databases.decidedAtFirstUse(store -> DbTarget.of(sources.get(store)));
    }

    DatabaseTransferService transfer(DbStore store) {
        return transfers.computeIfAbsent(store, s -> new DatabaseTransferService(databases.get(s)));
    }

    Function<DbStore, DatabaseTransferService> transfers() {
        return this::transfer;
    }

    void execute(DbStore store, String sql, String... values) throws SQLException {
        execute(databases, store, sql, values);
    }

    boolean has(DbStore store, String sql, String... values) throws SQLException {
        return has(databases, store, sql, values);
    }

    static void execute(T10Databases databases, DbStore store, String sql, String... values) throws SQLException {
        try (Connection connection = databases.get(store).getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    static boolean has(T10Databases databases, DbStore store, String sql, String... values) throws SQLException {
        try (Connection connection = databases.get(store).getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i]);
            }
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }
}
