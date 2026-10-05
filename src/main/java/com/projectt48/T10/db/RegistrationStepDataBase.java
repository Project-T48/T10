package com.projectt48.T10.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/**
 * confUserRegistrationStep — which of its realm's declared steps an account has finished (see the
 * migration, and {@link com.projectt48.T10.interfaces.RegistrationStepsSupport}).
 */
public class RegistrationStepDataBase {

    /** Standard SQLState of a unique-constraint violation, which H2 and PostgreSQL both answer. */
    private static final String UNIQUE_VIOLATION = "23505";

    private final DbManager dbManager;

    public RegistrationStepDataBase(DbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** The steps this account has finished on this realm, by view class name. */
    public List<String> findCompleted(String realmId, String idUser) {
        return queryList(dbManager,
                "SELECT stepView FROM confUserRegistrationStep WHERE realmId = ? AND idUser = ?",
                rs -> rs.getString("stepView"), realmId, idUser);
    }

    /**
     * Records a step as finished. A step already recorded is the same fact, not an error: two tabs
     * finishing it together, a double click — the unique constraint decides, not a read before it.
     */
    public void markCompleted(String realmId, String idUser, String stepView, long completedAt) {
        try (Connection connection = dbManager.getConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO confUserRegistrationStep (realmId, idUser, stepView, completedAt) VALUES (?, ?, ?, ?)")) {
            insert.setString(1, realmId);
            insert.setString(2, idUser);
            insert.setString(3, stepView);
            insert.setLong(4, completedAt);
            insert.executeUpdate();
        } catch (SQLException e) {
            if (UNIQUE_VIOLATION.equals(e.getSQLState())) {
                return;
            }
            throw JdbcSupport.failure("Error saving the registration step " + stepView
                    + " for idUser: " + idUser, e);
        }
    }

    /**
     * Forgets what this account had finished on this realm — part of erasing its data for that
     * realm (see Rgpd).
     */
    public void deleteForAccount(String realmId, String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM confUserRegistrationStep WHERE realmId = ? AND idUser = ?",
                "Error deleting the registration steps for idUser: " + idUser,
                realmId, idUser);
    }

    /** Every realm's record for this identity — what a global erasure takes away. */
    public void deleteForIdentity(String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM confUserRegistrationStep WHERE idUser = ?",
                "Error deleting the registration steps for idUser: " + idUser,
                idUser);
    }
}
