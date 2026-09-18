package com.projectt48.T10.db;

import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.records.AccountCheckVerif;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

import static com.projectt48.T10.db.JdbcSupport.*;

public class AccountVerifiedDbManager {

    private final AccountDbManager dbManager;

    public AccountVerifiedDbManager(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    private static Long nullIfAbsent(long value) {
        return value == -1 ? null : value;
    }

    private static AccountCheckVerif toInfoNoBlob(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new AccountCheckVerif(
                rs.getString("idRequest"),
                rs.getString("email"),
                "",
                StatusAccountInVerify.valueOf(rs.getString("StatusRequest")),
                rs.getLong("createdAt"),
                rs.getLong("lastModif"));
    }

    private Optional<String> findBlob(String email, String idRequest) {
        return querySingle(dbManager, "SELECT blobAccount FROM confAccountBlobVerif WHERE email = ? AND idRequest = ?",
                rs -> rs.getString("blobAccount"), email, idRequest);
    }

    public Optional<StatusAccountInVerify> findStatus(String email, String idRequest) {
        // Correction de la colonne : StatusRequest au lieu de StatusAccountInVerify
        return querySingle(dbManager, "SELECT StatusRequest FROM confAccountBlobVerif WHERE email = ? AND idRequest = ?",
                rs -> StatusAccountInVerify.valueOf(rs.getString("StatusRequest")), email, idRequest);
    }

    public Optional<AccountCheckVerif> findRecordNoBlob(String email, String idRequest) {
        return querySingle(dbManager, selectColumns() + " WHERE email = ? AND idRequest = ?", AccountVerifiedDbManager::toInfoNoBlob, email, idRequest);
    }

    public List<AccountCheckVerif> findListRecordNoBlob(String email) {
        return queryList(dbManager, selectColumns() + " WHERE email = ? ORDER BY createdAt DESC", AccountVerifiedDbManager::toInfoNoBlob, email);
    }

    public void insert(AccountCheckVerif record) {
        executeUpdate(dbManager,
                "INSERT INTO confAccountBlobVerif (idRequest, email, StatusRequest, blobAccount, createdAt, lastModif)"
                        + " VALUES (?, ?, ?, ?, ?, ?)",
                "Erreur lors de la PREPARATION DE CREATION DE COMPTE pour l'email : " + record.email(),
                record.idRequest(),
                record.email(),
                record.StatusRequest().name(),
                record.blobAccount(),
                record.createdAt(),
                nullIfAbsent(record.lastModif()));
    }

    public void updateLastModif(String idRequest, String email, long epochMillis) {
        executeUpdateQuiet(dbManager, "UPDATE confAccountBlobVerif SET lastModif = ? WHERE idRequest = ? AND email = ?",
                "Erreur lors de la mise à jour de lastModif by email - idRequest: " + email + "-" + idRequest,
                epochMillis, idRequest, email);
    }

    public void updateStatut(String idRequest, String email, StatusAccountInVerify statusAccountInVerify) {
        executeUpdateQuiet(dbManager, "UPDATE confAccountBlobVerif SET StatusRequest = ? WHERE idRequest = ? AND email = ?",
                "Erreur lors de la mise à jour de StatusRequest by email - idRequest: " + email + "-" + idRequest,
                statusAccountInVerify.name(), idRequest, email);
    }

    public Optional<String> selectAndDeleteBlob(String idRequest, String email) {
        Optional<String> blob = findBlob(email, idRequest);
        executeUpdate(dbManager, "UPDATE confAccountBlobVerif SET blobAccount = NULL WHERE idRequest = ? AND email = ?",
                "Erreur lors de la suppression du blob : ", idRequest, email);
        return blob;
    }

    public void deleteOneEntry(String idRequest, String email) {
        deleteEntry(" WHERE idRequest = ? AND email = ?", idRequest, email);
    }

    public void deleteAllEntryForEmail(String email) {
        List<String> entry = queryList(dbManager, "SELECT idRequest FROM confAccountBlobVerif WHERE email = ?",
                rs -> rs.getString("idRequest"), email);
        for (String idRequest : entry) {
            deleteOneEntry(idRequest, email);
        }
    }

    private String selectColumns() {
        return "SELECT idRequest, email, StatusRequest, createdAt, lastModif FROM confAccountBlobVerif";
    }

    private void deleteEntry(String where, Object... params) {
        executeUpdate(dbManager, "DELETE FROM confAccountBlobVerif" + where,
                "Erreur lors de la suppression : ", params);
    }
}