package com.projectt48.T10.db;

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
        } catch (SQLException e) {
            LogAPI.error("JdbcSupport", "Erreur d'exécution SQL : " + sql, e);
        }
        return Optional.empty();
    }

    /**
     * Runs a query, returning all rows mapped via {@code mapper}. Useful when comparison can't
     * be done in SQL (e.g. hashed value compared app-side, see KeyDataBase.verifyKeyByUser).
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
        } catch (SQLException e) {
            LogAPI.error("JdbcSupport", "Erreur d'exécution SQL : " + sql, e);
        }
        return results;
    }

    /**
     * Runs an INSERT/UPDATE/DELETE, returning the affected row count.
     * Throws RuntimeException on failure (preserved from the original implementation).
     */
    public static int executeUpdate(AccountDbManager dbManager, String sql, String errorMessage, Object... params) {
        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {
            bindParams(pstmt, params);
            return pstmt.executeUpdate();
        } catch (SQLException e) {
            LogAPI.error("JdbcSupport", errorMessage, e);
            throw new RuntimeException(errorMessage, e);
        }
    }

    /**
     * Best-effort update that never throws; useful for non-blocking operations like deleting
     * backup keys.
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

    private static void bindParams(PreparedStatement pstmt, Object... params) throws SQLException {
        for (int i = 0; i < params.length; i++) {
            pstmt.setObject(i + 1, params[i]);
        }
    }
}