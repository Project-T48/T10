package com.projectt48.T10.db;

import com.projectt48.T10.functions.DbTargetConfigStore;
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
import java.util.EnumSet;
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
 * Backup and migration of T10's own data: an H2 dump for backup, and a data export any T10 database
 * can import — the way to move an installation from H2 to PostgreSQL.
 */
public class DatabaseTransferService {

    /**
     * The largest file an import reads: far above an installation's data, far below a memory to
     * exhaust.
     */
    static final long MAX_IMPORT_BYTES = 64L * 1024 * 1024;

    private static final Pattern INSERT_STATEMENT = Pattern.compile(
            "INSERT\\s+INTO\\s+([A-Za-z_][A-Za-z0-9_]*)\\s*\\(([^)]*)\\)\\s*VALUES\\s*\\((.*)\\)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SEQUENCE_STATEMENT = Pattern.compile(
            "SELECT\\s+setval\\(\\s*pg_get_serial_sequence\\(\\s*'([A-Za-z_]+)'\\s*,\\s*'id'\\s*\\)\\s*,\\s*"
                    + "COALESCE\\(\\s*\\(\\s*SELECT\\s+MAX\\(\\s*id\\s*\\)\\s+FROM\\s+([A-Za-z_]+)\\s*\\)\\s*,\\s*0\\s*\\)"
                    + "\\s*\\+\\s*1\\s*,\\s*false\\s*\\)",
            Pattern.CASE_INSENSITIVE);
    /** The line an export names its database with: a restore checks the file is that one's. */
    private static final Pattern STORE_MARKER = Pattern.compile("(?m)^-- T10 base : ([a-z][a-z0-9_]*)\\s*$");
    private static final Pattern IDENTIFIER =Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");

    private final DbManager dbManager;
    /** Rows another may point at first, then those that point (DbStore#tables). */
    private final List<String> exportOrder;
    /** The tables an import may write: this database's, as the export names them. */
    private final Set<String> importableTables;

