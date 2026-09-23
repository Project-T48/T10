package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.RecordUserConnect;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Tag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers the admin backup/migration exports, and the import that reads the data export back. */
@Tag("platform")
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

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    @DisplayName("The data export covers every table the migrations create, and nothing else")
    void theExportCoversEveryTable() throws SQLException {
        // Three tables were added after the list was written and were silently left out of every
        // backup: refusals, finished registration steps, and erasure orders that must never be
        // lost.
        java.util.Set<String> schema = new java.util.TreeSet<>();
        try (Connection connection = dbManager.getConnection();
             ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(),
                     connection.getSchema(), "%", new String[]{"TABLE"})) {
            while (tables.next()) {
                String name = tables.getString("TABLE_NAME").toLowerCase(java.util.Locale.ROOT);
                if (!name.contains("schema_history")) {
                    schema.add(name);
                }
            }
        }
        java.util.Set<String> exported = new java.util.TreeSet<>();
        DatabaseTransferService.EXPORT_ORDER.forEach(t -> exported.add(t.toLowerCase(java.util.Locale.ROOT)));

        assertEquals(schema, exported);
    }

    @Test
    @DisplayName("The H2 export writes a script H2 itself can read back")
    void h2ExportProducesARunnableScript() throws IOException {
        Path target = tempDir.resolve("export-h2.sql");

        transferService.exportH2Script(target);

        assertTrue(Files.isRegularFile(target), "Le script H2 doit exister");
        String script = Files.readString(target, StandardCharsets.UTF_8);
        // SCRIPT emits DDL as well as data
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

        // 'o''1234abcd@example.com'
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
    @DisplayName("An H2 dump can be replayed by H2 itself into an empty database")
    void h2ExportRoundTripsThroughH2() throws IOException, SQLException {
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

    @Test
    @DisplayName("API tokens are part of the PostgreSQL export")
    void postgresExportCarriesApiTokens() throws IOException, SQLException {
        // The table was missing from the export: a migration lost every API token.
        String publicId = "pub-" + RUN_ID;
        try (Connection connection = dbManager.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO userApiToken (publicId, secretHash, idUser, idRealm, label, roles, createdAt) "
                    + "VALUES ('" + publicId + "', 'hash-" + RUN_ID + "', 'user-" + RUN_ID + "', '" + REALM + "', 'jeton', 'USER', 1)");
        }
        Path target = tempDir.resolve("export-tokens.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        assertTrue(script.contains("INSERT INTO userapitoken "), "Les jetons d'API doivent être exportés");
        assertTrue(script.contains("'" + publicId + "'"));
    }

    @Test
    @DisplayName("After the rows, each id sequence is moved past the ids imported")
    void postgresExportMovesSequencesPastTheImportedIds() throws IOException {
        // The rows keep their ids while the target's sequences start at 1: every insert after the
        // migration collided with a row already there.
        Path target = tempDir.resolve("export-sequences.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        int lastInsert = script.lastIndexOf("INSERT INTO ");
        int firstReset = script.indexOf("SELECT setval(pg_get_serial_sequence('confuser', 'id')");
        int commit = script.lastIndexOf("COMMIT;");
        assertTrue(firstReset > lastInsert, "Les séquences se replacent après toutes les lignes");
        assertTrue(commit > firstReset, "…et avant la fin de la transaction");
        assertTrue(script.contains("setval(pg_get_serial_sequence('userapitoken', 'id')"));
        assertFalse(script.contains("pg_get_serial_sequence('confencryptkeyvault'"),
                "Une table sans colonne id n'a pas de séquence à replacer");
    }

    // ===== Import =====

    @Test
    @DisplayName("An unreadable import file is refused before anything touches the database")
    void importRefusesAnUnreadableFile() {
        Path missing = tempDir.resolve("does-not-exist.sql");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> transferService.importData(missing));
        assertTrue(error.getMessage().contains("illisible"));
    }

    @Test
    @DisplayName("The data export is read back by the import, every statement of it")
    void dataExportIsReadBackByTheImport() throws IOException {
        Path target = tempDir.resolve("export-relu.sql");
        transferService.exportPostgresData(target);

        List<DatabaseTransferService.ImportRow> rows =
                DatabaseTransferService.parseDataExport(Files.readString(target, StandardCharsets.UTF_8));

        assertTrue(rows.stream().anyMatch(row -> row.table().equals("confuser")));
        assertTrue(rows.stream().flatMap(row -> row.values().stream())
                        .anyMatch(value -> QUOTED_EMAIL.equals(value.text())),
                "L'apostrophe doublée redevient une apostrophe");
    }

    @Test
    @DisplayName("A data file is imported, as parameterised inserts")
    void dataFileIsImported() throws IOException {
        String idUser = "imp-" + UUID.randomUUID();
        Path file = write("import-ok.sql", "-- T10 — export des données\nBEGIN;\n\n-- confUser\n"
                + "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', '" + idUser + "@example.com');\n\nCOMMIT;\n");

        assertEquals(1, transferService.importData(file));
        assertEquals(Optional.of(idUser), userDataBase.findIdUserByEmail(idUser + "@example.com"));
    }

    @Test
    @DisplayName("SQL that is not data is refused, and nothing is written — CREATE ALIAS was code run on the server")
    void sqlThatIsNotDataIsRefused() throws IOException {
        String idUser = "imp-" + UUID.randomUUID();
        Path file = write("import-alias.sql",
                "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', '" + idUser + "@example.com');\n"
                        + "CREATE ALIAS T10_EXEC AS 'String exec(String c) { return c; }';\n");

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> transferService.importData(file));

        assertTrue(refused.getMessage().contains("rien n'a été écrit"), refused.getMessage());
        assertTrue(userDataBase.findIdUserByEmail(idUser + "@example.com").isEmpty());
    }

    @Test
    @DisplayName("A table outside T10's is refused")
    void tableOutsideT10IsRefused() throws IOException {
        Path file = write("import-flyway.sql", "INSERT INTO flyway_schema_history (installed_rank) VALUES (999);\n");

        assertThrows(IllegalStateException.class, () -> transferService.importData(file));
    }

    @Test
    @DisplayName("A column the table does not have is refused, and the rows before it are not kept")
    void unknownColumnIsRefused() throws IOException {
        String idUser = "imp-" + UUID.randomUUID();
        Path file = write("import-colonne.sql",
                "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', '" + idUser + "@example.com');\n"
                        + "INSERT INTO confuser (iduser, email, motdepasse) VALUES ('x-" + idUser + "', 'y', 'z');\n");

        assertThrows(IllegalStateException.class, () -> transferService.importData(file));
        assertTrue(userDataBase.findIdUserByEmail(idUser + "@example.com").isEmpty());
    }

    @Test
    @DisplayName("One refused row takes back every row before it")
    void importIsAllOrNothing() throws IOException {
        String idUser = "imp-" + UUID.randomUUID();
        Path file = write("import-doublon.sql",
                "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', '" + idUser + "@example.com');\n"
                        + "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', 'autre-" + idUser + "@example.com');\n");

        assertThrows(IllegalStateException.class, () -> transferService.importData(file));
        assertTrue(userDataBase.findIdUserByEmail(idUser + "@example.com").isEmpty());
    }

    @Test
    @DisplayName("After an import, new rows get ids past the ones imported")
    void idCountersMovePastImportedIds() throws IOException, SQLException {
        long imported = maxId("confUserSetting") + 1_000;
        Path file = write("import-ids.sql", "INSERT INTO confusersetting (id, iduser, settingkey, settingvalue) VALUES ("
                + imported + ", 'imp-" + UUID.randomUUID() + "', 'theme', 'true');\n");

        transferService.importData(file);

        String other = "imp-" + UUID.randomUUID();
        new UserSettingDataBase(dbManager).saveOrUpdateSetting(other, "theme", "false");
        assertTrue(idOf(other) > imported, "Une ligne ajoutée après l'import ne doit pas reprendre un identifiant importé");
    }

    private static long maxId(String table) throws SQLException {
        try (Connection connection = dbManager.getConnection();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COALESCE(MAX(id), 0) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long idOf(String idUser) throws SQLException {
        try (Connection connection = dbManager.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT id FROM confUserSetting WHERE idUser = ?")) {
            statement.setString(1, idUser);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        }
    }

    @Test
    @DisplayName("Only an H2 reached over the network counts as remote")
    void remoteH2UrlsAreRecognised() {
        assertTrue(DatabaseTransferService.isRemoteH2Url("jdbc:h2:tcp://db.interne:9092/dbConfiguration"));
        assertTrue(DatabaseTransferService.isRemoteH2Url("jdbc:h2:ssl://db.interne/dbConfiguration"));
        assertFalse(DatabaseTransferService.isRemoteH2Url("jdbc:h2:C:/data/DB/dbConfiguration;CIPHER=AES256"));
        assertFalse(DatabaseTransferService.isRemoteH2Url("jdbc:h2:mem:t10"));
    }

    @Test
    @DisplayName("The test database is an embedded H2")
    void testDatabaseIsAnEmbeddedH2() {
        assertTrue(transferService.isEmbeddedH2());
    }
}
