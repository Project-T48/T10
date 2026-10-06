package com.projectt48.T10.db;

import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import com.projectt48.T10.functions.FilePermissions;

/**
 * What the DevCenter's structure screen does (docs/PLAN-STRUCTURE-BASES.md): look at a target, check a
 * move before it is validated, then — in one action — take the archive of the three databases as they
 * are, deposit what the move imports, and leave the move waiting for the next start.
 */
public final class StructureMoves {

    /** What a target holds, as the screen says it once it has been reached. */
    public enum Held {
        /** Nothing of T10's: it can be filled from the archive, or started empty. */
        EMPTY,
        /** The database in use, at this address or as its faithful copy: it is kept as it is. */
        SAME_DATABASE,
        /** A database this installation left — an older copy: never kept, never filled. */
        OLDER_DATABASE,
        /** Another installation's database: never mixed with this one's. */
        OTHER_INSTALLATION
    }

    /** What a target holds, and the installation it belongs to — null when it holds nothing. */
    public record Inspection(Held held, @Nullable String installationId) {
    }

    /** One database the screen moves: where, with what — and, kept, the installation its target holds. */
    public record Planned(DbPlace place, DbMove.Content content, @Nullable String heldInstallation) {

        public Planned {
            if (content == DbMove.Content.KEEP && heldInstallation == null) {
                throw new IllegalArgumentException("[T10] A database kept is one the target holds.");
            }
        }
    }

    /** Why the screen's choices do not make a move. */
    public enum PlanProblem {
        /** Every database stays where it is. */
        NOTHING_MOVED,
        /** The databases kept would belong to two installations. */
        INSTALLATIONS_MIXED,
        /** A database is filled from the archive, and none was given. */
        NO_ARCHIVE,
        /** The archive is not of the installation the databases kept belong to. */
        ARCHIVE_OF_ANOTHER_INSTALLATION
    }

    /** The move the screen's choices make — or why they make none. */
    public record Plan(@Nullable DbMove move, @Nullable PlanProblem problem) {
    }

    private StructureMoves() {
        // utility class
    }

    /**
     * What a target holds, for this database of this installation.
     *
     * @throws SQLException if the target cannot be read
     */
    public static Inspection inspect(DbStore store, DbConfig target, DbStructure current, T10Databases databases)
            throws SQLException {
        DbPlace place = current.get(store);
        // T10's own file for this database, open in this JVM right now: reached as its pool reaches it.
        boolean inUse = target.type() == DatabaseType.H2_LOCAL && !place.isSupplied()
                && place.config().type() == DatabaseType.H2_LOCAL;
        Optional<InstallationIdentity.Row> row = InstallationIdentity.peek(store, target, inUse);
        if (row.isEmpty()) {
            return new Inspection(Held.EMPTY, null);
        }
        String held = row.get().installationId();
        Optional<String> installation = InstallationIdentity.current(databases);
        if (installation.isEmpty() || !installation.get().equals(held)) {
            return new Inspection(Held.OTHER_INSTALLATION, held);
        }
        String seal = place.seal();
        if (seal != null && !seal.equals(row.get().seal())) {
            return new Inspection(Held.OLDER_DATABASE, held);
        }
        return new Inspection(Held.SAME_DATABASE, held);
    }

    /**
     * The move the screen's choices make (docs/PLAN-STRUCTURE-BASES.md, decisions 19 and 21): the
     * databases kept — those left in place, those whose target already holds them — belong to one
     * installation, which the databases filled from the archive join, the archive being of it. With
     * nothing kept, the archive's installation is the one the three take; another installation's
     * databases are thus kept, or imported, only by the three together.
     *
     * @param current the installation of the databases in service
     * @param planned the databases moved; one absent stays where it is
     */
    public static Plan plan(String current, Map<DbStore, Planned> planned, @Nullable T10Archive source, long now) {
        if (planned.isEmpty()) {
            return new Plan(null, PlanProblem.NOTHING_MOVED);
        }
        Set<String> kept = new LinkedHashSet<>();
        boolean imports = false;
        for (DbStore store : T10Databases.STORES) {
            Planned one = planned.get(store);
            if (one == null) {
                kept.add(current);
            } else if (one.content() == DbMove.Content.KEEP) {
                kept.add(one.heldInstallation());
            } else if (one.content() == DbMove.Content.IMPORT) {
                imports = true;
            }
        }
        if (kept.size() > 1) {
            return new Plan(null, PlanProblem.INSTALLATIONS_MIXED);
        }
        if (imports && source == null) {
            return new Plan(null, PlanProblem.NO_ARCHIVE);
        }
        String after;
        if (!kept.isEmpty()) {
            after = kept.iterator().next();
            if (imports && !source.installationId().equals(after)) {
                return new Plan(null, PlanProblem.ARCHIVE_OF_ANOTHER_INSTALLATION);
            }
        } else {
            // Nothing kept: the archive's installation — or, all three started empty, a new one at the start.
            after = imports ? source.installationId() : current;
        }
        Function<DbStore, DbMove.StoreMove> moveOf = store -> {
            Planned one = planned.get(store);
            return one == null ? null : new DbMove.StoreMove(one.place(), one.content());
        };
        return new Plan(new DbMove(moveOf.apply(T10Databases.ACCOUNTS), moveOf.apply(T10Databases.VAULT),
                moveOf.apply(T10Databases.CONFIGURATION), after, current, now), null);
    }

