package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.OutputStream;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * What the DevCenter's structure screen does (docs/PLAN-STRUCTURE-BASES.md): look at a target, check a
 * move before it is validated, then — in one action — write the backup archive of the three databases
 * as they are, deposit what the move imports, and leave the move waiting for the next start.
 */
public final class StructureMoves {

    /** What a target holds, as the screen says it once it has been reached. */
    public enum Held {
        /** Nothing of T10's: it can be filled from a set, or started empty. */
        EMPTY,
        /** The database in use, at this address or as its faithful copy: kept as it is, or filled. */
        SAME_DATABASE,
        /** A database this instance left — an older copy: never kept, only filled. */
        OLDER_DATABASE,
        /**
         * Another instance's database: never mixed with this one's, taken — overwritten by an import,
         * or the three kept — only on demand.
         */
        OTHER_INSTANCE
    }

    /** What a target holds, and the instance it belongs to — null when it holds nothing. */
    public record Inspection(Held held, @Nullable String instance) {
    }

    /**
     * One database the screen moves: where, with what — and the instance its target holds, null
     * when it holds nothing.
     */
    public record Planned(DbPlace place, DbMove.Content content, @Nullable String heldInstance) {

        public Planned {
            if (content == DbMove.Content.KEEP && heldInstance == null) {
                throw new IllegalArgumentException("[T10] A database kept is one the target holds.");
            }
            if (content == DbMove.Content.EMPTY && heldInstance != null) {
                throw new IllegalArgumentException("[T10] A database started empty is one whose target holds nothing.");
            }
        }
    }

    /** Why the screen's choices do not make a move. */
    public enum PlanProblem {
        /** Every database stays where it is. */
        NOTHING_MOVED,
        /** The databases kept would belong to two instances — or another instance's, not kept the three together. */
        INSTANCES_MIXED,
        /** A set is given, and not the three databases take it — or a database takes one not given. */
        IMPORT_INCOMPLETE,
        /**
         * A target holds another instance's database — replaced by an import, or kept with the two
         * others — and taking it was not chosen.
         */
        OTHER_INSTANCE_NOT_CHOSEN
    }

    /** The move the screen's choices make — or why they make none. */
    public record Plan(@Nullable DbMove move, @Nullable PlanProblem problem) {
    }

    private StructureMoves() {
        // utility class
    }

    /**
     * What a target holds, for this database of this instance.
     *
     * @param current the structure in force
     * @throws SQLException if the target cannot be read
     */
    public static Inspection inspect(DbStore store, DbConfig target, DbStructure current) throws SQLException {
        DbPlace place = current.get(store);
        // T10's own file for this database, open in this JVM right now: reached as its pool reaches it.
        boolean inUse = target.type() == DatabaseType.H2_LOCAL && !place.isSupplied()
                && place.config().type() == DatabaseType.H2_LOCAL;
        Optional<InstallationIdentity.Row> row = InstallationIdentity.peek(store, target, inUse);
        if (row.isEmpty()) {
            return new Inspection(Held.EMPTY, null);
        }
        String held = row.get().installationId();
        if (!T10Instance.id().equals(held)) {
            return new Inspection(Held.OTHER_INSTANCE, held);
        }
        String seal = place.seal();
        if (seal != null && !seal.equals(row.get().seal())) {
            return new Inspection(Held.OLDER_DATABASE, held);
        }
        return new Inspection(Held.SAME_DATABASE, held);
    }

    /**
     * The move the screen's choices make (docs/PLAN-STRUCTURE-BASES.md, decisions 21, 33, 36 and 42).
     *
     * <ul>
     *     <li>With a set: the three databases take it — none left in place —, and become this
     *     instance's at the start; a target holding another instance's database is replaced only when
     *     {@code takeOther} was chosen.</li>
     *     <li>Without: the databases kept — those left in place, those whose target already holds them —
     *     belong to one instance; another instance's are thus kept only by the three together, when
     *     {@code takeOther} was chosen, and become this one's at the start.</li>
     * </ul>
     *
     * @param current this instance
     * @param planned the databases the screen names; one absent stays where it is
     * @param set the set given to the « Import » view, null when none
     * @param takeOther whether the move may take another instance's databases (the Summary's switch)
     */
    public static Plan plan(String current, Map<DbStore, Planned> planned, @Nullable ExportHeader.SetMark set,
                            boolean takeOther, long now) {
        if (planned.isEmpty()) {
            return new Plan(null, PlanProblem.NOTHING_MOVED);
        }
        long imported = planned.values().stream().filter(one -> one.content() == DbMove.Content.IMPORT).count();
        String kept;
        if (set != null || imported > 0) {
            if (set == null || imported != T10Databases.STORES.size()) {
                return new Plan(null, PlanProblem.IMPORT_INCOMPLETE);
            }
            kept = current;
        } else {
            Set<String> instances = new LinkedHashSet<>();
            for (DbStore store : T10Databases.STORES) {
                Planned one = planned.get(store);
                if (one == null) {
                    instances.add(current);
                } else if (one.content() == DbMove.Content.KEEP) {
                    instances.add(one.heldInstance());
                }
            }
            if (instances.size() > 1) {
                return new Plan(null, PlanProblem.INSTANCES_MIXED);
            }
            // Nothing kept, all three started empty: new databases of this instance at the start.
            kept = instances.isEmpty() ? current : instances.iterator().next();
            boolean threeKept = T10Databases.STORES.stream()
                    .allMatch(store -> planned.get(store) != null && planned.get(store).content() == DbMove.Content.KEEP);
            if (!kept.equals(current) && !threeKept) {
                // Another instance's databases beside new ones: kept the three together, or not at all.
                return new Plan(null, PlanProblem.INSTANCES_MIXED);
            }
        }
        boolean taken = takesOther(current, planned);
        if (taken && !takeOther) {
            return new Plan(null, PlanProblem.OTHER_INSTANCE_NOT_CHOSEN);
        }
        Function<DbStore, DbMove.StoreMove> moveOf = store -> {
            Planned one = planned.get(store);
            return one == null ? null : new DbMove.StoreMove(one.place(), one.content());
        };
        return new Plan(new DbMove(moveOf.apply(T10Databases.ACCOUNTS), moveOf.apply(T10Databases.VAULT),
                moveOf.apply(T10Databases.CONFIGURATION), kept, current, set != null ? set.setId() : null,
                taken, now), null);
    }

