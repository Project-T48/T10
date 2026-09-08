package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.RecordUserConnect;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Covers the admin backup/migration exports. Both are run against the real H2 test database with
 * real rows in it — the escaping and the table ordering are the whole point, and a mocked
 * ResultSet would only confirm the test's own assumptions about JDBC.
 * <p>
 * Rows are namespaced by RUN_ID for the usual reason (see UserDataBaseSearchTest): the H2 file
 * survives between `mvn test` runs.
 */
class DatabaseTransferServiceTest extends DatabaseTestBase {

    private static final String RUN_ID = UUID.randomUUID().toString().substring(0, 8);
    private static final String REALM = "realm-transfer-" + RUN_ID;
    private static final String EMAIL = "dump-" + RUN_ID + "@example.com";

    /** An email carrying the one character PostgreSQL literals must escape. */
    private static final String QUOTED_EMAIL = "o'" + RUN_ID + "@example.com";

    private static DatabaseTransferService transferService;
    private static UserDataBase userDataBase;

    @TempDir
    Path tempDir;

    @BeforeAll
    static void seed() {
        transferService = new DatabaseTransferService(dbManager);
        userDataBase = new UserDataBase(dbManager);

        createUser("dump-" + RUN_ID, EMAIL);
        createUser("quoted-" + RUN_ID, QUOTED_EMAIL);
    }

    private static void createUser(String username, String email) {
        String idUser = "user-" + UUID.randomUUID();
        userDataBase.createGlobalUser(idUser, email);
        userDataBase.linkUserToRealm(REALM,
                new RecordUserConnect(idUser, username, "MotDePasse2024!", null),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
    }

    @Test
    @DisplayName("The H2 export writes a script H2 itself can read back")
    void h2ExportProducesARunnableScript() throws IOException {
        Path target = tempDir.resolve("export-h2.sql");

        transferService.exportH2Script(target);

        assertTrue(Files.isRegularFile(target), "Le script H2 doit exister");
        String script = Files.readString(target, StandardCharsets.UTF_8);
        // SCRIPT emits DDL as well as data — that is what makes it restorable on its own.
        assertTrue(script.contains("CREATE"), "Le dump H2 doit contenir le schéma");
        assertTrue(script.contains("INSERT INTO"), "Le dump H2 doit contenir les données");
    }

    @Test
    @DisplayName("The PostgreSQL export writes data only, never DDL")
    void postgresExportIsDataOnly() throws IOException {
        Path target = tempDir.resolve("export-pg.sql");

        transferService.exportPostgresData(target);

        String script = Files.readString(target, StandardCharsets.UTF_8);
        assertTrue(script.startsWith("--"), "Le fichier commence par son en-tête explicatif");
        assertTrue(script.contains("BEGIN;"), "Les INSERT sont enveloppés dans une transaction");
        assertTrue(script.trim().endsWith("COMMIT;"), "…et la transaction est refermée");
        assertTrue(script.contains("INSERT INTO confuser"), "Les utilisateurs doivent être exportés");

        // The schema belongs to Flyway: emitting DDL here would drift from the migration files.
        assertFalse(script.contains("CREATE TABLE"), "Le schéma est créé par Flyway, pas par l'export");
        assertFalse(script.contains("ALTER TABLE"), "Aucun DDL ne doit être émis");
    }

    @Test
    @DisplayName("A single quote in a value is doubled, not backslash-escaped")
    void postgresExportEscapesSingleQuotes() throws IOException {
        Path target = tempDir.resolve("export-quotes.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        // 'o''1234abcd@example.com' — PostgreSQL's only escaping under standard_conforming_strings.
        assertTrue(script.contains("'o''" + RUN_ID + "@example.com'"),
                "L'apostrophe doit être doublée dans le littéral SQL");
        assertFalse(script.contains("\\'"),
                "Aucun échappement par antislash : il corromprait les blobs chiffrés");
    }

    @Test
    @DisplayName("Tables are written in dependency order so a restore never breaks a foreign key")
    void postgresExportRespectsDependencyOrder() throws IOException {
        Path target = tempDir.resolve("export-order.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        int globalUser = script.indexOf("INSERT INTO confuser ");
        int realmLink = script.indexOf("INSERT INTO confuserrealm ");
        assertTrue(globalUser >= 0 && realmLink >= 0, "Les deux tables doivent apparaître");
        assertTrue(globalUser < realmLink,
                "confUser doit précéder confUserRealm, qui le référence");
    }

    @Test
    @DisplayName("Flyway's own history is never exported")
    void flywayHistoryIsExcluded() throws IOException {
        Path target = tempDir.resolve("export-flyway.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        // Copying it over would make Flyway believe migrations ran on the target that never did.
        assertFalse(script.toLowerCase().contains("flyway_schema_history"),
                "La table d'historique Flyway ne doit jamais être exportée");
    }

    @Test
    @DisplayName("An unreadable import file is refused before anything touches the database")
    void importRefusesAnUnreadableFile() {
        Path missing = tempDir.resolve("does-not-exist.sql");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> transferService.importH2Script(missing));
        assertTrue(error.getMessage().contains("illisible"));
    }

    @Test
    @DisplayName("An exported H2 script can be replayed into an empty database")
    void h2ExportRoundTripsThroughImport() throws IOException, SQLException {
        Path target = tempDir.resolve("round-trip.sql");
        transferService.exportH2Script(target);

        // A separate in-memory database, so the replay cannot disturb the shared test data.
        String url = "jdbc:h2:mem:transfer-" + RUN_ID + ";DB_CLOSE_DELAY=-1";
        try (Connection connection = java.sql.DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {

            statement.execute("RUNSCRIPT FROM '" + target.toAbsolutePath() + "'");

            try (var rs = statement.executeQuery(
                    "SELECT COUNT(*) FROM confUser WHERE email IS NOT NULL")) {
                assertTrue(rs.next());
                assertTrue(rs.getInt(1) > 0, "Le dump rejoué doit contenir des utilisateurs");
            }
            statement.execute("SHUTDOWN");
        }
    }

    @Test
    @DisplayName("The PostgreSQL export renders a NULL column as NULL, not as the string 'null'")
    void nullsAreRenderedAsSqlNull() throws IOException {
        Path target = tempDir.resolve("export-nulls.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        assertFalse(script.contains("'null'"),
                "Une colonne vide doit produire NULL, pas le littéral 'null'");
    }
}
