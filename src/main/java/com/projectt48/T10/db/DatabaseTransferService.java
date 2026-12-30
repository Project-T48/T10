package com.projectt48.T10.db;

import com.projectt48.T10.functions.T10Version;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Export and import of one of T10's databases, its own tables only (docs/PLAN-STRUCTURE-BASES.md): a
 * data export any T10 database can import, H2 or PostgreSQL. Both run as streams — written row by row,
 * read statement by statement —, bounded by the transfer limit, never a whole file in memory.
 */
public class DatabaseTransferService {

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
    /** The table and column an export's installation is read back from. */
    private static final String INSTALLATION_TABLE = "confinstallation";
    private static final String INSTALLATION_COLUMN = "installationid";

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

    /** The database this service exports and imports. */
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

    /** What a check found: the export's header, and the rows it carries. */
    public record Checked(ExportHeader header, int rows) {
    }

    // ===== Import =====

    /**
     * Reads a data export of this database through, writing nothing: its header — this database, a
     * set, the engines it suits — then every statement, refused at the first that is not one of its rows.
     *
     * @param engine the engine the database it will be written into runs on, null when not known yet
     * @throws IllegalStateException with the reason, if it is not a T10 data export of this database
     */
    public Checked check(ExportSource source, @Nullable DbEngine engine) {
        int[] rows = {0};
        ExportReader reader = new ExportReader(engine, row -> rows[0]++);
        ExportStream.read(source, reader, "Import of database '" + store().id() + "'");
        return new Checked(reader.finish(), rows[0]);
    }

    /** {@link #check} of an export held as text — the number of rows it carries. */
    public int checkDataExport(String content, DbEngine engine) {
        return check(ExportSource.of(content), engine).rows();
    }

    /**
     * The header of an export only — what is looked at before a structure changes, every row having
     * been read when it was deposited.
     *
     * @throws IllegalStateException if it does not read
     */
    static ExportHeader readHeader(ExportSource source, String what) {
        ExportHeader.Reader header = new ExportHeader.Reader();
        ExportStream.read(source, new ExportStream.Handler() {
            @Override
            public void comment(String text) {
                header.accept(text);
            }

            @Override
            public void statement(String sql) {
                // The header is the comments before the first statement.
                throw new ExportStream.Stop();
            }
        }, what);
        return header.header();
    }

    /** {@link #replaceData(ExportSource)}, from a file. */
    public int replaceData(Path source) {
        return replaceData(ExportSource.of(source));
    }

    /** {@link #replaceData(ExportSource)}, from a text. */
    public int replaceData(String content) {
        return replaceData(ExportSource.of(content));
    }

