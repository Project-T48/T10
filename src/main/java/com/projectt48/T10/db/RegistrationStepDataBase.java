package com.projectt48.T10.db;

import java.util.List;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/**
 * confUserRegistrationStep — which of its realm's declared steps an account has finished (see the
 * migration, and {@link com.projectt48.T10.interfaces.RegistrationStepsSupport}).
 * <p>
 * Rows are facts, never answers: what a step collected belongs to the host, in the host's own
 * tables. All that is kept here is that it reported done, which is what decides whether the account
 * is usable.
 */
public class RegistrationStepDataBase {

    private final AccountDbManager dbManager;

    public RegistrationStepDataBase(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /** The steps this account has finished on this realm, by view class name. */
    public List<String> findCompleted(String realmId, String idUser) {
        return queryList(dbManager,
                "SELECT stepView FROM confUserRegistrationStep WHERE realmId = ? AND idUser = ?",
                rs -> rs.getString("stepView"), realmId, idUser);
    }

    /**
     * Records a step as finished. Idempotent: a step reported done twice — a double click, a page
     * reopened on a step already answered — is the same fact, not an error, and the unique index is
     * what says so.
     */
    public void markCompleted(String realmId, String idUser, String stepView, long completedAt) {
        if (findCompleted(realmId, idUser).contains(stepView)) {
            return;
        }
        executeUpdate(dbManager,
                "INSERT INTO confUserRegistrationStep (realmId, idUser, stepView, completedAt) VALUES (?, ?, ?, ?)",
                "Erreur lors de l'enregistrement de l'étape d'inscription " + stepView
                        + " pour l'idUser : " + idUser,
                realmId, idUser, stepView, completedAt);
    }

    /**
     * Forgets what this account had finished on this realm — part of erasing its data for that
     * realm (see Rgpd). An account that comes back is a new account, and answers the steps again.
     */
    public void deleteForAccount(String realmId, String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM confUserRegistrationStep WHERE realmId = ? AND idUser = ?",
                "Erreur lors de la suppression des étapes d'inscription pour l'idUser : " + idUser,
                realmId, idUser);
    }

    /** Every realm's record for this identity — what a global erasure takes away. */
    public void deleteForIdentity(String idUser) {
        executeUpdate(dbManager,
                "DELETE FROM confUserRegistrationStep WHERE idUser = ?",
                "Erreur lors de la suppression des étapes d'inscription pour l'idUser : " + idUser,
                idUser);
    }
}
