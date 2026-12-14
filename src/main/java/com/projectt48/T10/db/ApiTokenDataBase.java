package com.projectt48.T10.db;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.security.T10Permissions;
import com.projectt48.T10.records.ApiTokenInfo;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.projectt48.T10.db.JdbcSupport.*;

/** Store for opaque API tokens. */
public class ApiTokenDataBase {

    private final DbManager dbManager;
    // The vault: the hashes and encryption keys this table's rows name by opaque id
    private final DbManager vault;

    public ApiTokenDataBase(DbManager dbManager, DbManager vault) {
        this.dbManager = dbManager;
        this.vault = vault;
    }

    /** The stored secret hash for a publicId, or empty if no such token. */
    /** A token with its secret's hash — what a verification needs, in one read. */
    public record Stored(ApiTokenInfo info, String secretHash) {
    }

    public Optional<Stored> findWithSecretHash(String publicId) {
        return querySingle(dbManager,
                "SELECT publicId, idUser, idRealm, label, roles, createdAt, lastUsedAt, expiresAt, revokedAt, secretHash "
                        + "FROM userApiToken WHERE publicId = ?",
                rs -> new Stored(toInfo(rs), rs.getString("secretHash")), publicId);
    }

    public Optional<ApiTokenInfo> findByPublicId(String publicId) {
        return querySingle(dbManager, selectColumns() + " WHERE publicId = ?", ApiTokenDataBase::toInfo, publicId);
    }

    /**
     * Every token ever issued for this (idUser, realmId), newest first — revoked and expired ones
     * included.
     */
    public List<ApiTokenInfo> listForUser(String idUser, String realmId) {
        return queryList(dbManager, selectColumns() + " WHERE idUser = ? AND idRealm = ? ORDER BY createdAt DESC",
                ApiTokenDataBase::toInfo, idUser, realmId);
    }

    public void insert(ApiTokenInfo info, String secretHash) {
        executeUpdate(dbManager,
                "INSERT INTO userApiToken (publicId, secretHash, idUser, idRealm, label, roles, createdAt, lastUsedAt, expiresAt, revokedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Error creating the API token for idUser: " + info.idUser(),
                info.publicId(), secretHash, info.idUser(), info.realmId(), info.label(),
                String.join(",", info.permissions()), info.createdAt(),
                nullIfAbsent(info.lastUsedAt()), nullIfAbsent(info.expiresAt()), nullIfAbsent(info.revokedAt()));
    }

    /** Records a successful use. */
    public void touchLastUsed(String publicId, long epochMillis) {
        executeUpdateQuiet(dbManager, "UPDATE userApiToken SET lastUsedAt = ? WHERE publicId = ?",
                "Error updating lastUsedAt of the token: " + publicId, epochMillis, publicId);
    }

    /** Marks a token revoked. */
    public void revoke(String publicId, long epochMillis) {
        executeUpdate(dbManager, "UPDATE userApiToken SET revokedAt = ? WHERE publicId = ?",
                "Error revoking the token: " + publicId, epochMillis, publicId);
    }

    /**
     * Revokes every live token of an account on a realm — for "this account is compromised", where
     * going token by token is exactly what someone under pressure gets wrong.
     */
    public int revokeAllForUser(String idUser, String realmId, long epochMillis) {
        return executeUpdate(dbManager,
                "UPDATE userApiToken SET revokedAt = ? WHERE idUser = ? AND idRealm = ? AND revokedAt IS NULL",
                "Error revoking the tokens of idUser: " + idUser, epochMillis, idUser, realmId);
    }

    /**
     * Erases this account's tokens on one realm — for account deletion, where revoking is not
     * enough because the rows themselves must go.
     */
    public void deleteAllForUser(String idUser, String realmId) {
        deleteWithHashes(" WHERE idUser = ? AND idRealm = ?", idUser, idUser, realmId);
    }

    /** Erases this account's tokens on every realm, secret hashes included. */
    public void deleteAllForUser(String idUser) {
        deleteWithHashes(" WHERE idUser = ?", idUser, idUser);
    }

    /**
     * The rows, then their hashes: a hash lives in the vault (HashVaultDataBase) and only the row
     * leads to it.
     */
    private void deleteWithHashes(String where, String idUser, Object... params) {
        List<String> hashes = queryList(dbManager, "SELECT secretHash FROM userApiToken" + where,
                rs -> rs.getString("secretHash"), params);
        executeUpdate(dbManager, "DELETE FROM userApiToken" + where,
                "Error deleting the tokens of idUser: " + idUser, params);
        HashVaultDataBase hashVault = new HashVaultDataBase(vault);
        hashes.forEach(hashVault::delete);
    }

    private static String selectColumns() {
        return "SELECT publicId, idUser, idRealm, label, roles, createdAt, lastUsedAt, expiresAt, revokedAt FROM userApiToken";
    }

    /**
     * -1 rather than null in the record, so callers compare longs instead of unboxing an Optional
     * on every read; the column keeps real NULLs, which is what "no term" means in SQL.
     */
    private static Long nullIfAbsent(long value) {
        return value == -1 ? null : value;
    }

    private static long absentIfNull(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? -1 : value;
    }

    private static ApiTokenInfo toInfo(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new ApiTokenInfo(
                rs.getString("publicId"),
                rs.getString("idUser"),
                rs.getString("idRealm"),
                rs.getString("label"),
                parsePermissions(rs.getString("roles")),
                rs.getLong("createdAt"),
                absentIfNull(rs, "lastUsedAt"),
                absentIfNull(rs, "expiresAt"),
                absentIfNull(rs, "revokedAt"));
    }

    /**
     * The permissions a token carries, from its column (still named roles): a token issued before
     * the permissions carried role names (USER, ADMIN…), read as the permissions of those roles.
     */
    static Set<String> parsePermissions(String stored) {
        Set<String> permissions = new LinkedHashSet<>();
        if (stored == null || stored.isBlank()) {
            return permissions;
        }
        for (String token : stored.split(",")) {
            String trimmed = token.trim();
            if (trimmed.isEmpty() || trimmed.equals(Role.GUEST.name())) {
                continue;
            }
            Role.of(trimmed).ifPresentOrElse(
                    role -> permissions.addAll(T10Permissions.permissionsOfShipped(role.id())),
                    () -> permissions.add(trimmed));
        }
        return permissions;
    }
}