    /**
     * Replaces this database's content by a data export ({@link #exportPostgresData}) — H2 or
     * PostgreSQL: every row of its tables is deleted, then the export's are written as they are read,
     * in one transaction. The first statement refused takes everything back.
     *
     * @return the number of rows written
     * @throws IllegalStateException if it is not a T10 data export of this database suiting its
     * engine, or a row is refused — nothing is written then
     */
    public int replaceData(ExportSource source) {
        Set<String> tablesWithId = new LinkedHashSet<>();
        int[] written = {0};
        try (Connection connection = dbManager.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            Map<String, PreparedStatement> statements = new HashMap<>();
            try {
                // Those that point first, then those pointed at: the reverse of the export's order.
                try (Statement statement = connection.createStatement()) {
                    for (String table : exportOrder.reversed()) {
                        // This database's declared tables, never text from the file.
                        statement.executeUpdate("DELETE FROM " + table);
                    }
                }
                Map<String, Map<String, Integer>> columnsByTable = new HashMap<>();
                // Written into the database open now: it is that one's engine the file has to suit.
                ExportReader reader = new ExportReader(engine(), row -> {
                    try {
                        Map<String, Integer> columns = columnsByTable.get(row.table());
                        if (columns == null) {
                            columns = columnTypes(connection, row.table());
                            columnsByTable.put(row.table(), columns);
                            if (columns.containsKey("id")) {
                                tablesWithId.add(row.table());
                            }
                        }
                        insert(connection, statements, row, columns);
                        written[0]++;
                    } catch (SQLException e) {
                        throw new IllegalStateException(e.getMessage(), e);
                    }
                });
                ExportStream.read(source, reader, "Import of database '" + store().id() + "'");
                reader.finish();
                if (dbManager.isPostgreSql()) {
                    // Inside the transaction: a failure takes the rows back with it.
                    moveIdSequences(connection, tablesWithId);
                }
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw new IllegalStateException("[T10] Restore of database '" + store().id()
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
            throw new IllegalStateException("[T10] Failed to restore database '" + store().id() + "': " + e.getMessage(), e);
        }
        LogAPI.infoFor("T10", "DatabaseTransferService", "[T10] Database '" + store().id() + "' restored: "
                + written[0] + " row(s).");
        return written[0];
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
     * The statements of a data export as they arrive: its header checked before the first, then each
     * one a row of this database, or refused — this is where a file carrying anything but T10's data
     * is stopped.
     */
    private final class ExportReader implements ExportStream.Handler {

        private final @Nullable DbEngine engine;
        private final Consumer<ImportRow> rows;
        private final ExportHeader.Reader headerReader = new ExportHeader.Reader();
        private ExportHeader header;
        private boolean installationRow;

        ExportReader(@Nullable DbEngine engine, Consumer<ImportRow> rows) {
            this.engine = engine;
            this.rows = rows;
        }

        @Override
        public void comment(String text) {
            if (header == null) {
                headerReader.accept(text);
            }
        }

        @Override
        public void statement(String statement) {
            ExportHeader checked = header();
            String sql = statement.strip();
            if (sql.isEmpty() || sql.equalsIgnoreCase("BEGIN") || sql.equalsIgnoreCase("COMMIT")) {
                return;
            }
            Matcher sequence = SEQUENCE_STATEMENT.matcher(sql);
            if (sequence.matches()) {
                String table = sequence.group(1).toLowerCase(Locale.ROOT);
                if (!table.equalsIgnoreCase(sequence.group(2)) || !importableTables.contains(table)) {
                    throw refused("sequence of a table outside T10", sql);
                }
                return;
            }
            ImportRow row = parseInsert(sql);
            if (row.table().equals(INSTALLATION_TABLE)) {
                // The header cannot say another installation than the rows carry.
                int column = row.columns().indexOf(INSTALLATION_COLUMN);
                String carried = column < 0 ? null : row.values().get(column).text();
                if (!checked.installationId().equals(carried)) {
                    throw refused("installation " + carried + " in the rows, " + checked.installationId()
                            + " in the header", sql);
                }
                installationRow = true;
            }
            rows.accept(row);
        }

        /** The header, checked once — at the first statement, or at the end of an export without one. */
        ExportHeader header() {
            if (header == null) {
                ExportHeader read = headerReader.header();
                read.require(store(), engine);
                header = read;
            }
            return header;
        }

        /** The end of the export: it carried the row naming its installation — every export of a set does. */
        ExportHeader finish() {
            ExportHeader checked = header();
            if (!installationRow) {
                throw new IllegalStateException("[T10] Import refused, nothing was written: the file carries no "
                        + INSTALLATION_TABLE + " row — it is not an export of a set.");
            }
            return checked;
        }
    }

    /** The rows of a data export held as text, suiting the engine open now — for the tests. */
    List<ImportRow> parseDataExport(String content) {
        return parseDataExport(content, engine());
    }

    /** The rows of a data export held as text, suiting {@code engine} — for the tests. */
    List<ImportRow> parseDataExport(String content, DbEngine engine) {
        List<ImportRow> rows = new ArrayList<>();
        ExportReader reader = new ExportReader(engine, rows::add);
        ExportStream.read(ExportSource.of(content), reader, "Import of database '" + store().id() + "'");
        reader.finish();
        return rows;
    }

    /**
     * The statements of a text, split as an import splits them: on the semicolons outside quoted
     * text, its {@code --} comments left out.
     */
    static List<String> statements(String content) {
        List<String> statements = new ArrayList<>();
        ExportStream.read(ExportSource.of(content), new ExportStream.Handler() {
            @Override
            public void comment(String text) {
                // Left out.
            }

            @Override
            public void statement(String sql) {
                statements.add(sql);
            }
        }, "Statements");
        return statements;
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

    // ===== Export =====

    /**
     * Writes every T10 table's rows of this database as INSERT statements, under a header naming the
     * database, the engines it suits and the set it belongs to.
     *
     * @param mark the set: its installation must be this database's
     * @throws IllegalStateException if the database is not of {@code mark}'s installation, or the
     * export cannot be written
     */
    public void exportPostgresData(Path target, ExportHeader.SetMark mark) {
        String carried = InstallationIdentity.read(dbManager).map(InstallationIdentity.Row::installationId).orElse(null);
        if (!mark.installationId().equals(carried)) {
            throw new IllegalStateException("[T10] Export of database '" + store().id() + "' refused: it belongs to "
                    + "installation " + carried + ", the set to " + mark.installationId() + ".");
        }
        try (Connection connection = dbManager.getConnection();
             Writer writer = Files.newBufferedWriter(target, StandardCharsets.UTF_8)) {

            writer.write("-- T10 — data export.\n");
            // INSERTs and setval, nothing engine-specific beyond what both read: it imports on either.
            ExportHeader.write(writer, store(), EnumSet.allOf(DbEngine.class), mark, T10Version.version());
            writer.write("-- Data only: the schema is created by Flyway when T10 opens the database.\n");
            writer.write("-- Imported from the DevCenter's structure screen, with the two other files of its set:\n");
            writer.write("-- the database is then replaced at the next startup.\n");
            writer.write("BEGIN;\n\n");

            // PostgreSQL hands rows over a few at a time only inside a transaction: whole tables in memory
            // otherwise.
            boolean autoCommit = connection.getAutoCommit();
            int isolation = connection.getTransactionIsolation();
            // One picture of every table, taken now: what is written meanwhile is in none of them.
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            List<String> tablesWithId = new ArrayList<>();
            for (String table : exportOrder) {
                if (!hasTable(connection, table)) {
                    // Absent from this installation: an older schema, or one this database never created.
                    LogAPI.warnFor("T10", "DatabaseTransferService", "[T10] Table absent, not exported: " + table);
                    continue;
                }
                if (exportTable(connection, table, writer)) {
                    tablesWithId.add(table);
                }
            }
            writeSequenceResets(tablesWithId, writer);
            connection.rollback();
            connection.setAutoCommit(autoCommit);
            connection.setTransactionIsolation(isolation);

            writer.write("\nCOMMIT;\n");
            LogAPI.infoFor("T10", "DatabaseTransferService", "[T10] Export of database '" + store().id() + "' written to "
                    + target);
        } catch (IOException | SQLException e) {
            throw new IllegalStateException("[T10] Export of database '" + store().id() + "' failed: "
                    + e.getMessage(), e);
        }
    }

    /**
     * Writes one table's rows.
     *
     * @return whether the table has an {@code id} column, whose sequence then has to be moved (see
     * writeSequenceResets)
     */
    private boolean exportTable(Connection connection, String table, Writer writer) throws IOException, SQLException {
        // Table names come from exportOrder, this database's declared tables
        try (Statement statement = streaming(connection);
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
        }
    }

    private static Statement streaming(Connection connection) throws SQLException {
        Statement statement = connection.createStatement();
        statement.setFetchSize(500);
        return statement;
    }

    /** Whether this database has the table, looked at in the schema it works in. */
    private static boolean hasTable(Connection connection, String table) throws SQLException {
        for (String name : List.of(table.toLowerCase(Locale.ROOT), table.toUpperCase(Locale.ROOT), table)) {
            try (ResultSet found = connection.getMetaData().getTables(connection.getCatalog(), connection.getSchema(),
                    name.replace("_", "\\_"), null)) {
                if (found.next()) {
                    return true;
                }
            }
        }
        return false;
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
}
