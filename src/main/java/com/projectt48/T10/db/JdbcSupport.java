package com.projectt48.T10.db;

import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.logFacility.LogAPI;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * JDBC helpers shared across repositories (UserDataBase, KeyDataBase, UserSettingDataBase).
 * Centralizes try-with-resources boilerplate and SQL error handling previously duplicated
 * (and inconsistently logged) in each repository.
 * <p>
 * <b>A failure is never an answer.</b> Reads and writes throw {@link DatabaseAccessException} when the
 * database fails. Reads used to log and come back empty, and an empty answer means something — no
 * block, no role, no account — so an outage decided in their place.
 */
public final class JdbcSupport {

    private JdbcSupport() {
        // utility class, no instances
    }

    @FunctionalInterface
    public interface ResultSetMapper<T> {
        T map(ResultSet rs) throws SQLException;
    }

    /**
     * Runs a query, returning at most one row mapped via {@code mapper}.
     *
     * @throws DatabaseAccessException if the database fails
     */
    public static <T> Optional<T> querySingle(AccountDbManager dbManager, String sql, ResultSetMapper<T> mapper, Object... params) {
        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            bindParams(pstmt, params);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.ofNullable(mapper.map(rs));
                }
            }
            return Optional.empty();
        } catch (SQLException e) {
            throw failure("Erreur d'exécution SQL : " + sql, e);
        }
    }

    /**
     * Runs a query, returning all rows mapped via {@code mapper}. Useful when comparison can't
     * be done in SQL (e.g. hashed value compared app-side, see KeyDataBase.verifyKeyByUser).
     *
     * @throws DatabaseAccessException if the database fails
     */
    public static <T> List<T> queryList(AccountDbManager dbManager, String sql, ResultSetMapper<T> mapper, Object... params) {
        List<T> results = new ArrayList<>();
        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            bindParams(pstmt, params);
            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    results.add(mapper.map(rs));
                }
            }
            return results;
        } catch (SQLException e) {
            throw failure("Erreur d'exécution SQL : " + sql, e);
        }
    }

    /**
     * Runs an INSERT/UPDATE/DELETE, returning the affected row count.
     *
     * @throws DatabaseAccessException if the database fails
     */
    public static int executeUpdate(AccountDbManager dbManager, String sql, String errorMessage, Object... params) {
        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            bindParams(pstmt, params);
            return pstmt.executeUpdate();
        } catch (SQLException e) {
            throw failure(errorMessage, e);
        }
    }

    /**
     * Best-effort bookkeeping that never throws: a use date, a verification counter — a write whose
     * loss changes nothing a caller decides or reports. Never a deletion: a deletion that failed in
     * silence was reported as done.
     */
    public static int executeUpdateQuiet(AccountDbManager dbManager, String sql, String errorMessage, Object... params) {
        try (Connection conn = dbManager.getConnection();
             PreparedStatement stmt = conn.prepareStatement(sql)) {
            bindParams(stmt, params);
            return stmt.executeUpdate();
        } catch (SQLException e) {
            LogAPI.error("JdbcSupport", errorMessage, e);
            return 0;
        }
    }

    /** Logged here, where the statement is known; the exception carries it to whoever answers the request. */
    static DatabaseAccessException failure(String message, SQLException cause) {
        LogAPI.error("JdbcSupport", message, cause);
        return new DatabaseAccessException("[T10] " + message, cause);
    }

    private static void bindParams(PreparedStatement pstmt, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            pstmt.setObject(i + 1, params[i]);
        }
    }
}
