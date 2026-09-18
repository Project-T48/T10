package com.projectt48.T10.db;

import com.projectt48.T10.enums.Role;
import com.projectt48.T10.records.ApiTokenInfo;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * Store for opaque API tokens.
 * <p>
 * Unlike KeyDataBase and DeviceTokenDataBase, this one is NOT a hash-then-scan store: the token
 * carries its own publicId, so a lookup is a single indexed query. Those two scan because what the
 * caller presents is only a secret, with nothing to point at a row; an API token is verified on
 * every request, which makes that shape untenable here.
 * <p>
 * Roles are stored as a comma-separated list rather than a join table on purpose: the set is tiny,
 * closed (see {@link Role}) and always read whole, so a table would buy nothing and cost a join on
 * the request path. An unrecognised name in the column is dropped on read — a role removed from the
 * enum must not stop a token from loading.
 */
public class ApiTokenDataBase {

    private final AccountDbManager dbManager;

    public ApiTokenDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * The stored secret hash for a publicId, or empty if no such token. Separate from
     * {@link #findByPublicId} so verification reads the hash without building the whole record.
     */
    public Optional<String> findSecretHash(String publicId) {
        return querySingle(dbManager, "SELECT secretHash FROM userApiToken WHERE publicId = ?",
                rs -> rs.getString("secretHash"), publicId);
    }

    public Optional<ApiTokenInfo> findByPublicId(String publicId) {
        return querySingle(dbManager, selectColumns() + " WHERE publicId = ?", ApiTokenDataBase::toInfo, publicId);
    }

    /**
     * Every token ever issued for this (idUser, realmId), newest first — revoked and expired ones
     * included. Their history is part of what an owner needs to see: "this token was revoked last
     * month" answers a question that hiding it does not.
     */
    public List<ApiTokenInfo> listForUser(String idUser, String realmId) {
        return queryList(dbManager, selectColumns() + " WHERE idUser = ? AND idRealm = ? ORDER BY createdAt DESC",
                ApiTokenDataBase::toInfo, idUser, realmId);
    }

    public void insert(ApiTokenInfo info, String secretHash) {
        executeUpdate(dbManager,
                "INSERT INTO userApiToken (publicId, secretHash, idUser, idRealm, label, roles, createdAt, lastUsedAt, expiresAt, revokedAt)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                "Erreur lors de la création du jeton d'API pour l'idUser : " + info.idUser(),
                info.publicId(), secretHash, info.idUser(), info.realmId(), info.label(),
                joinRoles(info.roles()), info.createdAt(),
                nullIfAbsent(info.lastUsedAt()), nullIfAbsent(info.expiresAt()), nullIfAbsent(info.revokedAt()));
    }

    /**
     * Records a successful use. Quiet on failure: a token that authenticated must not be refused
     * because a bookkeeping write failed — the request has already been decided by then.
     */
    public void touchLastUsed(String publicId, long epochMillis) {
        executeUpdateQuiet(dbManager, "UPDATE userApiToken SET lastUsedAt = ? WHERE publicId = ?",
                "Erreur lors de la mise à jour de lastUsedAt du jeton : " + publicId, epochMillis, publicId);
    }

    /**
     * Marks a token revoked. Idempotent by intent — re-revoking simply overwrites the timestamp,
     * which is harmless and saves the caller a read.
     */
    public void revoke(String publicId, long epochMillis) {
        executeUpdate(dbManager, "UPDATE userApiToken SET revokedAt = ? WHERE publicId = ?",
                "Erreur lors de la révocation du jeton : " + publicId, epochMillis, publicId);
    }

    /**
     * Revokes every live token of an account on a realm — for "this account is compromised", where
     * going token by token is exactly what someone under pressure gets wrong.
     */
    public int revokeAllForUser(String idUser, String realmId, long epochMillis) {
        return executeUpdate(dbManager,
                "UPDATE userApiToken SET revokedAt = ? WHERE idUser = ? AND idRealm = ? AND revokedAt IS NULL",
                "Erreur lors de la révocation des jetons de l'idUser : " + idUser, epochMillis, idUser, realmId);
    }

    /**
     * Erases this account's tokens on one realm — for account deletion, where revoking is not
     * enough because the rows themselves must go. Their secret hashes go with them.
     */
    public void deleteAllForUser(String idUser, String realmId) {
        deleteWithHashes(" WHERE idUser = ? AND idRealm = ?", idUser, idUser, realmId);
    }


    /**
     * Erases this account's tokens on every realm, secret hashes included.
     */
    public void deleteAllForUser(String idUser) {
        deleteWithHashes(" WHERE idUser = ?", idUser, idUser);
    }

    /**
     * The rows, then their hashes: a hash lives in the vault (HashVaultDataBase) and only the row leads
     * to it. Deleting the rows alone left every token's secret hash behind for good.
     */
    private void deleteWithHashes(String where, String idUser, Object... params) {
        List<String> hashes = queryList(dbManager, "SELECT secretHash FROM userApiToken" + where,
                rs -> rs.getString("secretHash"), params);
        executeUpdate(dbManager, "DELETE FROM userApiToken" + where,
                "Erreur lors de la suppression des jetons de l'idUser : " + idUser, params);
        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        hashes.forEach(vault::delete);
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
                parseRoles(rs.getString("roles")),
                rs.getLong("createdAt"),
                absentIfNull(rs, "lastUsedAt"),
                absentIfNull(rs, "expiresAt"),
                absentIfNull(rs, "revokedAt"));
    }

    private static String joinRoles(Set<Role> roles) {
        if (roles == null || roles.isEmpty()) {
            return "";
        }
        return String.join(",", roles.stream().map(Role::name).toList());
    }

    private static Set<Role> parseRoles(String stored) {
        Set<Role> roles = new LinkedHashSet<>();
        if (stored == null || stored.isBlank()) {
            return roles;
        }
        for (String name : stored.split(",")) {
            try {
                roles.add(Role.valueOf(name.trim()));
            } catch (IllegalArgumentException ignored) {
                // A role that no longer exists in the enum: dropped rather than fatal. The token
                // then simply grants less, which is the safe direction.
            }
        }
        return roles;
    }
}
