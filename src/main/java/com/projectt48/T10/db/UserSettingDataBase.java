package com.projectt48.T10.db;

import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.records.UserSettings;
import jakarta.annotation.Nonnull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

public class UserSettingDataBase {

    private final DbManager dbManager;

    public UserSettingDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Concurrency-safe upsert; see RoleDataBase#saveRoles for the INSERT-then-UPDATE retry
     * rationale on a uk_realm_user_key violation.
     */
    public void saveOrUpdateSetting(String idUser, String key, String value) {
        String updateSql = "UPDATE confUserSetting SET settingValue = ?  WHERE idUser = ? AND settingKey = ?";
        String insertSql = "INSERT INTO confUserSetting ( idUser, settingKey, settingValue) VALUES ( ?, ?, ?)";

        try (Connection conn = dbManager.getConnection()) {
            int updated = runUpdate(conn, updateSql, value, idUser, key);
            if (updated > 0) {
                return;
            }

            try {
                runUpdate(conn, insertSql, idUser, key, value);
            } catch (SQLException insertFailed) {
                try {
                    int retried = runUpdate(conn, updateSql, value, idUser, key);
                    if (retried == 0) {
                        throw JdbcSupport.failure("Error saving the setting " + key, insertFailed);
                    }
                } catch (SQLException retryFailed) {
                    // Retry itself failed (not necessarily the race insertFailed assumed)
                    DatabaseAccessException ex = JdbcSupport.failure("Error saving the setting " + key, insertFailed);
                    ex.addSuppressed(retryFailed);
                    throw ex;
                }
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error saving the setting " + key, e);
        }
    }

    private static int runUpdate(Connection conn, String sql, Object... params) throws SQLException {
        try (PreparedStatement pstmt = conn.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                pstmt.setObject(i + 1, params[i]);
            }
            return pstmt.executeUpdate();
        }
    }

    /** Deletes all of idUser's settings. */
    public void deleteByUser(String idUser) {
        String deleteSql = "DELETE FROM confUserSetting WHERE idUser = ?";
        try (Connection conn = dbManager.getConnection()) {
            runUpdate(conn, deleteSql, idUser);
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error deleting the settings for idUser: " + idUser, e);
        }
    }

    /** The theme this user actually chose, empty when they never chose one. */
    public Optional<Boolean> findThemePreference(@Nonnull String idUser) {
        return findFlag(idUser, UserSettings.KEY_THEME);
    }

    /** A yes-or-no setting this user saved, empty when they never did. */
    public Optional<Boolean> findFlag(@Nonnull String idUser, @Nonnull String key) {
        return findSetting(idUser, key).map(Boolean::parseBoolean);
    }

    /** A setting this user saved, empty when they never did. */
    public Optional<String> findSetting(@Nonnull String idUser, @Nonnull String key) {
        String sql = "SELECT settingValue FROM confUserSetting WHERE idUser = ? AND settingKey = ?";

        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {

            pstmt.setString(1, idUser);
            pstmt.setString(2, key);

            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    // Oracle gives an empty text back as null.
                    return Optional.of(Objects.requireNonNullElse(rs.getString("settingValue"), ""));
                }
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error reading the setting " + key + " for idUser: " + idUser, e);
        }
        return Optional.empty();
    }

    public UserSettings findUserSettings(@Nonnull String idUser) {
        String sql = "SELECT settingKey, settingValue FROM confUserSetting WHERE idUser = ?";

        boolean theme = true;
        String language = null;
        boolean found = false;

        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {

            pstmt.setString(1, idUser);

            try (ResultSet rs = pstmt.executeQuery()) {
                while (rs.next()) {
                    found = true;
                    String key = rs.getString("settingKey");
                    String val = rs.getString("settingValue");

                    if (UserSettings.KEY_THEME.equalsIgnoreCase(key)) {
                        theme = Boolean.parseBoolean(val);
                    } else if (UserSettings.KEY_LANGUAGE.equalsIgnoreCase(key)) {
                        language = val;
                    }
                }
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error reading the user settings for idUser: " + idUser, e);
        }

        if (!found) {
            return null;
        }

        return new UserSettings(idUser, language != null ? Locale.forLanguageTag(language) : null, theme);
    }
}
