package com.projectt48.T10.db;

import com.projectt48.T10.functions.T10Instance;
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
            // An outage, said as one: at a start, it is not databases that do not go together.
            throw JdbcSupport.failure("Database '" + database.store().id()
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
            throw new IllegalStateException("[T10] Database '" + database.store().id()
                    + "': its installation cannot be written: " + e.getMessage(), e);
        }
    }

    /**
     * Checks that the three open databases go together and are this instance's, and gives the new
     * ones what they carry — at the start, once a restore waiting for them is applied and before
     * anything else reads them (docs/PLAN-STRUCTURE-BASES.md, decisions 41 and 42).
     *
     * <ul>
     *     <li>three that carry nothing: written as this instance's;</li>
     *     <li>those that carry something: one instance only — this one; another instance's only when
     *     this start's move imported them or kept the three, which makes them this one's; an
     *     installation from before the instances, once its seals are those the structure expects;</li>
     *     <li>each the database the structure expects there (its seal), unless it was just imported —
     *     which makes it a new one;</li>
     *     <li>one that carries nothing beside the others: only as the move validated it, an empty
     *     database.</li>
     * </ul>
     *
     * @param applied the move this start applied, null when none
     * @param expected the seals the structure in force expects, a store absent when it expects none yet
     * @return each database's seal, as it stands now
     * @throws IllegalStateException with the reason, if the three do not go together, or are not this
     * instance's
     */
    public static Map<DbStore, String> establish(T10Databases databases, @Nullable DbMove applied,
                                                 Map<DbStore, String> expected) {
        String instance = T10Instance.id();
        Map<DbStore, Optional<Row>> rows = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            rows.put(store, read(databases.get(store)));
        }
        Set<String> installations = rows.values().stream().flatMap(Optional::stream)
                .map(Row::installationId).collect(Collectors.toCollection(LinkedHashSet::new));
        if (installations.size() > 1) {
            throw new IllegalStateException("[T10] The databases belong to different instances ("
                    + describe(rows) + "). T10 never uses the databases of two instances together: put back the "
                    + "databases of instance " + instance + ", or move from the DevCenter.");
        }
        long now = System.currentTimeMillis();
        Map<DbStore, String> seals = new LinkedHashMap<>();
        if (installations.isEmpty()) {
            if (applied != null && !applied.moved().equals(applied.withContent(DbMove.Content.EMPTY))) {
                throw new IllegalStateException("[T10] The databases kept or imported by the move carry no "
                        + "instance: they are not the ones the move was validated on.");
            }
            // Three new databases: this instance's.
            for (DbStore store : T10Databases.STORES) {
                Row row = new Row(instance, UUID.randomUUID().toString(), now);
                write(databases.get(store), row);
                seals.put(store, row.seal());
            }
            LogAPI.infoFor("T10", "InstallationIdentity", "[T10] New databases of instance " + instance + ".");
            return seals;
        }
        String found = installations.iterator().next();
        boolean imported = applied != null && !applied.imports().isEmpty();
        boolean takenOver = applied != null && found.equals(applied.installationId())
                && !applied.installationId().equals(applied.validatedOn());
        boolean former = !T10Instance.isInstanceId(found);
        if (!found.equals(instance) && !imported && !takenOver && !former) {
            throw new IllegalStateException("[T10] The databases belong to instance " + found + ", and this T10 is "
                    + "instance " + instance + ": different instances never share T10's databases. Give this "
                    + "application its own databases, or the instance " + found + " in "
                    + "the default realm's instance() if it is that one.");
        }
        for (DbStore store : T10Databases.STORES) {
            Optional<Row> row = rows.get(store);
            DbMove.StoreMove move = applied == null ? null : applied.get(store);
            if (row.isEmpty()) {
                if (move == null || move.content() != DbMove.Content.EMPTY) {
                    throw new IllegalStateException("[T10] Database '" + store.id() + "' is new, beside databases "
                            + "of instance " + found + ": it was replaced without a move from the DevCenter. Put "
                            + "the database back, or move it from the DevCenter's structure screen.");
                }
                Row fresh = new Row(instance, UUID.randomUUID().toString(), now);
                write(databases.get(store), fresh);
                seals.put(store, fresh.seal());
            } else if (move != null && move.content() == DbMove.Content.IMPORT) {
                // A database just filled from a set: a new one of this instance, whatever the set carried.
                Row fresh = new Row(instance, UUID.randomUUID().toString(), now);
                write(databases.get(store), fresh);
                seals.put(store, fresh.seal());
            } else {
                String wanted = takenOver ? null : expected.get(store);
                if (wanted != null && !wanted.equals(row.get().seal())) {
                    throw new IllegalStateException("[T10] Database '" + store.id() + "' belongs to this "
                            + "instance but is not the one the structure expects there: an older copy, or a "
                            + "database this instance left. Put back the database in use, or move from the "
                            + "DevCenter.");
                }
                if (!row.get().installationId().equals(instance)) {
                    // Kept by the move from another instance, or from before the instances: now this one's.
                    write(databases.get(store), new Row(instance, row.get().seal(), row.get().createdAt()));
                }
                seals.put(store, row.get().seal());
            }
        }
        if (!found.equals(instance)) {
            LogAPI.infoFor("T10", "InstallationIdentity", "[T10] The databases of " + (former ? "installation " : "instance ")
                    + found + " are now instance " + instance + "'s.");
        }
        return seals;
    }

    /**
     * Whether the three open databases carry this instance — what the vault's sweep asks before it
     * deletes anything. False, and said, when one cannot be read.
     */
    public static boolean consistent(T10Databases databases) {
        try {
            String instance = T10Instance.id();
            for (DbStore store : T10Databases.STORES) {
                Optional<Row> row = read(databases.get(store));
                if (row.isEmpty() || !row.get().installationId().equals(instance)) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException e) {
            LogAPI.warnFor("T10", "InstallationIdentity", "[T10] Instance of the databases unreadable: " + e.getMessage());
            return false;
        }
    }

    /** The instance the open databases carry — empty before they carry one. */
    public static Optional<String> current(T10Databases databases) {
        return read(databases.vault()).map(Row::installationId);
    }

    private static String describe(Map<DbStore, Optional<Row>> rows) {
        return rows.entrySet().stream()
                .map(entry -> entry.getKey().id() + ": " + entry.getValue().map(Row::installationId).orElse("none"))
                .collect(Collectors.joining(", "));
    }
}
