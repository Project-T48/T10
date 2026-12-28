package com.projectt48.T10.db;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.projectt48.T10.db.JdbcSupport.*;

/** Admin-issued user block store. */
public class UserBlockDataBase {

    private final DbManager dbManager;

    public UserBlockDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    public record BlockRow(long id, String idRealm, String idUserOrderBlock, long timestampStart, long timestampEnd) {
    }

    /**
     * Every row that could apply to (idUser, idRealm) — global (idRealm IS NULL) or this realm —
     * and still active (permanent, or not yet expired).
     */
    public List<BlockRow> findActive(String idUser, String idRealm, long nowEpochMs) {
        String sql = "SELECT id, idRealm, idUserOrderBlock, timestampStart, timestampEnd FROM userBlock "
                + "WHERE idUser = ? AND (idRealm IS NULL OR idRealm = ?) "
                + "AND (timestampEnd = -1 OR timestampEnd > ?) "
                + "ORDER BY CASE WHEN idRealm IS NULL THEN 0 ELSE 1 END, timestampEnd DESC";
        return queryList(dbManager, sql, this::mapRow, idUser, idRealm, nowEpochMs);
    }

    /** The one in force on each of these accounts, chosen as {@link #findActive} orders them — those free left out. */
    public Map<String, BlockRow> findActive(Collection<String> idUsers, String idRealm, long nowEpochMs) {
        Map<String, BlockRow> found = new HashMap<>();
        if (idUsers.isEmpty()) {
            return found;
        }
        List<Object> params = new ArrayList<>(idUsers);
        params.add(idRealm);
        params.add(nowEpochMs);
        queryList(dbManager, "SELECT idUser, id, idRealm, idUserOrderBlock, timestampStart, timestampEnd FROM userBlock "
                        + "WHERE idUser IN (" + marks(idUsers.size()) + ") AND (idRealm IS NULL OR idRealm = ?) "
                        + "AND (timestampEnd = -1 OR timestampEnd > ?) "
                        + "ORDER BY CASE WHEN idRealm IS NULL THEN 0 ELSE 1 END, timestampEnd DESC",
                rs -> found.putIfAbsent(rs.getString("idUser"), mapRow(rs)), params.toArray());
        return found;
    }

    /**
     * Replaces any existing row for the EXACT same (idUser, idRealmOrNull) scope — re-blocking the
     * same scope updates rather than accumulating duplicate rows.
     */
    public void setBlock(String idUser, String idRealmOrNull, String idUserOrderBlock, long timestampStart, long timestampEnd) {
        // Together: a block replaced must never leave the account free in between, nor for good.
        inTransaction(dbManager, () -> replaceBlock(idUser, idRealmOrNull, idUserOrderBlock, timestampStart, timestampEnd));
    }

    private void replaceBlock(String idUser, String idRealmOrNull, String idUserOrderBlock, long timestampStart,
                              long timestampEnd) {
        clearBlock(idUser, idRealmOrNull);
        String sql = "INSERT INTO userBlock (idUser, idRealm, idUserOrderBlock, timestampStart, timestampEnd) VALUES (?, ?, ?, ?, ?)";
        executeUpdate(dbManager, sql, "Error saving the block for idUser: " + idUser,
                idUser, idRealmOrNull, idUserOrderBlock, timestampStart, timestampEnd);
    }

    /** Lifts the block of this exact scope. */
    public void clearBlock(String idUser, String idRealmOrNull) {
        String sql = idRealmOrNull == null
                ? "DELETE FROM userBlock WHERE idUser = ? AND idRealm IS NULL"
                : "DELETE FROM userBlock WHERE idUser = ? AND idRealm = ?";
        if (idRealmOrNull == null) {
            executeUpdate(dbManager, sql, "Error unblocking idUser: " + idUser, idUser);
        } else {
            executeUpdate(dbManager, sql, "Error unblocking idUser: " + idUser, idUser, idRealmOrNull);
        }
    }

    /** For deleting an account on one realm — see RgpdService#deleteRealm. */
    public void deleteForRealm(String idUser, String idRealm) {
        String sql = "DELETE FROM userBlock WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, sql, "Error deleting the blocks of realm " + idRealm
                + " for idUser: " + idUser, idUser, idRealm);
    }

    /** For GDPR global identity deletion — see RgpdService#deleteAllRealmsAndUser. */
    public void deleteAll(String idUser) {
        String sql = "DELETE FROM userBlock WHERE idUser = ?";
        executeUpdate(dbManager, sql, "Error deleting the blocks for idUser: " + idUser, idUser);
    }

    private BlockRow mapRow(ResultSet rs) throws SQLException {
        return new BlockRow(rs.getLong("id"), rs.getString("idRealm"), rs.getString("idUserOrderBlock"),
                rs.getLong("timestampStart"), rs.getLong("timestampEnd"));
    }
}
