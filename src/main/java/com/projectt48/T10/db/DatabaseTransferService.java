package com.projectt48.T10.db;

import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Backup and migration of T10's own data: an H2 dump for backup, and a data export any T10 database can
 * import — the way to move an installation from H2 to PostgreSQL.
 * <p>
 * The two exports are deliberately different in kind:
 * <ul>
 *   <li><b>H2</b> uses H2's native {@code SCRIPT}, which writes schema and data together — a full backup,
 *       restored with H2's own tools (RunScript), outside T10. Only meaningful while the current database
 *       IS H2.</li>
 *   <li><b>Data</b> (PostgreSQL format) emits INSERT statements only, no DDL — plus, after them, the
 *       statements that move each id sequence past the ids imported. The schema on the target is created
 *       by Flyway the first time T10 connects to it (see AccountDbManager#runMigrations), so translating
 *       H2's DDL into PostgreSQL dialect here would duplicate — and inevitably drift from — the migration
 *       files that already know how to build it.</li>
 * </ul>
 * The migration path this supports: export the data file, point T10 at the PostgreSQL server (Flyway
 * builds the schema on first start), import the file into it — from the panel ({@link #importData}), or
 * with psql.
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
     * Every table of the schema belongs here: one left out is data a migration silently loses — API
     * tokens were.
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
            "userBlock",
            "userApiToken");

    /** The tables an import may write: T10's, as the export names them. */
    private static final Set<String> IMPORTABLE_TABLES = EXPORT_ORDER.stream()
            .map(table -> table.toLowerCase(Locale.ROOT))
            .collect(Collectors.toUnmodifiableSet());

    /** The largest file an import reads: far above an installation's data, far below a memory to exhaust. */
    static final long MAX_IMPORT_BYTES = 64L * 1024 * 1024;

    private static final Pattern INSERT_STATEMENT = Pattern.compile(
            "INSERT\\s+INTO\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(([^)]*)\\)\\s*VALUES\\s*\\((.*)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SEQUENCE_STATEMENT = Pattern.compile(
            "SELECT\\s+setval\\(\\s*pg_get_serial_sequence\\(\\s*'([A-Za-z_]+)'\\s*,\\s*'id'\\s*\\)\\s*,\\s*"
                    + "COALESCE\\(\\s*\\(\\s*SELECT\\s+MAX\\(\\s*id\\s*\\)\\s+FROM\\s+([A-Za-z_]+)\\s*\\)\\s*,\\s*0\\s*\\)"
                    + "\\s*\\+\\s*1\\s*,\\s*false\\s*\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");

    private final AccountDbManager dbManager;

    public DatabaseTransferService(AccountDbManager dbManager) {
        this.dbManager = dbManager;
    }

    /**
     * Native H2 dump (schema + data) at {@code target} — a backup, restored with H2's own tools.
     * <p>
     * Written here, statement by statement, from {@code SCRIPT}'s result set — not with
     * {@code SCRIPT TO}, which writes the file where the DATABASE runs. For an H2 server that is
     * another machine: the export could not read back what it had just produced, and left a complete
     * dump of the accounts on that machine's disk.
     *
     * @throws IllegalStateException if the current database is not H2 — SCRIPT is an H2 command
     *                               and there is no equivalent to fake here
     */
    public void exportH2Script(Path target) {
        requireH2("L'export au format H2");
        try (Connection connection = dbManager.getConnection();
             Statement statement = connection.createStatement();
             ResultSet script = statement.executeQuery("SCRIPT");
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            while (script.next()) {
                String sql = script.getString(1);
                writer.write(sql);
                // As SCRIPT TO writes them: each statement closed, one after the other.
                if (!sql.stripTrailing().endsWith(";")) {
                    writer.write(";");
                }
                writer.write("\n");
            }
            LogAPI.info("DatabaseTransferService", "[T10] Export H2 écrit dans " + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'export H2 : " + e.getMessage(), e);
        }
    }

    /**
     * Imports a data export produced by {@link #exportPostgresData} into this database — H2 or PostgreSQL.
     * <p>
     * <b>No SQL from the file is executed.</b> The file is read as data: each INSERT is parsed — its table
     * must be one of T10's, its columns ones that table has, its values literals (quoted text, numbers,
     * TRUE/FALSE, NULL) — and replayed as a parameterised INSERT. Anything else refuses the whole file
     * before a single row is written: DDL, a function call, RUNSCRIPT, CREATE ALIAS, a table outside T10's.
     * The export's own BEGIN, COMMIT and sequence statements are recognised and passed over; the id
     * sequences are moved here, after the rows.
     * <p>
     * The import used to be H2's RUNSCRIPT: whoever held the DEV role ran any SQL they liked on the
     * database — CREATE ALIAS included, which is Java code run on the server.
     * <p>
     * <b>All or nothing</b>: one transaction, rolled back at the first refused row — a duplicate key, a
     * value its column refuses. For a migrated, empty database, as the export's header says.
     *
     * @return the number of rows imported
     * @throws IllegalStateException if the file is unreadable, too large, not a T10 data export, or a row is
     *                               refused — nothing is written in any of these cases
     */
    public int importData(Path source) {
        List<ImportRow> rows = parseDataExport(readImportFile(source));

        Set<String> tablesWithId = new LinkedHashSet<>();
        try (Connection connection = dbManager.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            Map<String, PreparedStatement> statements = new HashMap<>();
            try {
                Map<String, Map<String, Integer>> columnsByTable = new HashMap<>();
                for (ImportRow row : rows) {
                    Map<String, Integer> columns = columnsByTable.get(row.table());
                    if (columns == null) {
                        columns = columnTypes(connection, row.table());
                        columnsByTable.put(row.table(), columns);
                        if (columns.containsKey("id")) {
                            tablesWithId.add(row.table());
                        }
                    }
                    insert(connection, statements, row, columns);
                }
                if (dbManager.isPostgreSql()) {
                    // Inside the transaction: a failure takes the rows back with it.
                    moveIdSequences(connection, tablesWithId);
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw new IllegalStateException("[T10] Import refusé, rien n'a été écrit : " + e.getMessage(), e);
            } finally {
                closeAll(statements.values());
                connection.setAutoCommit(autoCommit);
            }

            if (!dbManager.isPostgreSql()) {
                // After the commit: in H2, ALTER TABLE commits whatever transaction is open.
                try {
                    moveIdSequences(connection, tablesWithId);
                } catch (SQLException e) {
                    throw new IllegalStateException("[T10] Lignes importées, mais les compteurs d'identifiants n'ont pas "
                            + "été replacés : " + e.getMessage(), e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'import : " + e.getMessage(), e);
        }
        LogAPI.info("DatabaseTransferService", "[T10] Import de données appliqué depuis " + source + " : "
                + rows.size() + " ligne(s).");
        return rows.size();
    }

    /** One INSERT of a data export, parsed: an importable table, its columns, their literal values. */
    record ImportRow(String table, List<String> columns, List<Literal> values) {
    }

    /** A literal value of a data export — the only kinds the export writes. */
    record Literal(Kind kind, String text) {

        enum Kind {NULL, BOOLEAN, NUMBER, TEXT}
    }

    private static String readImportFile(Path source) {
        if (source == null || !Files.isReadable(source)) {
            throw new IllegalStateException("[T10] Fichier d'import illisible : " + source);
        }
        try {
            long size = Files.size(source);
            if (size > MAX_IMPORT_BYTES) {
                throw new IllegalStateException("[T10] Fichier d'import trop volumineux : " + size + " octets, au plus "
                        + MAX_IMPORT_BYTES + ".");
            }
            return Files.readString(source, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Fichier d'import illisible : " + e.getMessage(), e);
        }
    }

    /**
     * The rows of a data export, or a refusal naming the first statement that is not one: this is where a
     * file carrying anything but T10's data is stopped, before the database is touched.
     */
    static List<ImportRow> parseDataExport(String content) {
        List<ImportRow> rows = new ArrayList<>();
        for (String statement : statements(content)) {
            String sql = statement.strip();
            if (sql.isEmpty() || sql.equalsIgnoreCase("BEGIN") || sql.equalsIgnoreCase("COMMIT")) {
                continue;
            }
            Matcher sequence = SEQUENCE_STATEMENT.matcher(sql);
            if (sequence.matches()) {
                String table = sequence.group(1).toLowerCase(Locale.ROOT);
                if (!table.equalsIgnoreCase(sequence.group(2)) || !IMPORTABLE_TABLES.contains(table)) {
                    throw refused("séquence d'une table hors de T10", sql);
                }
                continue;
            }
            rows.add(parseInsert(sql));
        }
        if (rows.isEmpty()) {
            throw new IllegalStateException("[T10] Import refusé, rien n'a été écrit : aucune ligne à importer — "
                    + "ce fichier n'est pas un export de données T10.");
        }
        return rows;
    }

    private static ImportRow parseInsert(String sql) {
        Matcher insert = INSERT_STATEMENT.matcher(sql);
        if (!insert.matches()) {
            throw refused("instruction autre qu'une insertion", sql);
        }
        String table = insert.group(1).toLowerCase(Locale.ROOT);
        if (!IMPORTABLE_TABLES.contains(table)) {
            throw refused("table hors de T10 (" + table + ")", sql);
        }
        List<String> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String column : insert.group(2).split(",")) {
            String name = column.strip();
            if (!IDENTIFIER.matcher(name).matches() || !seen.add(name.toLowerCase(Locale.ROOT))) {
                throw refused("colonne invalide ou répétée (" + name + ")", sql);
            }
            columns.add(name.toLowerCase(Locale.ROOT));
        }
        List<Literal> values = literals(insert.group(3), sql);
        if (values.size() != columns.size()) {
            throw refused(columns.size() + " colonne(s) pour " + values.size() + " valeur(s)", sql);
        }
        return new ImportRow(table, List.copyOf(columns), List.copyOf(values));
    }

    /** The values of a VALUES list: quoted text with its quotes doubled, numbers, TRUE, FALSE, NULL. */
    private static List<Literal> literals(String text, String sql) {
        List<Literal> values = new ArrayList<>();
        int length = text.length();
        int i = 0;
        while (true) {
            i = skipSpaces(text, i);
            if (i >= length) {
                throw refused("valeur manquante", sql);
            }
            if (text.charAt(i) == '\'') {
                StringBuilder value = new StringBuilder();
                i++;
                while (true) {
                    if (i >= length) {
                        throw refused("texte non refermé", sql);
                    }
                    char c = text.charAt(i);
                    if (c == '\'') {
                        if (i + 1 < length && text.charAt(i + 1) == '\'') {
                            value.append('\'');
                            i += 2;
                            continue;
                        }
                        i++;
                        break;
                    }
                    value.append(c);
                    i++;
                }
                values.add(new Literal(Literal.Kind.TEXT, value.toString()));
            } else {
                int start = i;
                while (i < length && text.charAt(i) != ',' && !Character.isWhitespace(text.charAt(i))) {
                    i++;
                }
                values.add(word(text.substring(start, i), sql));
            }
            i = skipSpaces(text, i);
            if (i >= length) {
                return values;
            }
            if (text.charAt(i) != ',') {
                throw refused("séparateur attendu entre deux valeurs", sql);
            }
            i++;
        }
    }

    private static Literal word(String word, String sql) {
        if (word.equalsIgnoreCase("NULL")) {
            return new Literal(Literal.Kind.NULL, null);
        }
        if (word.equalsIgnoreCase("TRUE") || word.equalsIgnoreCase("FALSE")) {
            return new Literal(Literal.Kind.BOOLEAN, word.toLowerCase(Locale.ROOT));
        }
        if (NUMBER.matcher(word).matches()) {
            return new Literal(Literal.Kind.NUMBER, word);
        }
        throw refused("valeur qui n'est pas un littéral (" + abbreviate(word) + ")", sql);
    }

    /**
     * The statements of a file, split on the semicolons outside quoted text, its {@code --} comments left
     * out. Text may span lines: a value is written as it is stored.
     */
    static List<String> statements(String content) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inText = false;
        int length = content.length();
        for (int i = 0; i < length; i++) {
            char c = content.charAt(i);
            if (inText) {
                current.append(c);
                if (c == '\'') {
                    if (i + 1 < length && content.charAt(i + 1) == '\'') {
                        current.append('\'');
                        i++;
                    } else {
                        inText = false;
                    }
                }
            } else if (c == '\'') {
                inText = true;
                current.append(c);
            } else if (c == '-' && i + 1 < length && content.charAt(i + 1) == '-') {
                int end = content.indexOf('\n', i);
                i = (end < 0) ? length : end;
                current.append(' ');
            } else if (c == ';') {
                statements.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        if (inText) {
            throw new IllegalStateException("[T10] Import refusé, rien n'a été écrit : un texte n'est pas refermé en fin de fichier.");
        }
        if (!current.toString().isBlank()) {
            statements.add(current.toString());
        }
        return statements;
    }

    private static int skipSpaces(String text, int from) {
        int i = from;
        while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
            i++;
        }
        return i;
    }

    private static IllegalStateException refused(String reason, String sql) {
        return new IllegalStateException("[T10] Import refusé, rien n'a été écrit : " + reason + " — « "
                + abbreviate(sql) + " ». Seul un export de données T10 s'importe.");
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() <= 120 ? flat : flat.substring(0, 117) + "…";
    }

    /** Column name, lower case, to its JDBC type — from the table itself, so a column the table lacks is refused. */
    private static Map<String, Integer> columnTypes(Connection connection, String table) throws SQLException {
        Map<String, Integer> types = new HashMap<>();
        // The table name is one of IMPORTABLE_TABLES, a constant: never text from the file.
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table + " WHERE 1 = 0")) {
            ResultSetMetaData metaData = rs.getMetaData();
            for (int i = 1; i <= metaData.getColumnCount(); i++) {
                types.put(metaData.getColumnLabel(i).toLowerCase(Locale.ROOT), metaData.getColumnType(i));
            }
        }
        return types;
    }

    private static void insert(Connection connection, Map<String, PreparedStatement> statements, ImportRow row,
                               Map<String, Integer> columnTypes) throws SQLException {
        for (String column : row.columns()) {
            if (!columnTypes.containsKey(column)) {
                throw new IllegalStateException("colonne inconnue " + row.table() + "." + column);
            }
        }
        // Table and column names checked above: the file supplies values only, bound as parameters.
        String sql = "INSERT INTO " + row.table() + " (" + String.join(", ", row.columns()) + ") VALUES ("
                + String.join(", ", Collections.nCopies(row.columns().size(), "?")) + ")";
        PreparedStatement statement = statements.get(sql);
        if (statement == null) {
            statement = connection.prepareStatement(sql);
            statements.put(sql, statement);
        }
        for (int i = 0; i < row.values().size(); i++) {
            String column = row.columns().get(i);
            bind(statement, i + 1, row.values().get(i), columnTypes.get(column), row.table() + "." + column);
        }
        statement.executeUpdate();
    }

    private static void bind(PreparedStatement statement, int index, Literal value, int sqlType, String column)
            throws SQLException {
        switch (value.kind()) {
            case NULL -> statement.setNull(index, sqlType);
            case BOOLEAN -> statement.setBoolean(index, Boolean.parseBoolean(value.text()));
            case NUMBER -> {
                switch (sqlType) {
                    case Types.INTEGER, Types.SMALLINT, Types.TINYINT -> statement.setInt(index, Integer.parseInt(value.text()));
                    case Types.BIGINT -> statement.setLong(index, Long.parseLong(value.text()));
                    default -> statement.setBigDecimal(index, new BigDecimal(value.text()));
                }
            }
            case TEXT -> {
                if (isNumeric(sqlType) || sqlType == Types.BOOLEAN || sqlType == Types.BIT) {
                    throw new IllegalStateException("texte pour la colonne " + column + ", qui n'en prend pas");
                }
                statement.setString(index, value.text());
            }
        }
    }

    private static boolean isNumeric(int sqlType) {
        return switch (sqlType) {
            case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT,
                 Types.DECIMAL, Types.NUMERIC, Types.DOUBLE, Types.FLOAT, Types.REAL -> true;
            default -> false;
        };
    }

    /**
     * Moves each id counter past the ids now in its table — the rows keep the ids they were exported
     * with, and the next insert must not collide with one of them.
     */
    private void moveIdSequences(Connection connection, Collection<String> tables) throws SQLException {
        for (String table : tables) {
            long next;
            try (Statement statement = connection.createStatement();
                 ResultSet rs = statement.executeQuery("SELECT COALESCE(MAX(id), 0) + 1 FROM " + table)) {
                rs.next();
                next = rs.getLong(1);
            }
            try (Statement statement = connection.createStatement()) {
                if (dbManager.isPostgreSql()) {
                    statement.execute("SELECT setval(pg_get_serial_sequence('" + table + "', 'id'), " + next + ", false)");
                } else {
                    statement.execute("ALTER TABLE " + table + " ALTER COLUMN id RESTART WITH " + next);
                }
            }
        }
    }

    private static void closeAll(Collection<PreparedStatement> statements) {
        for (PreparedStatement statement : statements) {
            try {
                statement.close();
            } catch (SQLException ignored) {
                // Closing after the outcome is decided: nothing left to report.
            }
        }
    }

    /**
     * Whether the database is an H2 running inside this JVM. False for PostgreSQL, for an H2 server
     * (tcp, ssl), and when the connection cannot say.
     */
    public boolean isEmbeddedH2() {
        if (dbManager.isPostgreSql()) {
            return false;
        }
        try (Connection connection = dbManager.getConnection()) {
            return !isRemoteH2Url(connection.getMetaData().getURL());
        } catch (SQLException e) {
            return false;
        }
    }

    /** Whether this JDBC URL reaches an H2 server over the network — true as well when there is none to read. */
    static boolean isRemoteH2Url(String url) {
        if (url == null) {
            return true;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("jdbc:h2:tcp:") || lower.startsWith("jdbc:h2:ssl:");
    }

    /**
     * Writes every T10 table's rows as PostgreSQL INSERT statements. Data only — see the class
     * javadoc for why the schema is left to Flyway.
     * <p>
     * Works from any source database (plain JDBC reads), so it also serves as a PostgreSQL-to-
     * PostgreSQL data dump — and {@link #importData} reads it back on either engine.
     */
    public void exportPostgresData(Path target) {
        try (Connection connection = dbManager.getConnection();
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {

            writer.write("-- T10 — export des données au format PostgreSQL.\n");
            writer.write("-- Données uniquement : le schéma est créé par Flyway au premier démarrage\n");
            writer.write("-- de T10 sur la base cible. À rejouer dans une base déjà migrée et vide.\n");
            writer.write("BEGIN;\n\n");

            List<String> tablesWithId = new ArrayList<>();
            for (String table : EXPORT_ORDER) {
                if (exportTable(connection, table, writer)) {
                    tablesWithId.add(table);
                }
            }
            writeSequenceResets(tablesWithId, writer);

            writer.write("\nCOMMIT;\n");
            LogAPI.info("DatabaseTransferService", "[T10] Export PostgreSQL écrit dans " + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] Échec de l'export PostgreSQL : " + e.getMessage(), e);
        }
    }

    /**
     * Writes one table's rows.
     *
     * @return whether the table has an {@code id} column, whose sequence then has to be moved (see
     *         writeSequenceResets) — false as well for a table this database does not have
     */
    private boolean exportTable(Connection connection, String table, Writer writer) throws IOException {
        // Table names come from EXPORT_ORDER, a compile-time constant — never from user input —
        // so interpolating them is safe here; values below always go through literal escaping.
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT * FROM " + table)) {

            ResultSetMetaData metaData = rs.getMetaData();
            int columnCount = metaData.getColumnCount();

            boolean hasId = false;
            StringBuilder columns = new StringBuilder();
            for (int i = 1; i <= columnCount; i++) {
                if (i > 1) {
                    columns.append(", ");
                }
                String column = metaData.getColumnLabel(i).toLowerCase(Locale.ROOT);
                hasId |= column.equals("id");
                columns.append(column);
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
                writer.write("INSERT INTO " + table.toLowerCase(Locale.ROOT) + " (" + columns + ") VALUES (" + values + ");\n");
            }
            if (wroteHeader) {
                writer.write("\n");
            }
            return hasId;
        } catch (SQLException e) {
            // A table absent from this installation (an older schema, or one this database never
            // created) must not abort the whole export — the remaining tables are still worth
            // exporting, and the gap is visible in the log.
            LogAPI.warn("DatabaseTransferService", "[T10] Table ignorée à l'export (" + table + ") : " + e.getMessage());
            return false;
        }
    }

    /**
     * Moves each id column's sequence past the ids the export carries.
     * <p>
     * The rows keep their ids, while the sequences Flyway created on the target start at 1: every
     * insert into a migrated table then collided with a row already there — a registration, a role, a
     * token refused — until failures had worn the sequence past the highest id. Written after the rows,
     * before the commit; {@code false} makes the next value the one given.
     */
    private static void writeSequenceResets(List<String> tables, Writer writer) throws IOException {
        if (tables.isEmpty()) {
            return;
        }
        writer.write("-- Séquences des colonnes id, placées après les identifiants importés\n");
        for (String table : tables) {
            String name = table.toLowerCase(Locale.ROOT);
            writer.write("SELECT setval(pg_get_serial_sequence('" + name + "', 'id'), "
                    + "COALESCE((SELECT MAX(id) FROM " + name + "), 0) + 1, false);\n");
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
        if (dbManager.isPostgreSql()) {
            throw new IllegalStateException("[T10] " + operation
                    + " n'est possible que sur une base H2 : la base courante est PostgreSQL. "
                    + "Utilisez l'export des données, ou les outils natifs (pg_dump) pour une sauvegarde complète.");
        }
    }
}