    /**
     * What is wrong with validating {@code move} — null when nothing: every database it fills has an
     * archive to be filled from, of the installation the move leaves.
     */
    public static @Nullable String problem(DbMove move, @Nullable T10Archive source) {
        if (move.imports().isEmpty()) {
            return null;
        }
        if (source == null) {
            return "no archive to import from.";
        }
        if (!source.installationId().equals(move.installationId())) {
            return "the archive comes from another installation (" + source.installationId() + ") than the one the "
                    + "move leaves: another installation's archive is imported into the three databases together, "
                    + "or not at all.";
        }
        return null;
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
     * Checks the passphrase of an archive's vault, and that what it locks is a vault export suiting
     * {@code engine} — before it is relied on.
     *
     * @throws IllegalStateException if the passphrase is wrong, or the vault does not suit
     */
    public static void checkVault(T10Archive source, char[] passphrase, DatabaseTransferService vault, DbEngine engine) {
        Path folder = null;
        try {
            folder = Files.createTempDirectory("t10-archive-vault");
            FilePermissions.restrictToOwner(folder);
            Path locked = folder.resolve(T10Archive.VAULT);
            Files.write(locked, source.vaultLocked());
            vault.checkDataExport(PendingRestore.read(locked, passphrase), engine);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Wrong passphrase, or the archive's vault was tampered with.", e);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] The archive's vault cannot be read: " + e.getMessage(), e);
        } finally {
            deleteTree(folder);
        }
    }

    /**
     * The archive of the three databases as they are, then what the move imports deposited — nothing
     * waits for the next start yet ({@link #arm}).
     *
     * @return the archive's bytes
     * @throws IllegalStateException if a database cannot be archived, or a deposit is refused — the
     * move is abandoned, nothing is left deposited
     */
    public static byte[] prepare(T10Databases databases, Function<DbStore, DatabaseTransferService> transfers,
                                 DbMove move, @Nullable T10Archive source, @Nullable char[] sourcePassphrase,
                                 ArchiveFormat format, char[] passphrase) {
        String problem = problem(move, source);
        if (problem != null) {
            throw new IllegalStateException("[T10] Move refused: " + problem);
        }
        String installation = InstallationIdentity.current(databases).orElseThrow(() -> new IllegalStateException(
                "[T10] The databases carry no installation yet: nothing to move."));
        // The vault, the accounts and the configuration as they are, all three or nothing.
        byte[] archive = T10Archive.write(format, transfers, installation, passphrase);
        PendingRestore.cancel();
        try {
            for (DbStore store : move.imports()) {
                DbEngine engine = DbEngine.of(move.get(store).place().config().type());
                if (store.equals(T10Databases.VAULT)) {
                    if (sourcePassphrase == null) {
                        throw new IllegalStateException("[T10] The passphrase of the archive's vault is missing.");
                    }
                    PendingRestore.depositVault(transfers.apply(store), source.vaultLocked(), sourcePassphrase, engine);
                } else {
                    PendingRestore.deposit(transfers.apply(store), source.export(store), engine);
                }
            }
        } catch (RuntimeException e) {
            PendingRestore.cancel();
            throw e;
        }
        return archive;
    }

    /** The archive is out: the move waits for the next start, which applies it. */
    public static void arm(DbMove move) {
        DbStructureStore.saveMove(move);
    }

    /** The move is abandoned before it was armed: what was deposited for it goes. */
    public static void abandon() {
        PendingRestore.cancel();
    }

    /** Withdraws the move waiting for the next start, and what it deposited. */
    public static void cancelPending() {
        DbStructureStore.cancelMove();
        PendingRestore.cancel();
    }

    private static void deleteTree(@Nullable Path root) {
        if (root == null) {
            return;
        }
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // A private temporary folder: the system's own cleanup takes it.
        }
    }
}
