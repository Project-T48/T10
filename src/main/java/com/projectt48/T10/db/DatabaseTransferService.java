package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;

/**
 * Backup and migration of T10's own data: an H2 dump for backup/restore, and a PostgreSQL-ready
 * data export for moving an installation from H2 to PostgreSQL.
 * <p>
 * The two exports are deliberately different in kind:
 * <ul>
 *   <li><b>H2</b> uses H2's native {@code SCRIPT}, which writes schema and data together — the
 *       exact input {@code RUNSCRIPT} expects, so an export/import pair round-trips faithfully.
 *       Only meaningful while the current database IS H2.</li>
 *   <li><b>PostgreSQL</b> emits INSERT statements only, no DDL. The schema on the target is
 *       created by Flyway the first time T10 connects to it (see AccountDbManager#runMigrations),
 *       so translating H2's DDL into PostgreSQL dialect here would duplicate — and inevitably
 *       drift from — the migration files that already know how to build it.</li>
 * </ul>
 * The migration path this supports: export the PostgreSQL data file, point T10 at the PostgreSQL
 * server (Flyway builds the schema on first start), import the file into it.
 * <p>
 * Tables are exported in dependency order (see {@link #EXPORT_ORDER}) so a restore never inserts a
 * row before whatever it references. Flyway's own bookkeeping table is never exported: the target
 * maintains its own migration history, and overwriting it would make Flyway believe migrations ran
 * that never did.
 */
public class DatabaseTransferService {

    /**
     * Identity and vault rows first, then everything that points at them. confHashValueVault /
     * confHashParameterVault before confUserRealm because a user row references a hash by idHash.
     */
    private static final List<String> EXPORT_ORDER = List.of(
            "confEncryptKeyVault",
            "confHashValueVault",
            "confHashParameterVault",
            "confUser",
            "confUserRealm",
            "confUserSetting",
            "confUserRole",
            "confOidcProvider",
            "confCaptchaConfig",
            "confRealmConfigOverride",
            "userKey",
            "userWebAuthnCredential",
            "userDeviceToken",
            "userBlock");

    private final AccountDbManager dbManager;

    public DatabaseTransferService(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Native H2 dump (schema + data) at {@code target}, restorable via {@link #importH2Script}.
     *
     * @throws IllegalStateException if the current database is not H2 — SCRIPT is an H2 command
     *                               and there is no equivalent to fake here
     */
    public void exportH2Script(Path target) {
        requireH2("L'export au format H2");
        try (Connection connection = dbManager.getConnection();
             PreparedStatement statement = connection.prepareStatement("SCRIPT TO ?")) {
            statement.setString(1, target.toAbsolutePath().toString());
            statement.execute();
            LogAPI.info("DatabaseTransferService", "[T10] Export H2 écrit dans " + target);
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'export H2 : " + e.getMessage(), e);
        }
    }

    /**
     * Restores an H2 dump produced by {@link #exportH2Script}.
     * <p>
     * ADDITIVE, NOT A RESET: RUNSCRIPT replays the statements in the file against the current
     * database rather than replacing it. Importing into a database that already holds rows will
     * fail on the first primary-key collision, leaving the import half-applied — restore into an
     * empty database, and take a backup first either way.
     *
     * @throws IllegalStateException if the current database is not H2, or the file is unusable
     */
    public void importH2Script(Path source) {
        requireH2("L'import au format H2");
        if (!Files.isReadable(source)) {
            throw new IllegalStateException("[T10] Fichier d'import illisible : " + source);
        }
        try (Connection connection = dbManager.getConnection();
             PreparedStatement statement = connection.prepareStatement("RUNSCRIPT FROM ?")) {
            statement.setString(1, source.toAbsolutePath().toString());
            statement.execute();
            LogAPI.info("DatabaseTransferService", "[T10] Import H2 appliqué depuis " + source);
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'import H2 : " + e.getMessage(), e);
        }
    }

    /**
     * Writes every T10 table's rows as PostgreSQL INSERT statements. Data only — see the class
     * javadoc for why the schema is left to Flyway.
     * <p>
     * Works from any source database (plain JDBC reads), so it also serves as a PostgreSQL-to-
     * PostgreSQL data dump.
     */
    public void exportPostgresData(Path target) {
        try (Connection connection = dbManager.getConnection();
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {

            writer.write("-- T10 — export des données au format PostgreSQL.\n");
            writer.write("-- Données uniquement : le schéma est créé par Flyway au premier démarrage\n");
            writer.write("-- de T10 sur la base cible. À rejouer dans une base déjà migrée et vide.\n");
            writer.write("BEGIN;\n\n");

            for (String table : EXPORT_ORDER) {
                exportTable(connection, table, writer);
            }

            writer.write("\nCOMMIT;\n");
            LogAPI.info("DatabaseTransferService", "[T10] Export PostgreSQL écrit dans " + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'export PostgreSQL : " + e.getMessage(), e);
        }
    }

    private void exportTable(Connection connection, String table, Writer writer) throws SQLException, IOException {
        // Table names come from EXPORT_ORDER, a compile-time constant — never from user input —
        // so interpolating them is safe here; values below always go through literal escaping.
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table)) {

            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            StringBuilder columns = new StringBuilder();
            for (int i = 1; i <= columnCount; i++) {
                if (i > 1) {
                    columns.append(", ");
                }
                columns.append(metaData.getColumnLabel(i).toLowerCase());
            }

            boolean wroteHeader = false;
            while (rs.next()) {
                if (!wroteHeader) {
                    writer.write("-- " + table + "\n");
                    wroteHeader = true;
                }
                StringBuilder values = new StringBuilder();
                for (int i = 1; i <= columnCount; i++) {
                    if (i > 1) {
                        values.append(", ");
                    }
                    values.append(literal(rs, i, metaData.getColumnType(i)));
                }
                writer.write("INSERT INTO " + table.toLowerCase() + " (" + columns + ") VALUES (" + values + ");\n");
            }
            if (wroteHeader) {
                writer.write("\n");
            }
        } catch (SQLException e) {
            // A table absent from this installation (an older schema, or one this database never
            // created) must not abort the whole export — the remaining tables are still worth
            // exporting, and the gap is visible in the log.
            LogAPI.warn("DatabaseTransferService", "[T10] Table ignorée à l'export (" + table + ") : " + e.getMessage());
        }
    }

    /**
     * Renders one value as a PostgreSQL literal. Strings are single-quoted with quotes doubled —
     * the only escaping PostgreSQL's standard_conforming_strings mode requires, and the reason
     * backslashes are left untouched (escaping them too would corrupt every encrypted blob, which
     * is Base64/JSON text riddled with them).
     */
    private static String literal(ResultSet rs, int index, int sqlType) throws SQLException {
        Object value = rs.getObject(index);
        if (value == null || rs.wasNull()) {
            return "NULL";
        }
        return switch (sqlType) {
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT,
                 Types.DECIMAL, Types.NUMERIC, Types.DOUBLE, Types.FLOAT, Types.REAL -> value.toString();
            case Types.BOOLEAN, Types.BIT -> rs.getBoolean(index) ? "TRUE" : "FALSE";
            default -> "'" + value.toString().replace("'", "''") + "'";
        };
    }

    private void requireH2(String operation) {
        DatabaseType type = dbManager.getConfig().type();
        if (type == DatabaseType.POSTGRESQL_REMOTE) {
            throw new IllegalStateException("[T10] " + operation
                    + " n'est possible que sur une base H2 : la base courante est PostgreSQL. "
                    + "Utilisez l'export PostgreSQL, ou les outils natifs (pg_dump) pour une sauvegarde complète.");
        }
    }
}
