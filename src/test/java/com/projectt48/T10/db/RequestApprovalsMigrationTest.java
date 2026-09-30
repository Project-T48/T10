package com.projectt48.T10.db;

import com.projectt48.T10.enums.StatusAccountInVerify;
import com.projectt48.T10.records.StoredAccountRequest;
import org.flywaydb.core.Flyway;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * V6 replaces a request's single status with one agreement per party: the requests filed before
 * must come out with what the rule of their time amounted to.
 */
@Tag("platform")
class RequestApprovalsMigrationTest {

    private static final String KNOWN = "connu@example.com";
    private static final String NEW = "neuf@example.com";

    private static JdbcDataSource freshH2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:t10-approvals-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        return dataSource;
    }

    private static void insert(Statement statement, String idRequest, String email, String status, boolean document)
            throws SQLException {
        statement.executeUpdate("INSERT INTO confAccountBlobVerif (idRequest, realmId, email, statusRequest, blobAccount,"
                + " createdAt) VALUES ('" + idRequest + "', 'T11', '" + email + "', '" + status + "', "
                + (document ? "'document'" : "NULL") + ", 0)");
    }

    @Test
    @DisplayName("Requests filed before get the agreements the rule of their time amounted to")
    void legacyRequestsKeepTheirRule() throws SQLException {
        DataSource dataSource = freshH2();
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration/T10")
                .placeholders(Map.of("idColumnDefinition", "INT AUTO_INCREMENT PRIMARY KEY"))
                .target("5")
                .load()
                .migrate();
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO confUser (idUser, email) VALUES ('identite', '" + KNOWN + "')");
            insert(statement, "attend-titulaire", KNOWN, "noVerified", true);
            insert(statement, "attend-realm", NEW, "noVerified", true);
            insert(statement, "cree", KNOWN, "verified", false);
            insert(statement, "refus-titulaire", KNOWN, "rejected", false);
            insert(statement, "refus-realm", NEW, "rejected", false);
            insert(statement, "leve-titulaire", KNOWN, "reopened", false);
            insert(statement, "illisible", NEW, "etatInconnu", false);
        }

        // T10's own manager takes the base from there, V6 included, and reads it back.
        AccountVerifiedDataBase requests = new AccountVerifiedDataBase(new AccountDbManager(dataSource));

        // Known address: its owner decided, alone.
        assertRow(requests, KNOWN, "attend-titulaire", StatusAccountInVerify.noVerified, StatusAccountInVerify.verified,
                StatusAccountInVerify.noVerified);
        // New address: the realm decided.
        assertRow(requests, NEW, "attend-realm", StatusAccountInVerify.verified, StatusAccountInVerify.noVerified,
                StatusAccountInVerify.noVerified);
        assertRow(requests, KNOWN, "cree", StatusAccountInVerify.verified, StatusAccountInVerify.verified,
                StatusAccountInVerify.verified);
        assertRow(requests, KNOWN, "refus-titulaire", StatusAccountInVerify.rejected, StatusAccountInVerify.verified,
                StatusAccountInVerify.rejected);
        assertRow(requests, NEW, "refus-realm", StatusAccountInVerify.verified, StatusAccountInVerify.rejected,
                StatusAccountInVerify.rejected);
        assertRow(requests, KNOWN, "leve-titulaire", StatusAccountInVerify.reopened, StatusAccountInVerify.verified,
                StatusAccountInVerify.reopened);
        // A status nobody could interpret stays a refusal, as it was read before.
        assertRow(requests, NEW, "illisible", StatusAccountInVerify.rejected, StatusAccountInVerify.verified,
                StatusAccountInVerify.rejected);
    }

    private static void assertRow(AccountVerifiedDataBase requests, String email, String idRequest,
                                  StatusAccountInVerify user, StatusAccountInVerify admin,
                                  StatusAccountInVerify status) {
        StoredAccountRequest row = requests.findRecordNoBlob(email, idRequest).orElseThrow();
        assertEquals(user, row.requestApprovalUser(), idRequest + " : accord du titulaire");
        assertEquals(admin, row.requestApprovalAdmin(), idRequest + " : accord de l'administrateur");
        assertEquals(status, row.statusRequest(), idRequest + " : état de la demande");
    }
}