    /** Export and import of one database, its own tables only (DbManager#store). */
    public DatabaseTransferService(DbManager dbManager) {
        this.dbManager = dbManager;
        this.exportOrder = dbManager.store().tables();
        this.importableTables = exportOrder.stream()
                .map(table -> table.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * Native H2 dump (schema + data) at {@code target} — a backup, restored with H2's own tools.
     *
     * @throws IllegalStateException if the current database is not H2
     */
    public void exportH2Script(Path target) {
        requireH2("The H2-format export");
        try (Connection connection = dbManager.getConnection();
             Statement statement = connection.createStatement();
             ResultSet script = statement.executeQuery("SCRIPT");
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {
            // Comments for H2 too, which skips them: the file says whose it is, and that no other
            // engine reads it — a restore here refuses it for that reason, not for its first CREATE.
            writer.write("-- T10 base : " + dbManager.store().name() + "\n");
            writer.write(DbEngine.header(EnumSet.of(DbEngine.H2)));
            while (script.next()) {
                String sql = script.getString(1);
                writer.write(sql);
                // As SCRIPT TO writes them: each statement closed, one after the other.
                if (!sql.stripTrailing().endsWith(";")) {
                    writer.write(";");
                }
                writer.write("\n");
            }
            LogAPI.info("DatabaseTransferService", "[T10] H2 export written to " + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] H2 export failed: " + e.getMessage(), e);
        }
    }

    /** The database this service exports and restores. */
    public DbStore store() {
        return dbManager.store();
    }

    DbManager dbManager() {
        return dbManager;
    }

    /** The engine this database runs on now. */
    public DbEngine engine() {
        return dbManager.isPostgreSql() ? DbEngine.POSTGRES : DbEngine.H2;
    }

    /**
     * The engine this database will run on once what is waiting for it has been applied: the type of
     * the target saved for the next start when there is one, the engine it runs on now otherwise.
     * What is saved — a deposited export, a new target — is checked against this one, so that no
     * operation recorded today is impossible at the restart.
     */
    public DbEngine expectedEngine() {
        return DbTargetConfigStore.pendingType(dbManager.store()).map(DbEngine::of).orElseGet(this::engine);
    }

    /**
     * Checks that this is a data export of this database, writing nothing, and that it suits the
     * engine the database will run on ({@link #expectedEngine}) — what a restore is accepted on,
     * before the restart applies it (PendingRestore).
     *
     * @return the number of rows it carries
     * @throws IllegalStateException if it is not a T10 data export of this database, or does not
     * suit its engine
     */
    public int checkDataExport(String content) {
        return checkDataExport(content, expectedEngine());
    }

    /** {@link #checkDataExport(String)} for a given engine. */
    public int checkDataExport(String content, DbEngine engine) {
        return parseDataExport(content, engine).size();
    }

    /** {@link #replaceData(String)}, from a file. */
    public int replaceData(Path source) {
        return replaceData(readExport(source));
    }

    /**
     * Replaces this database's content by a data export produced by {@link #exportPostgresData} —
     * H2 or PostgreSQL: every row of its tables is deleted, then the export's are written, in one
     * transaction.
     *
     * @return the number of rows written
     * @throws IllegalStateException if the content is not a T10 data export of this database, or a
     * row is refused
     */
    public int replaceData(String content) {
        // Written into the database open now: it is that one's engine the file has to suit.
        List<ImportRow> rows = parseDataExport(content, engine());

        Set<String> tablesWithId = new LinkedHashSet<>();
        try (Connection connection = dbManager.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            Map<String, PreparedStatement> statements = new HashMap<>();
            try {
                // Those that point first, then those pointed at: the reverse of the export's order.
                List<String> deleteOrder = new ArrayList<>(exportOrder);
                Collections.reverse(deleteOrder);
                try (Statement statement = connection.createStatement()) {
                    for (String table : deleteOrder) {
                        // This database's declared tables, never text from the file.
                        statement.executeUpdate("DELETE FROM " + table);
                    }
                }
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
                throw new IllegalStateException("[T10] Restore of database '" + dbManager.store().name()
                        + "' refused, nothing was written: " + e.getMessage(), e);
            } finally {
                closeAll(statements.values());
                connection.setAutoCommit(autoCommit);
            }

            if (!dbManager.isPostgreSql()) {
                // After the commit: in H2, ALTER TABLE commits whatever transaction is open.
                try {
                    moveIdSequences(connection, tablesWithId);
                } catch (SQLException e) {
                    throw new IllegalStateException("[T10] Rows imported, but the identifier counters were not "
                            + "reset: " + e.getMessage(), e);
                }
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Failed to restore database '" + dbManager.store().name() + "': " + e.getMessage(), e);
        }
        LogAPI.info("DatabaseTransferService", "[T10] Database '" + dbManager.store().name() + "' restored: "
                + rows.size() + " row(s).");
        return rows.size();
    }

    /**
     * One INSERT of a data export, parsed: an importable table, its columns, their literal values.
     */
    record ImportRow(String table, List<String> columns, List<Literal> values) {
    }

    /** A literal value of a data export — the only kinds the export writes. */
    record Literal(Kind kind, String text) {

        enum Kind {NULL, BOOLEAN, NUMBER, TEXT}
    }

    /**
     * An export file's content — refused when unreadable, or larger than {@link #MAX_IMPORT_BYTES}.
     */
    public static String readExport(Path source) {
        if (source == null || !Files.isReadable(source)) {
            throw new IllegalStateException("[T10] Import file unreadable: " + source);
        }
        try {
            long size = Files.size(source);
            if (size > MAX_IMPORT_BYTES) {
                throw new IllegalStateException("[T10] Import file too large: " + size + " bytes, at most "
                        + MAX_IMPORT_BYTES + ".");
            }
            return Files.readString(source, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Import file unreadable: " + e.getMessage(), e);
        }
    }

    /**
     * The rows of a data export, or a refusal naming the first statement that is not one: this is
     * where a file carrying anything but T10's data is stopped, before the database is touched.
     */
    List<ImportRow> parseDataExport(String content) {
        return parseDataExport(content, engine());
    }

    /**
     * {@link #parseDataExport(String)} for a file that has to suit {@code engine}: one that names no
     * engine is refused as much as one that names others — it is exported again, from a T10 that
     * writes the header, rather than guessed at.
     */
    List<ImportRow> parseDataExport(String content, DbEngine engine) {
        String store = dbManager.store().name();
        Matcher marker = STORE_MARKER.matcher(content);
        boolean named = marker.find();
        if (named && !marker.group(1).equals(store)) {
            throw new IllegalStateException("[T10] File refused: it is an export of database '" + marker.group(1)
                    + "', not of database '" + store + "'.");
        }
        requireEngine(content, engine, store);
        List<ImportRow> rows = new ArrayList<>();
        for (String statement : statements(content)) {
            String sql = statement.strip();
            if (sql.isEmpty() || sql.equalsIgnoreCase("BEGIN") || sql.equalsIgnoreCase("COMMIT")) {
                continue;
            }
            Matcher sequence = SEQUENCE_STATEMENT.matcher(sql);
            if (sequence.matches()) {
                String table = sequence.group(1).toLowerCase(Locale.ROOT);
                if (!table.equalsIgnoreCase(sequence.group(2)) || !importableTables.contains(table)) {
                    throw refused("sequence of a table outside T10", sql);
                }
                continue;
            }
            rows.add(parseInsert(sql));
        }
        // A database may hold nothing (no captcha, no OIDC…): its export says it is that one.
        if (rows.isEmpty() && !named) {
            throw new IllegalStateException("[T10] Import refused, nothing was written: no row to import — "
                    + "this file is not a T10 data export.");
        }
        return rows;
    }

    /** The refusal that says why: no engine named, or not this one. */
    private static void requireEngine(String content, DbEngine engine, String store) {
        Set<DbEngine> declared = DbEngine.declaredBy(content).orElseThrow(() -> new IllegalStateException(
                "[T10] File refused: it does not say which engines it suits (no « -- T10 moteurs » line) — an "
                        + "export made before T10 0.0.143, or written by hand. Export database '" + store
                        + "' again from the Database transfer screen."));
        if (!declared.contains(engine)) {
            throw new IllegalStateException("[T10] File refused: it suits "
                    + declared.stream().map(DbEngine::token).collect(Collectors.joining(", "))
                    + " only, and database '" + store + "' runs on " + engine.token()
                    + " when it is applied. Export it again, in the data format.");
        }
    }

    private ImportRow parseInsert(String sql) {
        Matcher insert = INSERT_STATEMENT.matcher(sql);
        if (!insert.matches()) {
            throw refused("statement other than an insert", sql);
        }
        String table = insert.group(1).toLowerCase(Locale.ROOT);
        if (!importableTables.contains(table)) {
            throw refused("table outside T10 (" + table + ")", sql);
        }
        List<String> columns = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String column : insert.group(2).split(",")) {
            String name = column.strip();
            if (!IDENTIFIER.matcher(name).matches() || !seen.add(name.toLowerCase(Locale.ROOT))) {
                throw refused("invalid or repeated column (" + name + ")", sql);
            }
            columns.add(name.toLowerCase(Locale.ROOT));
        }
        List<Literal> values = literals(insert.group(3), sql);
        if (values.size() != columns.size()) {
            throw refused(columns.size() + " column(s) for " + values.size() + " value(s)", sql);
        }
        return new ImportRow(table, List.copyOf(columns), List.copyOf(values));
    }

    /**
     * The values of a VALUES list: quoted text with its quotes doubled, numbers, TRUE, FALSE, NULL.
     */
    private static List<Literal> literals(String text, String sql) {
        List<Literal> values = new ArrayList<>();
        int length = text.length();
        int i = 0;
        while (true) {
            i = skipSpaces(text, i);
            if (i >= length) {
                throw refused("missing value", sql);
            }
            if (text.charAt(i) == '\'') {
                StringBuilder value = new StringBuilder();
                i++;
                while (true) {
                    if (i >= length) {
                        throw refused("unterminated text", sql);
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
                throw refused("separator expected between two values", sql);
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
        throw refused("value that is not a literal (" + abbreviate(word) + ")", sql);
    }

    /**
     * The statements of a file, split on the semicolons outside quoted text, its {@code --}
     * comments left out.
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
            throw new IllegalStateException("[T10] Import refused, nothing was written: a text is not terminated at the end of the file.");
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
        return new IllegalStateException("[T10] Import refused, nothing was written: " + reason + " — '"
                + abbreviate(sql) + "'. Only a T10 data export can be imported.");
    }

    private static String abbreviate(String text) {
        String flat = text.replaceAll("\\s+", " ");
        return flat.length() <= 120 ? flat : flat.substring(0, 117) + "…";
    }

    /**
     * Column name, lower case, to its JDBC type — from the table itself, so a column the table
     * lacks is refused.
     */
    private static Map<String, Integer> columnTypes(Connection connection, String table) throws SQLException {
        Map<String, Integer> types = new HashMap<>();
        // The table name is one of importableTables, this database's own: never text from the file.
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
                throw new IllegalStateException("unknown column " + row.table() + "." + column);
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
                    throw new IllegalStateException("text for column " + column + ", which takes none");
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
     * Moves each id counter past the ids now in its table — the rows keep the ids they were
     * exported with, and the next insert must not collide with one of them.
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

    /** Writes every T10 table's rows as PostgreSQL INSERT statements. */
    public void exportPostgresData(Path target) {
        try (Connection connection = dbManager.getConnection();
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {

            writer.write("-- T10 — data export in PostgreSQL format.\n");
            writer.write("-- T10 base : " + dbManager.store().name() + "\n");
            // INSERTs and setval, nothing engine-specific beyond what both read: it restores on either.
            writer.write(DbEngine.header(EnumSet.allOf(DbEngine.class)));
            writer.write("-- Data only: the schema is created by Flyway when T10 starts.\n");
            writer.write("-- Restored from the Database transfer screen, together with the other two databases:\n");
            writer.write("-- each one is then replaced at the next startup.\n");
            writer.write("BEGIN;\n\n");

            List<String> tablesWithId = new ArrayList<>();
            for (String table : exportOrder) {
                if (exportTable(connection, table, writer)) {
                    tablesWithId.add(table);
                }
            }
            writeSequenceResets(tablesWithId, writer);

            writer.write("\nCOMMIT;\n");
            LogAPI.info("DatabaseTransferService", "[T10] PostgreSQL export written to " + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] PostgreSQL export failed: " + e.getMessage(), e);
        }
    }

    /**
     * Writes one table's rows.
     *
     * @return whether the table has an {@code id} column, whose sequence then has to be moved (see
     * writeSequenceResets)
     */
    private boolean exportTable(Connection connection, String table, Writer writer) throws IOException {
        // Table names come from exportOrder, this database's declared tables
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
            // created) must not abort the whole export
            LogAPI.warn("DatabaseTransferService", "[T10] Table skipped at export (" + table + "): " + e.getMessage());
            return false;
        }
    }

    /** Moves each id column's sequence past the ids the export carries. */
    private static void writeSequenceResets(List<String> tables, Writer writer) throws IOException {
        if (tables.isEmpty()) {
            return;
        }
        writer.write("-- Sequences of the id columns, placed after the imported identifiers\n");
        for (String table : tables) {
            String name = table.toLowerCase(Locale.ROOT);
            writer.write("SELECT setval(pg_get_serial_sequence('" + name + "', 'id'), "
                    + "COALESCE((SELECT MAX(id) FROM " + name + "), 0) + 1, false);\n");
        }
    }

    /** Renders one value as a PostgreSQL literal. */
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
                    + " is only possible on an H2 database: the current database is PostgreSQL. "
                    + "Use the data export, or the native tools (pg_dump) for a full backup.");
        }
    }
}
