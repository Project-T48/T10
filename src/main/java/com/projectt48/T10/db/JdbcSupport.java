package com.projectt48.T10.db;

import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.logFacility.LogAPI;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/** JDBC helpers shared across repositories (UserDataBase, KeyDataBase, UserSettingDataBase). */
public final class JdbcSupport {

    private JdbcSupport() {
        // utility class, no instances
    }

    @FunctionalInterface
    public interface ResultSetMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    // ===== Transactions =====

    /** The transaction this thread has open on each database, if any: what the helpers below then use. */
    private static final ThreadLocal<Map<DbManager, Connection>> OPEN = ThreadLocal.withInitial(HashMap::new);

    /** A connection to use now — the transaction's, which stays open, or one of its own, given back. */
    record Lease(Connection connection, boolean own) implements AutoCloseable {
        @Override
        public void close() throws SQLException {
            if (own) {
                connection.close();
            }
        }
    }

    static Lease lease(DbManager dbManager) throws SQLException {
        Connection open = OPEN.get().get(dbManager);
        return open != null ? new Lease(open, false) : new Lease(dbManager.getConnection(), true);
    }

    /**
     * Runs {@code work} in one transaction of this database: what it writes through these helpers, on
     * this thread, is kept whole or not at all. Inside another of the same database, it is part of it.
     *
     * @throws DatabaseAccessException if the database fails — nothing was kept
     */
    public static <T> T inTransaction(DbManager dbManager, Supplier<T> work) {
        if (OPEN.get().containsKey(dbManager)) {
            return work.get();
        }
        try (Connection connection = dbManager.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            OPEN.get().put(dbManager, connection);
            try {
                T result = work.get();
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException | Error e) {
                try {
                    connection.rollback();
                } catch (SQLException lost) {
                    // The connection is gone, and what it had not committed with it.
                    e.addSuppressed(lost);
                }
                throw e;
            } finally {
                OPEN.get().remove(dbManager);
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw failure("Error in a transaction", e);
        }
    }

    /** The same, for work that gives nothing back. */
    public static void inTransaction(DbManager dbManager, Runnable work) {
        inTransaction(dbManager, () -> {
            work.run();
            return null;
        });
    }

    /**
     * Runs a query, returning at most one row mapped via {@code mapper}.
     *
     * @throws DatabaseAccessException if the database fails
     */
    public static <T> Optional<T> querySingle(DbManager dbManager, String sql, ResultSetMapper<T> mapper, Object... params) {
        try (Lease lease = lease(dbManager);
             PreparedStatement pstmt = lease.connection().prepareStatement(sql)) {
            bindParams(pstmt, params);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.ofNullable(mapper.map(rs));
                }
            }
            return Optional.empty();
        } catch (SQLException e) {
            throw failure("Error executing SQL: " + sql, e);
        }
    }

    /**
     * Runs a query, returning all rows mapped via {@code mapper}.
     *
     * @throws DatabaseAccessException if the database fails
     */
    /** {@code ?, ?, ?} for {@code count} values: an IN list. */
    static String marks(int count) {
        return String.join(", ", java.util.Collections.nCopies(count, "?"));
    }

    public static <T> List<T> queryList(DbManager dbManager, String sql, ResultSetMapper<T> mapper, Object... params) {
        List<T> results = new ArrayList<>();
        try (Lease lease = lease(dbManager);
             PreparedStatement pstmt = lease.connection().prepareStatement(sql)) {
            bindParams(pstmt, params);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapper.map(rs));
                }
            }
            return results;
        } catch (SQLException e) {
            throw failure("Error executing SQL: " + sql, e);
        }
    }

    /**
     * Runs an INSERT/UPDATE/DELETE, returning the affected row count.
     *
     * @throws DatabaseAccessException if the database fails
     */
    public static int executeUpdate(DbManager dbManager, String sql, String errorMessage, Object... params) {
        try (Lease lease = lease(dbManager);
             PreparedStatement pstmt = lease.connection().prepareStatement(sql)) {
            bindParams(pstmt, params);
            return pstmt.executeUpdate();
        } catch (SQLException e) {
            throw failure(errorMessage, e);
        }
    }

    /**
     * Best-effort bookkeeping that never throws: a use date, a verification counter — a write whose
     * loss changes nothing a caller decides or reports.
     */
    public static int executeUpdateQuiet(DbManager dbManager, String sql, String errorMessage, Object... params) {
        try (Lease lease = lease(dbManager);
             PreparedStatement stmt = lease.connection().prepareStatement(sql)) {
            bindParams(stmt, params);
            return stmt.executeUpdate();
        } catch (SQLException e) {
            LogAPI.errorFor("T10", "JdbcSupport", "[T10] " + errorMessage, e);
            return 0;
        }
    }

    /**
     * Logged here, where the statement is known; the exception carries it to whoever answers the
     * request.
     */
    static DatabaseAccessException failure(String message, SQLException cause) {
        LogAPI.errorFor("T10", "JdbcSupport", "[T10] " + message, cause);
        return new DatabaseAccessException("[T10] " + message, cause);
    }

    private static void bindParams(PreparedStatement pstmt, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            pstmt.setObject(i + 1, params[i]);
        }
    }
}