    /**
     * Whether the screen's choices take another instance's databases — a target holding one, replaced
     * by an import or kept — so that the Summary offers the switch.
     */
    public static boolean takesOther(String current, Map<DbStore, Planned> planned) {
        return planned.values().stream().anyMatch(one -> one.content() != DbMove.Content.EMPTY
                && one.heldInstance() != null && !one.heldInstance().equals(current));
    }

    /**
     * The other database this target would share a place, a login or a password with once the move
     * is applied (DbSeparation) — empty when none. The others are where the move puts them, else
     * where they are.
     *
     * @param moved the targets already chosen for the other databases
     */
    public static Optional<DbStore> sharedWith(DbStore store, DbConfig target, Map<DbStore, DbConfig> moved,
                                               T10Databases databases) {
        if (target.type() == DatabaseType.H2_LOCAL) {
            // Each database has its own local file.
            return Optional.empty();
        }
        DbIdentity mine = DbManager.identityOf(store, target);
        for (DbStore other : T10Databases.STORES) {
            if (other.equals(store)) {
                continue;
            }
            DbConfig next = moved.get(other);
            Optional<DbIdentity> theirs = next != null
                    ? (next.type() == DatabaseType.H2_LOCAL ? Optional.empty() : Optional.of(DbManager.identityOf(other, next)))
                    : databases.get(other).identity();
            if (theirs.isPresent() && DbSeparation.conflict(mine, theirs.get()) != null) {
                return Optional.of(other);
            }
        }
        return Optional.empty();
    }

    /**
     * The backup archive of the three databases as they are, written into {@code out}, then what the
     * move imports deposited — nothing waits for the next start yet ({@link #arm}).
     *
     * @param set the files the move imports, null when it imports nothing
     * @return the mark of the backup archive
     * @throws IllegalStateException if a database cannot be archived, or a deposit is refused — the
     * move is abandoned, nothing is left deposited
     */
    public static ExportHeader.SetMark prepare(Function<DbStore, DatabaseTransferService> transfers, DbMove move,
                                               @Nullable ImportSet set, ArchiveFormat format, char[] passphrase,
                                               OutputStream out) {
        requireNoRefusal();
        ExportHeader.SetMark given = set == null ? null : set.mark();
        String expected = move.importSet();
        if (expected != null && (given == null || !set.complete() || !expected.equals(given.setId()))) {
            throw new IllegalStateException("[T10] Move refused: it imports set " + expected + ", and the three "
                    + "files of that set are not given.");
        }
        // The vault, the accounts and the configuration as they are, all three or nothing.
        ExportHeader.SetMark backup = T10Archive.write(format, transfers, passphrase, out);
        PendingRestore.cancel();
        if (expected != null) {
            set.deposit(store -> DbEngine.of(move.get(store).place().config().type()), transfers);
        }
        return backup;
    }

    /** The archive is out: the move waits for the next start, which applies it. */
    public static void arm(DbMove move) {
        DbStructureStore.saveMove(move);
    }

    /** The move is abandoned before it was armed: what was deposited for it goes. */
    public static void abandon() {
        PendingRestore.cancel();
    }

    /**
     * Refuses to prepare a move while the last one stands refused: its reason is read, then cleared
     * (clearRefusal) or forgotten by the sweep (forgetExpiredRefusal), before another is tried.
     *
     * @throws IllegalStateException when a refused move is still there
     */
    static void requireNoRefusal() {
        if (DbStructureStore.lastMoveRefusal().isPresent()) {
            throw new IllegalStateException("[T10] Move refused: the last move was refused at a start — clear "
                    + "that refusal first, its reason read.");
        }
    }

    /** The last move refused at a start, its deposit set aside with it: forgotten. */
    public static void clearRefusal() {
        DbStructureStore.forgetRefusal();
    }

    /**
     * The sweep (AccountRequestPurge): a refused move kept longer than {@code keepMillis} is
     * forgotten — the delay a half-done thing may wait, as for a registration or an order.
     *
     * @return whether one was forgotten
     */
    public static boolean forgetExpiredRefusal(long keepMillis, long now) {
        Optional<Instant> refusedAt = DbStructureStore.refusedAt();
        if (refusedAt.isEmpty() || refusedAt.get().toEpochMilli() + keepMillis > now) {
            return false;
        }
        DbStructureStore.forgetRefusal();
        LogAPI.infoFor("T10", "StructureMoves", "[T10] Refused move forgotten after the delay of the default realm, "
                + "with the deposit set aside beside it.");
        return true;
    }

    /** Withdraws the move waiting for the next start, and what it deposited. */
    public static void cancelPending() {
        DbStructureStore.cancelMove();
        PendingRestore.cancel();
    }
}
