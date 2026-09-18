package com.projectt48.T10.db;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Admin-issued user block store. idRealm is nullable — NULL means a global block across every
 * realm; a non-null value scopes the block to that one realm. At most one row exists per
 * (idUser, idRealm) scope (setBlock replaces, delete-then-insert, same discipline as
 * DeviceTokenDataBase's rotation).
 */
public class UserBlockDataBase {

    private final AccountDbManager dbManager;

    public UserBlockDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    public record BlockRow(long id, String idRealm, String idUserOrderBlock, long timestampStart, long timestampEnd) {
    }

    /**
     * Every row that could apply to (idUser, idRealm) — global (idRealm IS NULL) or this realm —
     * and still active (permanent, or not yet expired). Ordered so a global row sorts first when
     * both a global and a realm-specific row exist, per this session's explicit priority rule:
     * the caller (UserBlockService) takes the first entry as the effective block.
     */
    public List<BlockRow> findActive(String idUser, String idRealm, long nowEpochMs) {
        String sql = "SELECT id, idRealm, idUserOrderBlock, timestampStart, timestampEnd FROM userBlock "
                + "WHERE idUser = ? AND (idRealm IS NULL OR idRealm = ?) "
                + "AND (timestampEnd = -1 OR timestampEnd > ?) "
                + "ORDER BY CASE WHEN idRealm IS NULL THEN 0 ELSE 1 END, timestampEnd DESC";
        return queryList(dbManager, sql, this::mapRow, idUser, idRealm, nowEpochMs);
    }

    /**
     * Replaces any existing row for the EXACT same (idUser, idRealmOrNull) scope — re-blocking
     * the same scope updates rather than accumulating duplicate rows.
     */
    public void setBlock(String idUser, String idRealmOrNull, String idUserOrderBlock, long timestampStart, long timestampEnd) {
        clearBlock(idUser, idRealmOrNull);
        String sql = "INSERT INTO userBlock (idUser, idRealm, idUserOrderBlock, timestampStart, timestampEnd) VALUES (?, ?, ?, ?, ?)";
        executeUpdate(dbManager, sql, "Erreur lors de l'enregistrement du blocage pour l'idUser : " + idUser,
                idUser, idRealmOrNull, idUserOrderBlock, timestampStart, timestampEnd);
    }

    /**
     * Lifts the block of this exact scope. Throws when the database fails: an administrator told an
     * account was unblocked while the row stayed would be wrong the other way round.
     */
    public void clearBlock(String idUser, String idRealmOrNull) {
        String sql = idRealmOrNull == null
                ? "DELETE FROM userBlock WHERE idUser = ? AND idRealm IS NULL"
                : "DELETE FROM userBlock WHERE idUser = ? AND idRealm = ?";
        if (idRealmOrNull == null) {
            executeUpdate(dbManager, sql, "Erreur lors du déblocage de l'idUser : " + idUser, idUser);
        } else {
            executeUpdate(dbManager, sql, "Erreur lors du déblocage de l'idUser : " + idUser, idUser, idRealmOrNull);
        }
    }

    /**
     * For deleting an account on one realm — see Rgpd#deleteRealm. Only that realm's blocks: a global
     * block belongs to the identity, and stays while the identity does.
     */
    public void deleteForRealm(String idUser, String idRealm) {
        String sql = "DELETE FROM userBlock WHERE idUser = ? AND idRealm = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la suppression des blocages du realm " + idRealm
                + " pour l'idUser : " + idUser, idUser, idRealm);
    }

    /** For GDPR global identity deletion — see Rgpd#deleteAllReamlAndUser. */
    public void deleteAll(String idUser) {
        String sql = "DELETE FROM userBlock WHERE idUser = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la suppression des blocages pour l'idUser : " + idUser, idUser);
    }

    private BlockRow mapRow(ResultSet rs) throws SQLException {
        return new BlockRow(rs.getLong("id"), rs.getString("idRealm"), rs.getString("idUserOrderBlock"),
                rs.getLong("timestampStart"), rs.getLong("timestampEnd"));
    }
}
