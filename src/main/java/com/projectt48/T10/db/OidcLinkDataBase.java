package com.projectt48.T10.db;

import com.projectt48.T10.records.OidcIdentity;
import com.projectt48.T10.records.OidcLink;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;
import static com.projectt48.T10.db.JdbcSupport.querySingle;

/** userOidcLink — the provider identities that sign in to an account of a realm (see the migration). */
public class OidcLinkDataBase {

    private static final String COLUMNS =
            "SELECT realmId, issuer, subject, idUser, providerId, linkedAt, lastUsedAt FROM userOidcLink";

    private final DbManager dbManager;

    public OidcLinkDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** The account this identity signs in to on this realm. */
    public Optional<OidcLink> find(String realmId, String issuer, String subject) {
        return querySingle(dbManager, COLUMNS + " WHERE realmId = ? AND issuer = ? AND subject = ?",
                OidcLinkDataBase::toLink, realmId, issuer, subject);
    }

    /** The identities that sign in to this account, oldest first. */
    public List<OidcLink> listForAccount(String realmId, String idUser) {
        return queryList(dbManager, COLUMNS + " WHERE realmId = ? AND idUser = ? ORDER BY linkedAt",
                OidcLinkDataBase::toLink, realmId, idUser);
    }

    /**
     * Links the identity to the account — nothing written, and false, when the identity is already
     * linked on this realm, to this account or another (the unique key backs this up).
     */
    public boolean insert(String realmId, String idUser, OidcIdentity identity, long linkedAt) {
        return executeUpdate(dbManager,
                "INSERT INTO userOidcLink (realmId, issuer, subject, idUser, providerId, linkedAt) "
                        + "SELECT ?, ?, ?, ?, ?, ? WHERE NOT EXISTS "
                        + "(SELECT 1 FROM userOidcLink WHERE realmId = ? AND issuer = ? AND subject = ?)",
                "Error linking an OIDC identity to idUser: " + idUser,
                realmId, identity.issuer(), identity.subject(), idUser, identity.providerId(), linkedAt,
                realmId, identity.issuer(), identity.subject()) > 0;
    }

    /** The last sign-in through this link — bookkeeping, never failing the sign-in. */
    public void touch(String realmId, String issuer, String subject, long usedAt) {
        JdbcSupport.executeUpdateQuiet(dbManager, "UPDATE userOidcLink SET lastUsedAt = ? WHERE realmId = ? AND issuer = ? AND subject = ?",
                "Error noting the use of an OIDC link", usedAt, realmId, issuer, subject);
    }

    /** @return whether that link belonged to this account and is gone */
    public boolean delete(String realmId, String idUser, String issuer, String subject) {
        return executeUpdate(dbManager,
                "DELETE FROM userOidcLink WHERE realmId = ? AND idUser = ? AND issuer = ? AND subject = ?",
                "Error removing an OIDC link of idUser: " + idUser, realmId, idUser, issuer, subject) > 0;
    }

    /** This account's links on one realm — part of erasing its data there (see Rgpd). */
    public void deleteForAccount(String realmId, String idUser) {
        executeUpdate(dbManager, "DELETE FROM userOidcLink WHERE realmId = ? AND idUser = ?",
                "Error removing the OIDC links of idUser: " + idUser, realmId, idUser);
    }

    /** Every realm's links of this identity — what a global erasure takes away. */
    public void deleteForIdentity(String idUser) {
        executeUpdate(dbManager, "DELETE FROM userOidcLink WHERE idUser = ?",
                "Error removing the OIDC links of idUser: " + idUser, idUser);
    }

    private static OidcLink toLink(ResultSet rs) throws SQLException {
        long lastUsedAt = rs.getLong("lastUsedAt");
        return new OidcLink(rs.getString("realmId"), rs.getString("idUser"),
                new OidcIdentity(rs.getString("issuer"), rs.getString("subject"), rs.getString("providerId")),
                rs.getLong("linkedAt"), rs.wasNull() ? null : lastUsedAt);
    }
}
