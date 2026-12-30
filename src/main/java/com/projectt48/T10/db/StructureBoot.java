package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.internal.DbTargetCheck;
import com.projectt48.T10.exceptions.DatabaseAccessException;
import com.projectt48.T10.functions.DbConnectivityTester;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.T10.records.DbTarget;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Where T10's databases are at this start (docs/PLAN-STRUCTURE-BASES.md), decided once, the first
 * time one is used:
 *
 * <ul>
 *     <li>nothing recorded yet — the first start: what the application gives RealmSettingsSupport#databases,
 *     else a local H2 file. Its connections and what the targets hold are checked first; a failure
 *     refuses the start and records nothing, so that a wrong seed never stands in the way of the
 *     next start;</li>
 *     <li>then the recorded structure, and it only: what the application's code gives afterwards is
 *     said when it differs, and changes nothing — the application has its say once, when nothing
 *     exists. The one exception is its own pool (DbTarget#of), which it hands over at every start;</li>
 *     <li>a move validated from the DevCenter waits: checked before anything opens, then applied —
 *     and undone, the structure before it back in force for the next start, if this start does not
 *     complete ({@link #settle}).</li>
 * </ul>
 */
public final class StructureBoot {

    private final Function<DbStore, DbTarget> host;

    private @Nullable DbStructure resolved;
    private @Nullable DbMove applied;
    // The structure the applied move replaced: what it leaves behind (LeftDatabases).
    private @Nullable DbStructure before;
    // Read on every request (ServletSecurityFilter): volatile, without the lock.
    private volatile @Nullable IllegalStateException refusal;
    private final List<HostDifference> hostDifferences = new ArrayList<>();
    private boolean settled;
    // Whether settle checked the three as going together: what they hold may then be judged.
    private volatile boolean established;

    /** @param host what the application's initialisation code gives for each database, null for none */
    public StructureBoot(Function<DbStore, DbTarget> host) {
        this.host = host;
    }

    /**
     * The target of this database at this start — the structure decided at the first call.
     *
     * @throws IllegalStateException if this start is refused: the reason, at every call
     */
    public synchronized DbTarget targetOf(DbStore store) {
        DbPlace place = structure().get(store);
        if (place.isSupplied()) {
            // Checked when the structure was decided: the application gave it.
            return host.apply(store);
        }
        return new DbTarget(place.config());
    }

    /**
     * The structure of this start.
     *
     * @throws IllegalStateException if this start is refused
     */
    public synchronized DbStructure structure() {
        if (refusal != null) {
            throw refusal;
        }
        if (resolved == null) {
            try {
                resolved = resolve();
            } catch (IllegalStateException e) {
                refusal = e;
                LogAPI.errorFor("T10", "StructureBoot", e.getMessage(), e);
                throw e;
            }
        }
        return resolved;
    }

    /** Why this start is refused — empty when it is not. */
    public Optional<String> refusal() {
        return Optional.ofNullable(refusal).map(IllegalStateException::getMessage);
    }

    /**
     * Whether this start's databases are the ones it runs on, for good: settled — the move applied,
     * its import restored — and the three checked as going together. Until then an empty database
     * may only be one an import has yet to fill, or one out of step with the others: nothing may
     * conclude from what it does not hold (AdminAccountBootstrap creates nobody before).
     */
    public boolean isEstablished() {
        return established && refusal == null;
    }

    /** The move this start applied, null when none. */
    public synchronized @Nullable DbMove appliedMove() {
        return applied;
    }

    /** What the application's code gives that differs from the structure — said, and ignored. */
    public synchronized List<HostDifference> hostDifferences() {
        return List.copyOf(hostDifferences);
    }

    /**
     * Completes the start, once the host's databases are known and before anything reads them: every
     * database opened, the archive's exports restored into those the move filled from it, then the
     * three checked as going together (InstallationIdentity). A move that fails here is undone: the
     * structure before it is in force again for the next start, and this start is refused.
     *
     * @return whether a restore was applied — what was read from the databases is read again
     * @throws IllegalStateException if the start is refused
     */
    public synchronized boolean settle(T10Databases databases, Function<DbStore, DatabaseTransferService> transfers) {
        DbStructure structure = structure();
        if (settled) {
            return false;
        }
        settled = true;
        boolean restored = false;
        try {
            if (applied != null) {
                // Opened now: a database of the move that does not open is the move's failure.
                for (DbStore store : T10Databases.STORES) {
                    try (Connection ignored = databases.get(store).getConnection()) {
                        // opened
                    }
                }
                if (!applied.imports().isEmpty()) {
                    PendingRestore.apply(applied.imports(), transfers);
                    restored = true;
                }
            }
            Map<DbStore, String> seals = establish(databases, structure);
            if (seals != null) {
                record(seals, structure);
            }
            if (applied != null) {
                DbStructureStore.forgetPrevious();
                DbStructureStore.cancelMove();
                LogAPI.infoFor("T10", "StructureBoot", "[T10] Move applied: " + applied.moved().stream().map(DbStore::id).toList()
                        + " moved.");
                noteLeft();
            }
            established = seals != null;
            return restored;
        } catch (RuntimeException | SQLException e) {
            String reason = e.getMessage();
            if (applied != null) {
                undoMove(reason);
                reason = reason + " The move is undone: the next start opens the structure before it.";
            }
            refusal = new IllegalStateException("[T10] Start refused — " + reason, e);
            LogAPI.errorFor("T10", "StructureBoot", refusal.getMessage(), e);
            throw refusal;
        }
    }

    /**
     * Checks again the three that could not all be read when this start was settled — their database is back.
     *
     * @return whether they go together, as {@link #isEstablished}
     * @throws IllegalStateException if they do not: this start is refused from now on, as it would have been
     */
    public synchronized boolean establishAgain(T10Databases databases) {
        if (refusal != null) {
            throw refusal;
        }
        if (established || !settled) {
            return established;
        }
        try {
            Map<DbStore, String> seals = establish(databases, resolved);
            if (seals != null) {
                record(seals, resolved);
                established = true;
            }
            return established;
        } catch (RuntimeException mismatch) {
            refusal = new IllegalStateException("[T10] Start refused — " + mismatch.getMessage(), mismatch);
            LogAPI.errorFor("T10", "StructureBoot", refusal.getMessage(), mismatch);
            throw refusal;
        }
    }

    /** The seals read on the databases, written in the structure this start runs on. */
    private void record(Map<DbStore, String> seals, DbStructure structure) {
        DbStructure sealed = structure;
        for (DbStore store : T10Databases.STORES) {
            sealed = sealed.with(store, sealed.get(store).withSeal(seals.get(store)));
        }
        if (!sealed.equals(structure)) {
            DbStructureStore.record(sealed);
            resolved = sealed;
        }
    }

    /**
     * The three checked as going together. Without a move, a database out of reach is an outage, not
     * a mismatch: the start goes on, and the vault's sweep, which checks again before each pass,
     * waits for it.
     *
     * @return each database's seal, null when they could not all be read
     */
    private @Nullable Map<DbStore, String> establish(T10Databases databases, DbStructure structure) {
        Map<DbStore, String> expected = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            String seal = structure.get(store).seal();
            if (seal != null) {
                expected.put(store, seal);
            }
        }
        try {
            return InstallationIdentity.establish(databases, applied, expected);
        } catch (DatabaseAccessException outage) {
            if (applied != null) {
                throw outage;
            }
            LogAPI.warnFor("T10", "StructureBoot", "[T10] Installation of the databases not checked at this start: "
                    + outage.getMessage() + " The vault's cleanup waits until the three can be read.");
            return null;
        }
    }

    /** What the move leaves behind, for the screen — a failure here does not undo a move that succeeded. */
    private void noteLeft() {
        if (before == null || resolved == null) {
            return;
        }
        try {
            LeftDatabases.noteMove(before, resolved, applied, System.currentTimeMillis());
        } catch (RuntimeException e) {
            LogAPI.errorFor("T10", "StructureBoot", "[T10] What the move left behind is not listed: " + e.getMessage()
                    + " Remove the old databases by hand.", e);
        }
    }

    private void undoMove(String reason) {
        try {
            DbStructureStore.restorePrevious();
        } catch (IllegalStateException e) {
            LogAPI.errorFor("T10", "StructureBoot", e.getMessage(), e);
        }
        DbStructureStore.setMoveAside(reason);
        PendingRestore.setAside(reason);
    }

    // ===== Deciding the structure =====

    private DbStructure resolve() {
        Optional<DbStructure> recorded = DbStructureStore.recorded();
        if (recorded.isEmpty()) {
            return seed();
        }
        DbStructure current = recorded.get();
        if (DbStructureStore.hasPrevious()) {
            // The start that applied a move did not complete: the structure before it comes back.
            String reason = "The start that applied the move did not complete.";
            undoMove(reason);
            current = DbStructureStore.recorded().orElse(current);
            LogAPI.errorFor("T10", "StructureBoot", "[T10] " + reason + " The structure before the move is back in force.", null);
        }
        Optional<DbMove> move = DbStructureStore.pendingMove();
        if (move.isPresent()) {
            String problem = problemWith(current, move.get());
            if (problem == null) {
                DbStructureStore.keepPrevious(current);
                before = current;
                current = move.get().applyTo(current);
                DbStructureStore.record(current);
                applied = move.get();
                LogAPI.infoFor("T10", "StructureBoot", "[T10] Move validated from the DevCenter applied at this start: "
                        + move.get().moved().stream().map(DbStore::id).toList() + ".");
            } else {
                String reason = "Move refused at this start: " + problem;
                DbStructureStore.setMoveAside(reason);
                PendingRestore.setAside(reason);
                LogAPI.errorFor("T10", "StructureBoot", "[T10] " + reason + " T10 starts on the structure in force.", null);
            }
        } else if (!PendingRestore.deposited().isEmpty()) {
            String reason = "A restore without the move it belonged to.";
            DbStructureStore.setMoveAside(reason);
            PendingRestore.setAside(reason);
        }
        requirePrefixedNames(current);
        requireSuppliedPools(current);
        noteHostDifferences(current);
        return current;
    }

    /** The first start: what the application gives, checked before anything is recorded. */
    private DbStructure seed() {
        DbStructure seed = new DbStructure(seedPlace(T10Databases.ACCOUNTS), seedPlace(T10Databases.VAULT),
                seedPlace(T10Databases.CONFIGURATION));
        List<String> problems = new ArrayList<>();
        for (DbStore store : T10Databases.STORES) {
            String problem = connectionProblem(store, seed.get(store));
            if (problem != null) {
                problems.add("database '" + store.id() + "': " + problem);
            }
        }
        if (problems.isEmpty()) {
            String separation = separationProblem(seed);
            if (separation != null) {
                problems.add(separation);
            }
        }
        if (problems.isEmpty()) {
            String held = heldProblem(seed);
            if (held != null) {
                problems.add(held);
            }
        }
        if (!problems.isEmpty()) {
            String reasons = String.join("; ", problems);
            // A connection failure already ends with its full stop.
            if (reasons.endsWith(".")) {
                reasons = reasons.substring(0, reasons.length() - 1);
            }
            throw new IllegalStateException("[T10] First start refused, nothing recorded: " + reasons
                    + ". Fix what the default realm gives in databases(), then start again.");
        }
        DbStructureStore.record(seed);
        LogAPI.infoFor("T10", "StructureBoot", "[T10] Structure recorded at the first start: " + seed.places()
                + ". The application's code no longer changes it: the DevCenter's structure screen does.");
        return seed;
    }

    private DbPlace seedPlace(DbStore store) {
        DbTarget given = host.apply(store);
        if (given != null && given.dataSource() != null) {
            return DbPlace.supplied();
        }
        if (given != null && given.dbConfig() != null) {
            DbConfig config = given.dbConfig();
            return DbPlace.internal(DbManager.withInstanceNames(store, config.withPassword(SecretCipher.decrypt(config.password()))),
                    DbPlace.Origin.HOST);
        }
        return DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.DEFAULT);
    }

    /** Reaches the place, as the first start or a move does before it records anything — null when it can. */
    private @Nullable String connectionProblem(DbStore store, DbPlace place) {
        if (place.isSupplied()) {
            DataSource supplied = host.apply(store).dataSource();
            try (Connection connection = supplied.getConnection()) {
                if (!connection.isValid(5)) {
                    return "the application's pool gives a connection that is not valid";
                }
                return DbManager.suppliedPrefixProblem(store, connection.getSchema());
            } catch (SQLException e) {
                return "the application's pool gives no connection (" + DbConnectivityTester.failureKind(e.getSQLState()) + ")";
            }
        }
        DbConfig config = place.config();
        String prefix = DbManager.prefixProblem(store, config);
        if (prefix != null) {
            return prefix;
        }
        DbConnectivityTester.Result result = switch (config.type()) {
            case H2_LOCAL -> new DbConnectivityTester.Result(DbTargetCheck.ACCEPTED, "");
            case POSTGRESQL_REMOTE -> DbConnectivityTester.testPostgres(config.host(), config.port(),
                    DbManager.databaseOf(store, config), config.user(), config.password(), config.parameters());
            case H2_REMOTE -> DbConnectivityTester.testH2Remote(config.host(), config.port(),
                    DbManager.databaseOf(store, config), config.user(), config.password(), config.parameters());
        };
        return result.success() ? null : result.message();
    }

    /** Two places sharing a place, a login or a password — null when none do (DbSeparation). */
    private @Nullable String separationProblem(DbStructure structure) {
        Map<DbStore, DbIdentity> identities = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            DbPlace place = structure.get(store);
            try {
                if (place.isSupplied()) {
                    identities.put(store, DbManager.identityOf(store, host.apply(store).dataSource()));
                } else if (place.config().type() != DatabaseType.H2_LOCAL) {
                    identities.put(store, DbManager.identityOf(store, place.config()));
                }
            } catch (RuntimeException e) {
                return "database '" + store.id() + "': " + e.getMessage();
            }
        }
        List<DbStore> stores = new ArrayList<>(identities.keySet());
        for (int i = 0; i < stores.size(); i++) {
            for (int j = i + 1; j < stores.size(); j++) {
                String conflict = DbSeparation.conflict(identities.get(stores.get(i)), identities.get(stores.get(j)));
                if (conflict != null) {
                    return "databases '" + stores.get(i).id() + "' and '" + stores.get(j).id() + "' " + conflict;
                }
            }
        }
        return null;
    }

    /**
     * What the three targets already hold, at the first start: nothing, or the three databases of one
     * instance — this one (its folder lost, its databases kept), or one from before the instances —,
     * never a mix, never another instance's.
     */
    private @Nullable String heldProblem(DbStructure seed) {
        Map<DbStore, Optional<InstallationIdentity.Row>> rows = new LinkedHashMap<>();
        for (DbStore store : T10Databases.STORES) {
            try {
                rows.put(store, peek(store, seed.get(store), false));
            } catch (SQLException | RuntimeException e) {
                return "database '" + store.id() + "': what it holds cannot be read (" + e.getMessage() + ")";
            }
        }
        Set<String> installations = new LinkedHashSet<>();
        rows.values().forEach(row -> row.ifPresent(found -> installations.add(found.installationId())));
        if (installations.size() > 1) {
            return "the targets hold the databases of different instances";
        }
        if (installations.size() == 1 && rows.values().stream().anyMatch(Optional::isEmpty)) {
            return "some targets hold the databases of instance " + installations.iterator().next()
                    + " and others are new: the first start never puts a new database beside existing ones";
        }
        if (installations.size() == 1) {
            String found = installations.iterator().next();
            // From before the instances, they become this one's (InstallationIdentity#establish).
            if (T10Instance.isInstanceId(found) && !found.equals(T10Instance.id())) {
                return "the targets hold the databases of instance " + found + ", and this T10 is instance "
                        + T10Instance.id() + ": different instances never share T10's databases. Give this "
                        + "application its own databases, or the instance " + found + " in "
                        + "the default realm's instance() if it is that one";
            }
        }
        return null;
    }

    private Optional<InstallationIdentity.Row> peek(DbStore store, DbPlace place, boolean inUse) throws SQLException {
        if (place.isSupplied()) {
            return InstallationIdentity.peek(host.apply(store).dataSource());
        }
        return InstallationIdentity.peek(store, place.config(), inUse);
    }

    /**
     * What is wrong with applying {@code move} to {@code current} now — null when nothing: each moved
     * database reached, holding what the move says, its deposit there and suiting its engine, and
     * the structure after it kept apart.
     */
    private @Nullable String problemWith(DbStructure current, DbMove move) {
        if (!move.validatedOn().equals(T10Instance.id())) {
            return "it was validated by instance " + move.validatedOn() + ", and this T10 is instance "
                    + T10Instance.id() + ".";
        }
        DbStructure next = move.applyTo(current);
        for (DbStore store : move.moved()) {
            DbMove.StoreMove storeMove = move.get(store);
            String problem = connectionProblem(store, storeMove.place());
            if (problem != null) {
                return "database '" + store.id() + "': " + problem;
            }
            Optional<InstallationIdentity.Row> row;
            try {
                row = peek(store, storeMove.place(), false);
            } catch (SQLException | RuntimeException e) {
                return "database '" + store.id() + "': what it holds cannot be read (" + e.getMessage() + ")";
            }
            // The seal in force names this instance's database: it says nothing of another's,
            // which takes the three places together.
            String currentSeal = move.installationId().equals(move.validatedOn()) ? current.get(store).seal() : null;
            problem = holdsWhatTheMoveSays(store, storeMove.content(), row, move, currentSeal);
            if (problem != null) {
                return problem;
            }
            if (storeMove.content() == DbMove.Content.IMPORT) {
                try {
                    PendingRestore.checkDeposit(store, DbEngine.of(storeMove.place().config().type()), move.importSet());
                } catch (IllegalStateException e) {
                    return "database '" + store.id() + "': " + e.getMessage();
                }
            }
        }
        return separationProblem(next);
    }

    /**
     * Whether a target holds what a move says it does — null when it does.
     *
     * <ul>
     *     <li>kept: this database, of the instance the move keeps — the one in use, when known;</li>
     *     <li>started empty: nothing;</li>
     *     <li>imported: anything of the instance the move was validated on, replaced — another
     *     instance's only when the move takes it (decisions 36 and 42).</li>
     * </ul>
     *
     * @param currentSeal the seal of the database in use there now, null when not yet known
     */
    private static @Nullable String holdsWhatTheMoveSays(DbStore store, DbMove.Content content,
                                                         Optional<InstallationIdentity.Row> row, DbMove move,
                                                         @Nullable String currentSeal) {
        return switch (content) {
            case KEEP -> {
                if (row.isEmpty()) {
                    yield "database '" + store.id() + "' is empty, and the move keeps what it holds.";
                }
                if (!row.get().installationId().equals(move.installationId())) {
                    yield "database '" + store.id() + "' belongs to another instance than the one the move keeps.";
                }
                if (currentSeal != null && !currentSeal.equals(row.get().seal())) {
                    yield "database '" + store.id() + "' is an older database of this instance, not the one in use.";
                }
                yield null;
            }
            case EMPTY -> row.isPresent()
                    ? "database '" + store.id() + "' is not empty: it holds the data of instance "
                    + row.get().installationId() + "."
                    : null;
            case IMPORT -> row.isPresent() && !row.get().installationId().equals(move.validatedOn()) && !move.takesOther()
                    ? "database '" + store.id() + "' holds the data of instance " + row.get().installationId()
                    + ", and the move does not take another instance's databases."
                    : null;
        };
    }

    /**
     * Every server place recorded named for this instance (decision 47) — a structure recorded before
     * the prefix was mandatory is not taken over. Its databases are, once renamed with the prefix and
     * the structure deleted: the next start finds them carrying this instance and records them again
     * (StructureBootTest#lostStructureTakesBackRenamedServerDatabases).
     */
    private void requirePrefixedNames(DbStructure structure) {
        for (DbStore store : T10Databases.STORES) {
            DbPlace place = structure.get(store);
            if (place.isSupplied()) {
                // Its schema is read when its pool is opened (DbManager).
                continue;
            }
            String problem = DbManager.prefixProblem(store, place.config());
            if (problem != null) {
                throw new IllegalStateException("[T10] Start refused: database '" + store.id() + "': "
                        + problem + " A structure recorded without the prefix is not taken over. To keep these "
                        + "databases: rename each with the prefix ("
                        + (place.config().type() == com.projectt48.T10.enums.DatabaseType.POSTGRESQL_REMOTE
                        ? "ALTER SCHEMA " + DbManager.schemaOf(store, place.config()) + " RENAME TO "
                        + T10Instance.prefix() + store.id()
                        : "the file of database " + DbManager.databaseOf(store, place.config()) + " on the H2 server, to "
                        + T10Instance.prefix() + store.id()) + "), have the application's code give those names, delete "
                        + DbStructureStore.structureFile() + " and start — they are taken back with their content. "
                        + "To start from new databases instead: delete " + T10Instance.folder() + ".");
            }
        }
    }

    /** The application's pools the structure relies on: given at every start, or no start. */
    private void requireSuppliedPools(DbStructure structure) {
        for (DbStore store : T10Databases.STORES) {
            if (!structure.get(store).isSupplied()) {
                continue;
            }
            DbTarget given = host.apply(store);
            if (given == null || given.dataSource() == null) {
                throw new IllegalStateException("[T10] Start refused: database '" + store.id() + "' is supplied by "
                        + "the application since the first start, and it did not give it at this one. Call "
                        + "the default realm's databases() with its DbTarget.of(dataSource). T10 never "
                        + "falls back on a local file: an empty database beside the others would lose their data.");
            }
        }
    }

    /** What the application's code gives that the structure does not follow — said, never applied. */
    private void noteHostDifferences(DbStructure structure) {
        hostDifferences.clear();
        for (DbStore store : T10Databases.STORES) {
            DbTarget given = host.apply(store);
            DbPlace place = structure.get(store);
            if (given == null || place.isSupplied()) {
                continue;
            }
            HostDifference difference = null;
            if (given.dataSource() != null) {
                difference = new HostDifference(store, null);
            } else if (given.dbConfig() != null) {
                DbConfig declared = DbManager.withInstanceNames(store,
                        given.dbConfig().withPassword(SecretCipher.decrypt(given.dbConfig().password())));
                if (!declared.equals(place.config())) {
                    difference = new HostDifference(store, DbPlace.internal(declared, DbPlace.Origin.HOST));
                }
            }
            if (difference != null) {
                hostDifferences.add(difference);
                LogAPI.warnFor("T10", "StructureBoot", "[T10] Database '" + store.id() + "': "
                        + (difference.givesItsOwnPool() ? "the application gives its own pool"
                        : "the application's code describes " + difference.declared())
                        + ", T10 uses " + place + " — the structure recorded since the first start. The application's "
                        + "code no longer changes it: move it from the DevCenter's structure screen.");
            }
        }
    }

    /**
     * What the application's code gives for a database, and the structure does not follow.
     *
     * @param declared the target it describes — null when it hands over its own pool
     */
    public record HostDifference(DbStore store, @Nullable DbPlace declared) {

        public boolean givesItsOwnPool() {
            return declared == null;
        }
    }
}
