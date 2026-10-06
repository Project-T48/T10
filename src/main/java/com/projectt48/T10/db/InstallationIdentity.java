package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Which installation each of T10's databases belongs to, and which database of it each is
 * (docs/PLAN-STRUCTURE-BASES.md): one row of confInstallation, written in the three. The installation
 * is the same in the three; the seal is each database's own, and the structure T10 keeps expects it.
 * What it guards against is what the structure cannot see — a pool of the application pointing
 * elsewhere, a target file edited by hand, a database replaced behind the same address: three
 * databases that do not go together are never used as if they did, and never swept as such.
 */
public final class InstallationIdentity {

    /** SQLStates of a table that is not there: H2, then PostgreSQL. */
    private static final Set<String> NO_TABLE = Set.of("42S02", "42S04", "42P01", "42102", "42104");

    /** The row a database carries. */
    public record Row(String installationId, String seal, long createdAt) {
    }

    private InstallationIdentity() {
        // utility class
    }

    /** What this open database carries — empty when it carries nothing yet. */
    public static Optional<Row> read(DbManager database) {
        try (Connection connection = database.getConnection()) {
            return read(connection);
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Database '" + database.store().name()
                    + "': its installation cannot be read: " + e.getMessage(), e);
        }
    }

    /**
     * What a target carries, looked at without being used: no pool, no migration (DbManager
     * #peekConnection) — empty when there is nothing there yet.
     *
     * @param inUse whether this JVM has it open as this database right now (its local H2 file)
     * @throws SQLException if the target refuses the connection
     */
    public static Optional<Row> peek(DbStore store, DbConfig target, boolean inUse) throws SQLException {
        Optional<Connection> connection = DbManager.peekConnection(store, target, inUse);
        if (connection.isEmpty()) {
            return Optional.empty();
        }
        try (Connection open = connection.get()) {
            return read(open);
        }
    }

    /** The same through the application's pool. */
    public static Optional<Row> peek(DataSource supplied) throws SQLException {
        try (Connection connection = supplied.getConnection()) {
            return read(connection);
        }
    }

    private static Optional<Row> read(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT installationId, placeSeal, createdAt FROM confInstallation")) {
            if (!rs.next()) {
                return Optional.empty();
            }
            Row row = new Row(rs.getString(1), rs.getString(2), rs.getLong(3));
            if (rs.next()) {
                throw new IllegalStateException("[T10] confInstallation holds more than one row: it was written by "
                        + "hand. T10 does not choose between them.");
            }
            return Optional.of(row);
        } catch (SQLException e) {
            if (e.getSQLState() != null && NO_TABLE.contains(e.getSQLState())) {
                // A database T10 has not built yet, or one built before its identity existed.
                return Optional.empty();
            }
            throw e;
        }
    }

    /** Writes the row of this open database, replacing the one it carried. */
    static void write(DbManager database, Row row) {
        try (Connection connection = database.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (Statement delete = connection.createStatement();
                 PreparedStatement insert = connection.prepareStatement(
                         "INSERT INTO confInstallation (installationId, placeSeal, createdAt) VALUES (?, ?, ?)")) {
                delete.executeUpdate("DELETE FROM confInstallation");
                insert.setString(1, row.installationId());
                insert.setString(2, row.seal());
                insert.setLong(3, row.createdAt());
                insert.executeUpdate();
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[T10] Database '" + database.store().name()
                    + "': its installation cannot be written: " + e.getMessage(), e);
        }
    }

    /**
     * Checks that the three open databases go together, and gives the new ones what they carry — at
     * the start, once a restore waiting for them is applied and before anything else reads them.
     *
     * <ul>
     *     <li>three that carry nothing: a new installation, written in the three;</li>
     *     <li>those that carry something: one installation only, and each the database the structure
     *     expects there (its seal), unless it was just imported — which makes it a new one;</li>
     *     <li>one that carries nothing beside the others: only as the move validated it, an empty
     *     database.</li>
     * </ul>
     *
     * @param applied the move this start applied, null when none
     * @param expected the seals the structure in force expects, a store absent when it expects none yet
     * @return each database's seal, as it stands now
     * @throws IllegalStateException with the reason, if the three do not go together
     */
    public static Map<DbStore, String> establish(T10Databases databases, @Nullable DbMove applied,
                                                 Map<DbStore, String> expected) {
        Map<DbStore, Optional<Row>> rows = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            rows.put(store, read(databases.get(store)));
        }
        Set<String> installations = rows.values().stream().flatMap(Optional::stream)
                .map(Row::installationId).collect(Collectors.toCollection(LinkedHashSet::new));
        if (installations.size() > 1) {
            throw new IllegalStateException("[T10] The databases belong to different installations ("
                    + describe(rows) + "). T10 never uses the databases of two installations together: put back the "
                    + "databases of this one, or move from the DevCenter with an archive.");
        }
        long now = System.currentTimeMillis();
        Map<DbStore, String> seals = new LinkedHashMap<>();
        if (installations.isEmpty()) {
            if (applied != null && !applied.moved().equals(applied.withContent(DbMove.Content.EMPTY))) {
                throw new IllegalStateException("[T10] The databases kept or imported by the move carry no "
                        + "installation: they are not the ones the move was validated on.");
            }
            // Three new databases: a new installation.
            String installation = UUID.randomUUID().toString();
            for (DbStore store : T10Databases.STORES) {
                Row row = new Row(installation, UUID.randomUUID().toString(), now);
                write(databases.get(store), row);
                seals.put(store, row.seal());
            }
            LogAPI.info("InstallationIdentity", "[T10] New installation " + installation + ".");
            return seals;
        }
        String installation = installations.iterator().next();
        for (DbStore store : T10Databases.STORES) {
            Optional<Row> row = rows.get(store);
            DbMove.StoreMove move = applied == null ? null : applied.get(store);
            if (row.isEmpty()) {
                if (move == null || move.content() != DbMove.Content.EMPTY) {
                    throw new IllegalStateException("[T10] Database '" + store.name() + "' is new, beside databases "
                            + "of installation " + installation + ": it was replaced without a move from the "
                            + "DevCenter. Put the database back, or move it from the DevCenter's structure screen.");
                }
                Row fresh = new Row(installation, UUID.randomUUID().toString(), now);
                write(databases.get(store), fresh);
                seals.put(store, fresh.seal());
            } else if (move != null && move.content() == DbMove.Content.IMPORT) {
                // A database just filled from the archive: a new one, whatever seal the archive gave it.
                Row fresh = new Row(installation, UUID.randomUUID().toString(), now);
                write(databases.get(store), fresh);
                seals.put(store, fresh.seal());
            } else {
                String wanted = expected.get(store);
                if (wanted != null && !wanted.equals(row.get().seal())) {
                    throw new IllegalStateException("[T10] Database '" + store.name() + "' belongs to this "
                            + "installation but is not the one the structure expects there: an older copy, or a "
                            + "database this installation left. Put back the database in use, or move from the "
                            + "DevCenter.");
                }
                seals.put(store, row.get().seal());
            }
        }
        return seals;
    }

    /**
     * Whether the three open databases carry the same installation — what the vault's sweep asks
     * before it deletes anything. False, and said, when one cannot be read.
     */
    public static boolean consistent(T10Databases databases) {
        try {
            Set<String> installations = new LinkedHashSet<>();
            for (DbStore store : T10Databases.STORES) {
                Optional<Row> row = read(databases.get(store));
                if (row.isEmpty()) {
                    return false;
                }
                installations.add(row.get().installationId());
            }
            return installations.size() == 1;
        } catch (RuntimeException e) {
            LogAPI.warn("InstallationIdentity", "[T10] Installation of the databases unreadable: " + e.getMessage());
            return false;
        }
    }

    /** The installation the open databases belong to — empty before one is established. */
    public static Optional<String> current(T10Databases databases) {
        return read(databases.vault()).map(Row::installationId);
    }

    private static String describe(Map<DbStore, Optional<Row>> rows) {
        return rows.entrySet().stream()
                .map(entry -> entry.getKey().name() + ": " + entry.getValue().map(Row::installationId).orElse("none"))
                .collect(Collectors.joining(", "));
    }
}
