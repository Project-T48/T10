package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.projectt48.T10.enums.CommonDir.dbConf;
import static com.projectt48.T10.functions.I18n.getPath;

/**
 * What a move leaves behind (decisions 48 to 51 of docs/PLAN-STRUCTURE-BASES.md): the databases it
 * moved away from, noted when the start that applied it succeeds, and deleted only when an
 * administrator asks — all together, with one rescue key, from « Système actuel des bases ».
 *
 * <p>Nothing is deleted on the strength of an address: before anything goes, each database is
 * opened and must carry this instance and the seal noted when it was left — and that seal must not
 * be one in use (a move that kept a database under another address leaves the same database). A
 * database that fails a check holds back the whole deletion; one that is already gone, or in use,
 * only leaves the list.
 */
public final class LeftDatabases {

    /** A database a move left: where it was, its seal then, and when. */
    public record Left(String id, String storeName, DbPlace place, long leftAt) {

        public Left {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(storeName, "storeName");
            Objects.requireNonNull(place, "place");
        }

        public DbStore store() {
            return T10Databases.STORES.stream().filter(store -> store.name().equals(storeName)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("[T10] Unknown database '" + storeName + "'."));
        }
    }

    /** What a left database is now. */
    public enum State {
        /** This instance's, with the seal it was left with, not in use: it may go. */
        READY,
        /** Nothing of T10's there any more: it leaves the list. */
        GONE,
        /** The database in use now (kept under another address, or replaced in place): never deleted. */
        IN_USE,
        /** Another instance's, or another database of this one: it holds the deletion back. */
        CHANGED,
        /** Its server does not answer: it holds the deletion back. */
        UNREACHABLE,
        /** The application's own pool: T10 cannot open it again — to remove by hand. */
        MANUAL
    }

    /** A left database as it was found, and why. */
    public record Checked(Left left, State state, String detail) {
    }

    /** What a deletion did. */
    public record Outcome(boolean refused, List<Checked> deleted, List<Checked> failed, List<Checked> blocking,
                          List<Checked> forgotten) {
    }

    private LeftDatabases() {
        // utility class
    }

    /** What the moves left, still listed. */
    public static List<Left> listed() {
        return DbStructureStore.left();
    }

    /**
     * Called by the start that applied {@code applied}, once it has succeeded: what each moved
     * database was before, unless it is the same database (same seal) at a new address.
     */
    static void noteMove(DbStructure before, DbStructure after, DbMove applied, long now) {
        List<Left> left = new ArrayList<>(DbStructureStore.left());
        for (DbStore store : applied.moved()) {
            DbPlace was = before.get(store);
            String sealNow = after.get(store).seal();
            if (was.seal() != null && was.seal().equals(sealNow)) {
                continue;
            }
            left.add(new Left(UUID.randomUUID().toString(), store.name(), was, now));
        }
        DbStructureStore.recordLeft(left);
        LogAPI.info("LeftDatabases", "[T10] Databases left by the move, to delete from the DevCenter when wanted: "
                + left.size() + ".");
    }

    /** Each listed database opened and checked against {@code current}, the structure in force. */
    public static List<Checked> check(DbStructure current) {
        Set<String> sealsInUse = current.places().values().stream().map(DbPlace::seal).filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return listed().stream().map(left -> check(left, sealsInUse)).toList();
    }

    private static Checked check(Left left, Set<String> sealsInUse) {
        if (left.place().isSupplied()) {
            return new Checked(left, State.MANUAL, "supplied by the application");
        }
        if (left.place().seal() == null) {
            return new Checked(left, State.CHANGED, "no seal was noted for it: nothing proves what it is");
        }
        Optional<InstallationIdentity.Row> row;
        try {
            row = InstallationIdentity.peek(left.store(), left.place().config(), false);
        } catch (SQLException e) {
            if (isNothingOfT10s(e)) {
                return new Checked(left, State.GONE, "no T10 table there");
            }
            if (DbManager.isOutage(e)) {
                return new Checked(left, State.UNREACHABLE, e.getMessage());
            }
            return new Checked(left, State.CHANGED, e.getMessage());
        } catch (RuntimeException e) {
            return new Checked(left, State.CHANGED, e.getMessage());
        }
        if (row.isEmpty()) {
            return new Checked(left, State.GONE, "nothing there");
        }
        if (sealsInUse.contains(row.get().seal())) {
            return new Checked(left, State.IN_USE, "the database in use");
        }
        if (!row.get().installationId().equals(T10Instance.id())) {
            return new Checked(left, State.CHANGED, "it belongs to instance " + row.get().installationId());
        }
        if (!row.get().seal().equals(left.place().seal())) {
            return new Checked(left, State.CHANGED, "another database of this instance");
        }
        return new Checked(left, State.READY, "");
    }

