package com.projectt48.T10.db;

import com.projectt48.T10.records.UserSettingRecord;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nonnull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Locale;
import java.util.Optional;

public class UserSettingDataBase {

    private final AccountDbManager dbManager;

    public UserSettingDataBase(AccountDbManager dbManager) {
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
                        throw new RuntimeException("Erreur lors de la sauvegarde du paramètre " + key, insertFailed);
                    }
                } catch (SQLException retryFailed) {
                    // Retry itself failed (not necessarily the race insertFailed assumed) — keep
                    // the original INSERT failure as the primary cause, attach this one too,
                    // rather than silently discarding insertFailed's diagnostic info.
                    RuntimeException ex = new RuntimeException("Erreur lors de la sauvegarde du paramètre " + key, insertFailed);
                    ex.addSuppressed(retryFailed);
                    throw ex;
                }
            }
        } catch (SQLException e) {
            throw new RuntimeException("Erreur lors de la sauvegarde du paramètre " + key, e);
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

    /**
     * Deletes all of idUser's settings. Unlike every other *DataBase#delete method in this
     * package, idUser only — confUserSetting has no realmId column, settings are global to the
     * user across all their realms (see class-level callers).
     */
    public void deleteByUser(String idUser) {
        String deleteSql = "DELETE FROM confUserSetting WHERE idUser = ?";
        try (Connection conn = dbManager.getConnection()) {
            runUpdate(conn, deleteSql, idUser);
        } catch (SQLException e) {
            LogAPI.error("UserSettingDataBase", "Erreur lors de la suppression des paramètres pour l'idUser : " + idUser, e);
        }
    }

    /**
     * The theme this user actually chose, empty when they never chose one.
     * <p>
     * Separate from {@link #findUserSettings} because that method cannot express the difference:
     * {@code darkTheme} is a primitive, so a row set that carries a language and no theme comes
     * back saying "light", which is indistinguishable from a real choice and silently outranks the
     * realm's own {@code AppConfig.withDarkTheme()}. Same problem, same answer as
     * RealmConfigOverride#hasSessionTimeout.
     */
    public Optional<Boolean> findThemePreference(@Nonnull String idUser) {
        String sql = "SELECT settingValue FROM confUserSetting WHERE idUser = ? AND settingKey = ?";

        try (Connection conn = dbManager.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(sql)) {

            pstmt.setString(1, idUser);
            pstmt.setString(2, UserSettingRecord.KEY_THEME);

            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(Boolean.parseBoolean(rs.getString("settingValue")));
                }
            }
        } catch (SQLException e) {
            LogAPI.error("UserSettingDataBase", "Erreur lors de la lecture du thème pour l'idUser : " + idUser, e);
        }
        return Optional.empty();
    }

    public UserSettingRecord findUserSettings(@Nonnull String idUser) {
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

                    if (UserSettingRecord.KEY_THEME.equalsIgnoreCase(key)) {
                        theme = Boolean.parseBoolean(val);
                    } else if (UserSettingRecord.KEY_LANGUAGE.equalsIgnoreCase(key)) {
                        language = val;
                    }
                }
            }
        } catch (SQLException e) {
            LogAPI.error("UserSettingDataBase", "Erreur lors de la lecture des paramètres utilisateur pour l'idUser : " + idUser, e);
        }

        if (!found) {
            return null;
        }

        return new UserSettingRecord(idUser, language != null ? Locale.forLanguageTag(language) : null, theme);
    }
}
