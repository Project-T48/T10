package com.projectt48.T10.db;

import static com.projectt48.T10.db.JdbcSupport.*;

/**
 * When every connection of an account on a realm was last cut (confUserRealm.connectionsCutAt) —
 * read by each session to know whether it opened before.
 */
public class ConnectionCutDataBase {

    private final DbManager dbManager;

    public ConnectionCutDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** The last cut, epoch milliseconds — 0 when there never was one, or no such account. */
    public long cutAt(String realmId, String idUser) {
        String sql = "SELECT connectionsCutAt FROM confUserRealm WHERE realmId = ? AND idUser = ?";
        return querySingle(dbManager, sql, rs -> rs.getLong("connectionsCutAt"), realmId, idUser).orElse(0L);
    }

    public void setCutAt(String realmId, String idUser, long cutAt) {
        String sql = "UPDATE confUserRealm SET connectionsCutAt = ? WHERE realmId = ? AND idUser = ?";
        executeUpdate(dbManager, sql, "Erreur lors de la coupure des connexions de l'idUser : " + idUser,
                cutAt, realmId, idUser);
    }
}