    /**
     * Deletes every listed database that may go — all checked first: one that fails a check (another
     * instance's, another database, its server silent) and nothing is deleted. Then one by one: one
     * that fails stays listed for the next try, the others are gone.
     */
    public static synchronized Outcome deleteAll(DbStructure current) {
        List<Checked> checked = check(current);
        List<Checked> blocking = checked.stream()
                .filter(c -> c.state() == State.CHANGED || c.state() == State.UNREACHABLE).toList();
        if (!blocking.isEmpty()) {
            LogAPI.warn("LeftDatabases", "[T10] Deletion of the left databases refused: " + describe(blocking));
            return new Outcome(true, List.of(), List.of(), blocking, List.of());
        }
        List<Checked> deleted = new ArrayList<>();
        List<Checked> failed = new ArrayList<>();
        List<Checked> forgotten = new ArrayList<>();
        List<Left> remaining = new ArrayList<>();
        for (Checked one : checked) {
            switch (one.state()) {
                case READY -> {
                    try {
                        drop(one.left());
                        deleted.add(one);
                        LogAPI.info("LeftDatabases", "[T10] Left database deleted: " + one.left().storeName() + " — "
                                + one.left().place() + ".");
                    } catch (SQLException | IOException | RuntimeException e) {
                        failed.add(new Checked(one.left(), one.state(), e.getMessage()));
                        remaining.add(one.left());
                        LogAPI.error("LeftDatabases", "[T10] Left database not deleted: " + one.left().storeName()
                                + " — " + one.left().place() + ": " + e.getMessage(), e);
                    }
                }
                // Already gone, the one in use, or out of T10's reach: nothing to delete here.
                default -> forgotten.add(one);
            }
        }
        DbStructureStore.recordLeft(remaining);
        return new Outcome(false, deleted, failed, List.of(), forgotten);
    }

    /** Takes one off the list without deleting anything — a server gone for good, a pool. */
    public static synchronized void forget(String id) {
        DbStructureStore.recordLeft(listed().stream().filter(left -> !left.id().equals(id)).toList());
    }

    /** The whole database: its file, its schema, or its database on an H2 server. */
    private static void drop(Left left) throws SQLException, IOException {
        DbStore store = left.store();
        DbConfig config = left.place().config();
        if (config.type() == DatabaseType.H2_LOCAL) {
            // Not open in this JVM: the structure in force is elsewhere (checked: not in use).
            Path dir = Path.of(getPath(dbConf, null));
            Files.deleteIfExists(dir.resolve(store.name() + ".mv.db"));
            Files.deleteIfExists(dir.resolve(store.name() + ".trace.db"));
            Files.deleteIfExists(dir.resolve(store.name() + ".lock.db"));
            return;
        }
        Connection connection = DbManager.peekConnection(store, config, false)
                .orElseThrow(() -> new IllegalStateException("nothing there any more"));
        try (connection; Statement statement = connection.createStatement()) {
            if (config.type() == DatabaseType.POSTGRESQL_REMOTE) {
                String schema = DbManager.schemaOf(store, config);
                // The name is checked (DbTargetRules): never text that could end the statement.
                try {
                    statement.execute("DROP SCHEMA \"" + schema + "\" CASCADE");
                } catch (SQLException e) {
                    if ("42501".equals(e.getSQLState())) {
                        throw new SQLException("the account " + config.user() + " does not own the schema "
                                + schema + ": delete it yourself", e.getSQLState(), e);
                    }
                    throw e;
                }
            } else {
                // H2 on a server: the database of this instance there, its files removed by the server
                // once the last connection closes.
                statement.execute("DROP ALL OBJECTS DELETE FILES");
            }
        }
    }

    /** A schema or database still there, with none of T10's tables in it. */
    private static boolean isNothingOfT10s(SQLException e) {
        String state = e.getSQLState();
        // PostgreSQL undefined_table; H2 table not found.
        return "42P01".equals(state) || "42S02".equals(state) || "42S04".equals(state) || "42102".equals(state)
                || "42104".equals(state);
    }

    private static String describe(List<Checked> checked) {
        return checked.stream().map(c -> c.left().storeName() + " (" + c.left().place() + "): " + c.state()
                + (c.detail().isEmpty() ? "" : " — " + c.detail())).collect(Collectors.joining("; "));
    }
}
