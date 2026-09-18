package com.projectt48.T10.db;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.logFacility.LogAPI;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * User roles, scoped per realm: one row per (idUser, idRealm), roles stored as a
 * comma-separated list in listRole. GUEST is never written; it's implicit when no row exists.
 */
public class RoleDataBase {

    private final AccountDbManager dbManager;

    public RoleDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Roles assigned to idUser on this realm. Never null: an empty set means GUEST.
     *
     * @throws DatabaseAccessException if the database fails — never an empty set standing in for it
     */
    public Set<Role> findRoles(String realmId, String idUser) {
        String sql = "SELECT listRole FROM confUserRole WHERE idRealm = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> parseRoles(rs.getString("listRole")), realmId, idUser)
                .orElse(EnumSet.noneOf(Role.class));
    }

    /**
     * Upserts the full role list for idUser on this realm. GUEST is filtered out by the
     * caller (RoleService) before reaching here.
     *
     * Concurrency-safe: if UPDATE affects 0 rows we INSERT; if that INSERT then fails on the
     * unique constraint (another transaction won the race), we retry the UPDATE, which should
     * now find that transaction's row.
     */
    public void saveRoles(String realmId, String idUser, Set<Role> roles) {
        String serialized = serializeRoles(roles);
        String updateSql = "UPDATE confUserRole SET listRole = ? WHERE idRealm = ? AND idUser = ?";
        String insertSql = "INSERT INTO confUserRole (idRealm, idUser, listRole) VALUES (?, ?, ?)";

        try (Connection conn = dbManager.getConnection()) {
            int updated = runUpdate(conn, updateSql, serialized, realmId, idUser);
            if (updated > 0) {
                return;
            }

            try {
                runUpdate(conn, insertSql, realmId, idUser, serialized);
            } catch (SQLException insertFailed) {
                try {
                    int retried = runUpdate(conn, updateSql, serialized, realmId, idUser);
                    if (retried == 0) {
                        throw JdbcSupport.failure("Erreur lors de l'enregistrement des rôles pour l'idUser : " + idUser, insertFailed);
                    }
                } catch (SQLException retryFailed) {
                    // Retry itself failed (not necessarily the race insertFailed assumed) — keep
                    // the original INSERT failure as the primary cause, attach this one too,
                    // rather than silently discarding insertFailed's diagnostic info.
                    DatabaseAccessException ex = JdbcSupport.failure("Erreur lors de l'enregistrement des rôles pour l'idUser : " + idUser, insertFailed);
                    ex.addSuppressed(retryFailed);
                    throw ex;
                }
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Erreur lors de l'enregistrement des rôles pour l'idUser : " + idUser, e);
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

    public void deleteByUser(String realmId, String idUser) {
        String deleteSQL = "DELETE FROM confUserRole WHERE idRealm = ? AND idUser = ?";
        executeUpdate(dbManager, deleteSQL, "Erreur lors de la suppression des rôles pour l'idUser : " + idUser,
                realmId, idUser);
    }

    private static Set<Role> parseRoles(String raw) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        if (raw == null || raw.isBlank()) {
            return roles;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty()) continue;
            try {
                Role role = Role.valueOf(trimmed);
                if (role != Role.GUEST) {
                    roles.add(role);
                }
            } catch (IllegalArgumentException e) {
                LogAPI.warn("RoleDataBase", "Rôle inconnu ignoré en base (confUserRole.listRole) : " + trimmed);
            }
        }
        return roles;
    }

    private static String serializeRoles(Set<Role> roles) {
        if (roles == null) {
            return "";
        }
        return roles.stream()
                .filter(r -> r != Role.GUEST)
                .map(Enum::name)
                .collect(Collectors.joining(","));
    }
}
