package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.h2.jdbcx.JdbcDataSource;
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
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Covers the admin backup/migration exports, and the restore that reads the data export back. */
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
        userDataBase = new UserDataBase(dbManager, vault);

        createUser("dump-" + RUN_ID, EMAIL);
        createUser("quoted-" + RUN_ID, QUOTED_EMAIL);
    }

    private static void createUser(String username, String email) {
        String idUser = "user-" + UUID.randomUUID();
        userDataBase.createGlobalUser(idUser, email);
        userDataBase.linkUserToRealm(REALM,
                new UserCredentials(idUser, username, "MotDePasse2024!", null),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
    }

    private Path write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file;
    }

    @Test
    @DisplayName("Each database's export covers every table its migrations create, and nothing else")
    void theExportCoversEveryTable() throws SQLException {
        // Three tables were added after the list was written and were silently left out of every
        // backup: refusals, finished registration steps, and erasure orders that must never be
        // lost.
        for (DbStore store : List.of(T10Databases.ACCOUNTS, T10Databases.VAULT, T10Databases.CONFIGURATION)) {
            java.util.Set<String> schema = new java.util.TreeSet<>();
            try (Connection connection = databases.get(store).getConnection();
                 ResultSet tables = connection.getMetaData().getTables(connection.getCatalog(),
                         connection.getSchema(), "%", new String[]{"TABLE"})) {
                while (tables.next()) {
                    String name = tables.getString("TABLE_NAME").toLowerCase(java.util.Locale.ROOT);
                    if (!name.equals(store.historyTable())) {
                        schema.add(name);
                    }
                }
            }
            java.util.Set<String> exported = new java.util.TreeSet<>();
            store.tables().forEach(t -> exported.add(t.toLowerCase(java.util.Locale.ROOT)));

            assertEquals(schema, exported, "Database " + store.name());
        }
    }

    @Test
    @DisplayName("The H2 export writes a script H2 itself can read back")
    void h2ExportProducesARunnableScript() throws IOException {
        Path target = tempDir.resolve("export-h2.sql");

        transferService.exportH2Script(target);

        assertTrue(Files.isRegularFile(target), "The H2 script must exist");
        String script = Files.readString(target, StandardCharsets.UTF_8);
        // SCRIPT emits DDL as well as data
        assertTrue(script.contains("CREATE"), "The H2 dump must contain the schema");
        assertTrue(script.contains("INSERT INTO"), "The H2 dump must contain the data");
    }

    @Test
    @DisplayName("The PostgreSQL export writes data only, never DDL")
    void postgresExportIsDataOnly() throws IOException {
        Path target = tempDir.resolve("export-pg.sql");

        transferService.exportPostgresData(target);

        String script = Files.readString(target, StandardCharsets.UTF_8);
        assertTrue(script.startsWith("--"), "The file starts with its explanatory header");
        assertTrue(script.contains("BEGIN;"), "The INSERTs are wrapped in a transaction");
        assertTrue(script.trim().endsWith("COMMIT;"), "…and the transaction is closed again");
        assertTrue(script.contains("INSERT INTO confuser"), "The users must be exported");

        // The schema belongs to Flyway: emitting DDL here would drift from the migration files.
        assertFalse(script.contains("CREATE TABLE"), "The schema is created by Flyway, not by the export");
        assertFalse(script.contains("ALTER TABLE"), "No DDL must be emitted");
    }

    @Test
    @DisplayName("A single quote in a value is doubled, not backslash-escaped")
    void postgresExportEscapesSingleQuotes() throws IOException {
        Path target = tempDir.resolve("export-quotes.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        // 'o''1234abcd@example.com'
        assertTrue(script.contains("'o''" + RUN_ID + "@example.com'"),
                "The apostrophe must be doubled in the SQL literal");
        assertFalse(script.contains("\\'"),
                "No backslash escaping: it would corrupt the encrypted blobs");
    }

    @Test
    @DisplayName("Tables are written in dependency order so a restore never breaks a foreign key")
    void postgresExportRespectsDependencyOrder() throws IOException {
        Path target = tempDir.resolve("export-order.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        int globalUser = script.indexOf("INSERT INTO confuser ");
        int realmLink = script.indexOf("INSERT INTO confuserrealm ");
        assertTrue(globalUser >= 0 && realmLink >= 0, "Both tables must appear");
        assertTrue(globalUser < realmLink,
                "confUser must precede confUserRealm, which references it");
    }

    @Test
    @DisplayName("Flyway's own history is never exported")
    void flywayHistoryIsExcluded() throws IOException {
        Path target = tempDir.resolve("export-flyway.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        // Copying it over would make Flyway believe migrations ran on the target that never did.
        assertFalse(script.toLowerCase().contains("t10_history"),
                "The Flyway history table must never be exported");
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
                assertTrue(rs.getInt(1) > 0, "The replayed dump must contain users");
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
                "An empty column must produce NULL, not the literal 'null'");
    }

    @Test
    @DisplayName("API tokens are part of the PostgreSQL export")
    void postgresExportCarriesApiTokens() throws IOException, SQLException {
        // The table was missing from the export: a migration lost every API token.
        String publicId = "pub-" + RUN_ID;
        try (Connection connection = dbManager.getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO userApiToken (publicId, secretHash, idUser, idRealm, label, roles, createdAt) "
                    + "VALUES ('" + publicId + "', 'hash-" + RUN_ID + "', 'user-" + RUN_ID + "', '" + REALM + "', 'token', 'USER', 1)");
        }
        Path target = tempDir.resolve("export-tokens.sql");

        transferService.exportPostgresData(target);
        String script = Files.readString(target, StandardCharsets.UTF_8);

        assertTrue(script.contains("INSERT INTO userapitoken "), "The API tokens must be exported");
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
        assertTrue(firstReset > lastInsert, "The sequences are reset after all the rows");
        assertTrue(commit > firstReset, "…and before the end of the transaction");
        assertTrue(script.contains("setval(pg_get_serial_sequence('userapitoken', 'id')"));
        assertFalse(script.contains("pg_get_serial_sequence('confencryptkeyvault'"),
                "A table without an id column has no sequence to reset");
    }

    // ===== Restore =====
    // A restore empties the database it replaces: each test below works on a accounts database of
    // its own, never on the one the other tests share.

    private static final String ACCOUNTS_EXPORT = "-- T10 — data export in PostgreSQL format.\n"
            + "-- T10 base : accounts\n-- T10 moteurs : h2-postgres\nBEGIN;\n\n";

    private static DbManager isolatedAccounts() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:t10-restore-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        return new DbManager(T10Databases.ACCOUNTS, dataSource);
    }

    private static DbManager isolatedWithUser(String idUser) throws SQLException {
        DbManager accounts = isolatedAccounts();
        try (Connection connection = accounts.getConnection();
             PreparedStatement statement = connection.prepareStatement("INSERT INTO confUser (idUser, email) VALUES (?, ?)")) {
            statement.setString(1, idUser);
            statement.setString(2, idUser + "@example.com");
            statement.executeUpdate();
        }
        return accounts;
    }

    private static boolean hasUser(DbManager accounts, String idUser) throws SQLException {
        try (Connection connection = accounts.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM confUser WHERE idUser = ?")) {
            statement.setString(1, idUser);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static String insertUser(String idUser) {
        return "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', '" + idUser + "@example.com');\n";
    }

    @Test
    @DisplayName("An unreadable file is refused before anything touches the database")
    void restoreRefusesAnUnreadableFile() {
        Path missing = tempDir.resolve("does-not-exist.sql");

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> transferService.replaceData(missing));
        assertTrue(error.getMessage().contains("unreadable"));
    }

    @Test
    @DisplayName("The data export is read back, every statement of it")
    void dataExportIsReadBack() throws IOException {
        Path target = tempDir.resolve("export-relu.sql");
        transferService.exportPostgresData(target);

        List<DatabaseTransferService.ImportRow> rows =
                transferService.parseDataExport(Files.readString(target, StandardCharsets.UTF_8));

        assertTrue(rows.stream().anyMatch(row -> row.table().equals("confuser")));
        assertTrue(rows.stream().flatMap(row -> row.values().stream())
                        .anyMatch(value -> QUOTED_EMAIL.equals(value.text())),
                "The doubled apostrophe becomes an apostrophe again");
    }

    @Test
    @DisplayName("A restore replaces the database: what the export does not carry is gone")
    void restoreReplacesTheDatabase() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        String restored = "restaure-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);

        assertEquals(1, new DatabaseTransferService(accounts).replaceData(ACCOUNTS_EXPORT + insertUser(restored) + "\nCOMMIT;\n"));

        assertTrue(hasUser(accounts, restored));
        assertFalse(hasUser(accounts, before), "A restore replaces the database, it does not add to it");
    }

    @Test
    @DisplayName("An installation's export restores into another, row for row")
    void exportRestoresIntoAnother() throws IOException, SQLException {
        Path export = tempDir.resolve("aller-retour.sql");
        transferService.exportPostgresData(export);
        DbManager accounts = isolatedAccounts();

        new DatabaseTransferService(accounts).replaceData(export);

        assertEquals(userDataBase.findIdUserByEmail(EMAIL).orElseThrow(),
                new UserDataBase(accounts, vault).findIdUserByEmail(EMAIL).orElseThrow());
    }

    @Test
    @DisplayName("The export of an empty database restores to an empty one")
    void emptyExportEmptiesTheDatabase() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);

        assertEquals(0, new DatabaseTransferService(accounts).replaceData(ACCOUNTS_EXPORT + "COMMIT;\n"));
        assertFalse(hasUser(accounts, before));
    }

    @Test
    @DisplayName("Another database's export is refused, even an empty one")
    void anotherDatabasesExportIsRefused() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new DatabaseTransferService(accounts).replaceData("-- T10 base : vault\nBEGIN;\nCOMMIT;\n"));

        assertTrue(refused.getMessage().contains("vault"), refused.getMessage());
        assertTrue(hasUser(accounts, before));
    }

    @Test
    @DisplayName("A file that names no database must carry rows: anything else is not an export")
    void unnamedEmptyFileIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> transferService.checkDataExport("-- T10 moteurs : h2-postgres\nBEGIN;\nCOMMIT;\n"));

        assertTrue(refused.getMessage().contains("not a T10 data export"), refused.getMessage());
    }

    // ===== Engines =====
    // An export names the engines it suits, and a save is refused for a database that will not run
    // on one of them: no operation that could not be applied later is accepted now.

    @Test
    @DisplayName("The data export suits both engines, the native H2 script H2 alone — and says so in its header")
    void exportsNameTheEnginesTheySuit() throws IOException {
        Path data = tempDir.resolve("engines-data.sql");
        Path script = tempDir.resolve("engines-script.sql");

        transferService.exportPostgresData(data);
        transferService.exportH2Script(script);

        assertEquals(java.util.Optional.of(java.util.EnumSet.allOf(DbEngine.class)),
                DbEngine.declaredBy(Files.readString(data, StandardCharsets.UTF_8)));
        assertEquals(java.util.Optional.of(java.util.EnumSet.of(DbEngine.H2)),
                DbEngine.declaredBy(Files.readString(script, StandardCharsets.UTF_8)));
    }

    @Test
    @DisplayName("The data export is accepted whichever engine the database runs on")
    void dataExportSuitsBothEngines() throws IOException {
        Path data = tempDir.resolve("both-engines.sql");
        transferService.exportPostgresData(data);
        String content = Files.readString(data, StandardCharsets.UTF_8);

        assertTrue(transferService.checkDataExport(content, DbEngine.H2) > 0);
        assertTrue(transferService.checkDataExport(content, DbEngine.POSTGRES) > 0);
    }

    @Test
    @DisplayName("An export that names no engine is refused with the reason — it is exported again, not guessed at")
    void exportWithoutEngineIsRefused() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);
        String old = "-- T10 base : accounts\nBEGIN;\n\n" + insertUser("old-" + UUID.randomUUID()) + "\nCOMMIT;\n";

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new DatabaseTransferService(accounts).replaceData(old));

        assertTrue(refused.getMessage().contains("does not say which engines it suits"), refused.getMessage());
        assertTrue(refused.getMessage().contains("0.0.143"), refused.getMessage());
        assertTrue(hasUser(accounts, before), "Nothing is emptied when the file is refused");
    }

    @Test
    @DisplayName("An export for H2 alone is refused where the database will run on PostgreSQL, and says why")
    void h2OnlyExportIsRefusedForPostgres() {
        String h2Only = "-- T10 base : accounts\n-- T10 moteurs : h2\nBEGIN;\nCOMMIT;\n";

        DatabaseTransferService accounts = new DatabaseTransferService(isolatedAccounts());

        assertEquals(0, accounts.checkDataExport(h2Only, DbEngine.H2));
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> accounts.checkDataExport(h2Only, DbEngine.POSTGRES));

        assertTrue(refused.getMessage().contains("suits h2 only"), refused.getMessage());
        assertTrue(refused.getMessage().contains("runs on postgres"), refused.getMessage());
    }

    @Test
    @DisplayName("The store is checked before the engine: another database's export is refused for that")
    void storeIsCheckedBeforeEngine() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> transferService.checkDataExport("-- T10 base : vault\nBEGIN;\nCOMMIT;\n", DbEngine.H2));

        assertTrue(refused.getMessage().contains("vault"), refused.getMessage());
    }

    @Test
    @DisplayName("An engine this T10 does not know is refused as a newer export")
    void unknownEngineIsRefused() {
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> transferService
                .checkDataExport("-- T10 base : accounts\n-- T10 moteurs : h2-oracle\nBEGIN;\nCOMMIT;\n", DbEngine.H2));

        assertTrue(refused.getMessage().contains("oracle"), refused.getMessage());
    }

    @Test
    @DisplayName("A database runs on the engine it is open on, until a target is saved for the next start")
    void expectedEngineFollowsThePendingTarget() {
        DatabaseTransferService accounts = new DatabaseTransferService(isolatedAccounts());
        assertEquals(DbEngine.H2, accounts.engine());
        assertEquals(DbEngine.H2, accounts.expectedEngine());

        try {
            com.projectt48.T10.functions.DbTargetConfigStore.saveTempo(T10Databases.ACCOUNTS,
                    com.projectt48.T10.records.DbConfig.update(com.projectt48.T10.enums.DatabaseType.POSTGRESQL_REMOTE,
                            "db.test", 5432, "t10", "database-password", 2, 10, 30_000L));

            assertEquals(DbEngine.H2, accounts.engine(), "What is open does not change before the restart");
            assertEquals(DbEngine.POSTGRES, accounts.expectedEngine());
            JdbcDataSource vaultSource = new JdbcDataSource();
            vaultSource.setURL("jdbc:h2:mem:t10-engine-vault-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
            vaultSource.setUser("sa");
            assertEquals(DbEngine.H2, new DatabaseTransferService(new DbManager(T10Databases.VAULT, vaultSource))
                    .expectedEngine(), "Each database has its own target");
        } finally {
            T10Databases.STORES.forEach(com.projectt48.T10.functions.DbTargetConfigStore::clear);
        }
    }

    @Test
    @DisplayName("SQL that is not data is refused, and nothing changes — CREATE ALIAS was code run on the server")
    void sqlThatIsNotDataIsRefused() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);
        String content = ACCOUNTS_EXPORT + insertUser("imp-" + UUID.randomUUID())
                + "CREATE ALIAS T10_EXEC AS 'String exec(String c) { return c; }';\n";

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> new DatabaseTransferService(accounts).replaceData(content));

        assertTrue(refused.getMessage().contains("nothing was written"), refused.getMessage());
        assertTrue(hasUser(accounts, before), "Nothing is emptied when the file is refused");
    }

    @Test
    @DisplayName("A table outside T10's is refused")
    void tableOutsideT10IsRefused() {
        assertThrows(IllegalStateException.class, () -> transferService.checkDataExport(
                ACCOUNTS_EXPORT + "INSERT INTO flyway_schema_history (installed_rank) VALUES (999);\n"));
    }

    @Test
    @DisplayName("A column the table does not have is refused, and the database is left as it was")
    void unknownColumnIsRefused() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);
        String idUser = "imp-" + UUID.randomUUID();
        String content = ACCOUNTS_EXPORT + insertUser(idUser)
                + "INSERT INTO confuser (iduser, email, motdepasse) VALUES ('x-" + idUser + "', 'y', 'z');\n";

        assertThrows(IllegalStateException.class, () -> new DatabaseTransferService(accounts).replaceData(content));

        assertTrue(hasUser(accounts, before), "The deletions are carried over with the rest");
        assertFalse(hasUser(accounts, idUser));
    }

    @Test
    @DisplayName("One refused row takes back every change before it")
    void restoreIsAllOrNothing() throws SQLException {
        String before = "before-" + UUID.randomUUID();
        DbManager accounts = isolatedWithUser(before);
        String idUser = "imp-" + UUID.randomUUID();
        String content = ACCOUNTS_EXPORT + insertUser(idUser)
                + "INSERT INTO confuser (iduser, email) VALUES ('" + idUser + "', 'autre-" + idUser + "@example.com');\n";

        assertThrows(IllegalStateException.class, () -> new DatabaseTransferService(accounts).replaceData(content));

        assertTrue(hasUser(accounts, before));
        assertFalse(hasUser(accounts, idUser));
    }

    @Test
    @DisplayName("After a restore, new rows get ids past the ones restored")
    void idCountersMovePastRestoredIds() throws SQLException {
        DbManager accounts = isolatedAccounts();
        long restored = 1_000;
        new DatabaseTransferService(accounts).replaceData(ACCOUNTS_EXPORT
                + "INSERT INTO confusersetting (id, iduser, settingkey, settingvalue) VALUES ("
                + restored + ", 'imp-" + UUID.randomUUID() + "', 'theme', 'true');\n");

        String other = "imp-" + UUID.randomUUID();
        new UserSettingDataBase(accounts).saveOrUpdateSetting(other, "theme", "false");
        assertTrue(idOf(accounts, other) > restored, "A row added after the restore must not reuse a restored identifier");
    }

    private static long idOf(DbManager accounts, String idUser) throws SQLException {
        try (Connection connection = accounts.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT id FROM confUserSetting WHERE idUser = ?")) {
            statement.setString(1, idUser);
            try (ResultSet rs = statement.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        }
    }

}
