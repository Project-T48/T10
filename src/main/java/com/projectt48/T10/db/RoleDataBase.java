package com.projectt48.T10.db;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.exceptions.DatabaseAccessException;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static com.projectt48.T10.db.JdbcSupport.marks;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/**
 * User roles, scoped per realm: one row per (idUser, idRealm), roles stored as a comma-separated
 * list in listRole.
 */
public class RoleDataBase {

    private final DbManager dbManager;

    public RoleDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * The ids of the roles assigned to idUser on this realm — a former name (USER, ADMIN, DEV) read
     * as the shipped role it was.
     *
     * @throws DatabaseAccessException if the database fails
     */
    public Set<String> findRoleIds(String realmId, String idUser) {
        String sql = "SELECT listRole FROM confUserRole WHERE idRealm = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> parseRoleIds(rs.getString("listRole")), realmId, idUser)
                .orElseGet(LinkedHashSet::new);
    }

    /** The same for several accounts, those without a role left out. */
    public Map<String, Set<String>> findRoleIds(String realmId, Collection<String> idUsers) {
        Map<String, Set<String>> found = new HashMap<>();
        if (idUsers.isEmpty()) {
            return found;
        }
        List<String> params = new ArrayList<>(idUsers);
        params.addFirst(realmId);
        queryList(dbManager, "SELECT idUser, listRole FROM confUserRole WHERE idRealm = ? AND idUser IN ("
                        + marks(idUsers.size()) + ")",
                rs -> found.put(rs.getString("idUser"), parseRoleIds(rs.getString("listRole"))), params.toArray());
        return found;
    }

    /** Upserts the full role list for idUser on this realm. */
    public void saveRoleIds(String realmId, String idUser, Set<String> roleIds) {
        String serialized = String.join(",", roleIds);
        String updateSql = "UPDATE confUserRole SET listRole = ? WHERE idRealm = ? AND idUser = ?";
        String insertSql = "INSERT INTO confUserRole (idRealm, idUser, listRole) VALUES (?, ?, ?)";

        try (JdbcSupport.Lease lease = JdbcSupport.lease(dbManager)) {
            Connection conn = lease.connection();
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
                        throw JdbcSupport.failure("Error saving the roles for idUser: " + idUser, insertFailed);
                    }
                } catch (SQLException retryFailed) {
                    // Retry itself failed (not necessarily the race insertFailed assumed)
                    DatabaseAccessException ex = JdbcSupport.failure("Error saving the roles for idUser: " + idUser, insertFailed);
                    ex.addSuppressed(retryFailed);
                    throw ex;
                }
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error saving the roles for idUser: " + idUser, e);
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

    /** Whether any account holds this role id on this realm. */
    public boolean anyHolds(String realmId, String roleId) {
        String sql = "SELECT listRole FROM confUserRole WHERE idRealm = ?";
        return queryList(dbManager, sql, rs -> parseRoleIds(rs.getString("listRole")), realmId).stream()
                .anyMatch(ids -> ids.contains(roleId));
    }

    public void deleteByUser(String realmId, String idUser) {
        String deleteSQL = "DELETE FROM confUserRole WHERE idRealm = ? AND idUser = ?";
        executeUpdate(dbManager, deleteSQL, "Error deleting the roles for idUser: " + idUser,
                realmId, idUser);
    }

    static Set<String> parseRoleIds(String raw) {
        Set<String> roleIds = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return roleIds;
        }
        for (String token : raw.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty() || trimmed.equals(Role.GUEST.name())) {
                continue;
            }
            roleIds.add(Role.of(trimmed).map(Role::id).orElse(trimmed));
        }
        return roleIds;
    }
}
