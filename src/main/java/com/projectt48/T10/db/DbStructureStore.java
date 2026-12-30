package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.DbTargetRules;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.projectfiles.AccessRights;
import com.projectt48.T10.projectfiles.FileFormat;
import com.projectt48.T10.projectfiles.ObjectText;
import com.projectt48.T10.projectfiles.ProjectFiles;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.projectfiles.StoredFile;
import com.projectt48.T10.records.DbConfig;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * The files the structure lives in, on the application's machine (docs/PLAN-STRUCTURE-BASES.md): the
 * structure in force, the move waiting for the next start, and the one set aside at the last. The
 * passwords they hold are sealed by the master key (SecretCipher).
 */
public final class DbStructureStore {

    private static final String STRUCTURE = "structure";
    /** The structure a move replaced, kept until the start that applies it has succeeded. */
    private static final String PREVIOUS = "structure.previous";
    private static final String MOVE = "move";
    /** What moves left behind, until deleted from the screen (LeftDatabases). */
    private static final String LEFT = "left";
    private static final String REFUSED_DIR = "refused";
    private static final String REFUSED_REASON = "raison.txt";

    private DbStructureStore() {
        // utility class
    }

    /** The recorded structure's file — named in a refusal that asks for it to go. */
    static Path structureFile() {
        return fileOf(CommonDir.dbConf, STRUCTURE);
    }

    private static Path moveDir() {
        return Path.of(getPath(CommonDir.dbTargetConf, null));
    }

    /**
     * The structure in force, its passwords in clear for the connections — empty before the first
     * start has recorded one.
     *
     * @throws IllegalStateException if the file does not read, or holds a target T10 refuses
     */
    public static synchronized Optional<DbStructure> recorded() {
        return read(CommonDir.dbConf, STRUCTURE, DbStructure.class).map(DbStructureStore::unsealed);
    }

    /**
     * Records the structure in force — written whole or not at all.
     *
     * @throws IllegalStateException if it cannot be written
     */
    public static synchronized void record(DbStructure structure) {
        write(CommonDir.dbConf, STRUCTURE, sealed(structure));
    }

    /** Keeps the structure a move is about to replace, until the start that applies it succeeds. */
    static synchronized void keepPrevious(DbStructure previous) {
        write(CommonDir.dbConf, PREVIOUS, sealed(previous));
    }

    /** Whether a move's start left the structure it replaced behind — it did not complete. */
    static synchronized boolean hasPrevious() {
        return T10Instance.files().exists(CommonDir.dbConf, PREVIOUS);
    }

    /**
     * The move failed at the start that applied it: the structure it replaced is in force again, for
     * the next start.
     */
    static synchronized void restorePrevious() {
        Optional<DbStructure> previous = read(CommonDir.dbConf, PREVIOUS, DbStructure.class);
        if (previous.isEmpty()) {
            return;
        }
        try {
            // In this order: cut short in between, the next start does it again.
            write(CommonDir.dbConf, STRUCTURE, previous.get());
            T10Instance.files().delete(CommonDir.dbConf, PREVIOUS);
        } catch (IllegalStateException e) {
            throw new IllegalStateException("[T10] The structure before the move could not be put back: "
                    + e.getMessage() + " Put " + fileOf(CommonDir.dbConf, PREVIOUS) + " in place of "
                    + structureFile() + " before the next start.", e);
        }
    }

    /** The start that applied a move succeeded: the structure it replaced is no longer needed. */
    static synchronized void forgetPrevious() {
        deleteQuietly(CommonDir.dbConf, PREVIOUS);
    }

    /** The move validated from the screen and waiting for the next start — empty when none. */
    public static synchronized Optional<DbMove> pendingMove() {
        return read(CommonDir.dbTargetConf, MOVE, DbMove.class).map(move -> move.withStoreMoves(DbStructureStore::unsealed));
    }

    /**
     * Saves the move for the next start, its passwords sealed — replacing one that waited, and
     * forgetting the refusal of an older one.
     */
    public static synchronized void saveMove(DbMove move) {
        deleteTree(moveDir().resolve(REFUSED_DIR));
        write(CommonDir.dbTargetConf, MOVE, move.withStoreMoves(DbStructureStore::sealed));
    }

    /** Withdraws the move that waited, and forgets a refused one. */
    public static synchronized void cancelMove() {
        deleteQuietly(CommonDir.dbTargetConf, MOVE);
        deleteTree(moveDir().resolve(REFUSED_DIR));
    }

    /** The move that waited no longer applies: set aside beside its reason, never retried. */
    static synchronized void setMoveAside(String reason) {
        Path refused = moveDir().resolve(REFUSED_DIR);
        try {
            deleteTree(refused);
            AccessRights.createFolder(refused);
            // Moved as it is: it may be there because it does not read.
            Path move = fileOf(CommonDir.dbTargetConf, MOVE);
            if (Files.isRegularFile(move)) {
                Files.move(move, refused.resolve(move.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            }
            StoredFile.at(refused.resolve(REFUSED_REASON)).write(reason);
        } catch (IOException | ProjectFilesException e) {
            // Not set aside: removed, rather than replayed at every start.
            LogAPI.errorFor("T10", "DbStructureStore", "[T10] Refused move not set aside, deleted: " + e.getMessage(), e);
            deleteQuietly(CommonDir.dbTargetConf, MOVE);
        }
    }

    /** Why the last move was refused, at the start that tried it — empty when none was. */
    public static synchronized Optional<String> lastMoveRefusal() {
        Path reason = refusalReason();
        try {
            return Files.isRegularFile(reason)
                    ? Optional.of(Files.readString(reason, StandardCharsets.UTF_8))
                    : Optional.empty();
        } catch (IOException e) {
            return Optional.of(e.getMessage());
        }
    }

    /** When the last move was refused — empty when none was. */
    public static synchronized Optional<Instant> refusedAt() {
        Path reason = refusalReason();
        if (!Files.isRegularFile(reason)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.getLastModifiedTime(reason).toInstant());
        } catch (IOException e) {
            return Optional.of(Instant.now());
        }
    }

    /** Forgets the refused move and the deposit set aside with it: a new move may be prepared. */
    public static synchronized void forgetRefusal() {
        deleteTree(moveDir().resolve(REFUSED_DIR));
        PendingRestore.forgetRefused();
    }

    private static Path refusalReason() {
        return moveDir().resolve(REFUSED_DIR).resolve(REFUSED_REASON);
    }

    /** What the file of the databases left behind holds. */
    record LeftList(List<LeftDatabases.Left> left) {
        LeftList {
            left = left == null ? List.of() : List.copyOf(left);
        }
    }

    /** The databases moves left behind, their passwords in clear — empty when none. */
    static synchronized List<LeftDatabases.Left> left() {
        return read(CommonDir.dbConf, LEFT, LeftList.class)
                .map(list -> list.left().stream()
                        .map(one -> new LeftDatabases.Left(one.id(), one.storeName(), unsealed(one.place()), one.leftAt()))
                        .toList())
                .orElse(List.of());
    }

    /** Records them, their passwords sealed — the file removed when none is left. */
    static synchronized void recordLeft(List<LeftDatabases.Left> left) {
        if (left.isEmpty()) {
            deleteQuietly(CommonDir.dbConf, LEFT);
            return;
        }
        write(CommonDir.dbConf, LEFT, new LeftList(left.stream()
                .map(one -> new LeftDatabases.Left(one.id(), one.storeName(), sealed(one.place()), one.leftAt()))
                .toList()));
    }

    // ===== Passwords =====

    private static DbStructure sealed(DbStructure structure) {
        return map(structure, DbStructureStore::sealed);
    }

    private static DbStructure unsealed(DbStructure structure) {
        return map(structure, DbStructureStore::unsealed);
    }

    private static DbStructure map(DbStructure structure, UnaryOperator<DbPlace> operator) {
        return new DbStructure(operator.apply(structure.accounts()), operator.apply(structure.vault()),
                operator.apply(structure.configuration()));
    }

    private static DbMove.StoreMove sealed(DbMove.StoreMove move) {
        return new DbMove.StoreMove(sealed(move.place()), move.content());
    }

    private static DbMove.StoreMove unsealed(DbMove.StoreMove move) {
        return new DbMove.StoreMove(unsealed(move.place()), move.content());
    }

    private static DbPlace sealed(DbPlace place) {
        DbConfig config = place.config();
        return config == null ? place : place.withConfig(config.withPassword(SecretCipher.seal(config.password())));
    }

    /** In clear, and checked as a target T10 accepts — a file edited by hand is not trusted more. */
    private static DbPlace unsealed(DbPlace place) {
        DbConfig config = place.config();
        if (config == null) {
            return place;
        }
        DbConfig clear = config.withPassword(SecretCipher.unseal(config.password()));
        try {
            DbTargetRules.requireAllowed(clear);
        } catch (IllegalArgumentException refused) {
            throw new IllegalStateException(refused.getMessage() + " Target of the structure refused: the file "
                    + STRUCTURE + " or " + MOVE + " was changed by hand.", refused);
        }
        return place.withConfig(clear);
    }

    // ===== Files =====

    /** The object's file, in the format it was written — where it would be if there is none. */
    private static Path fileOf(CommonDir dir, String name) {
        ProjectFiles files = T10Instance.files();
        for (FileFormat format : FileFormat.values()) {
            Path file = files.path(dir, name + format.extension());
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        return files.path(dir, name + ObjectText.defaultFormat().extension());
    }

    private static <T> Optional<T> read(CommonDir dir, String name, Class<T> type) {
        try {
            return Optional.ofNullable(T10Instance.files().read(dir, name, type));
        } catch (IllegalStateException e) {
            throw new IllegalStateException("[T10] " + fileOf(dir, name) + " unreadable: " + e.getMessage()
                    + ". T10 does not guess where its databases are: put the file back as it was.", e);
        }
    }

    private static void write(CommonDir dir, String name, Object value) {
        try {
            T10Instance.files().write(dir, name, value);
        } catch (IllegalStateException e) {
            throw new IllegalStateException("[T10] " + fileOf(dir, name) + " could not be written: " + e.getMessage(), e);
        }
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LogAPI.warnFor("T10", "DbStructureStore", "[T10] Incomplete deletion of " + root + ": " + e.getMessage());
        }
    }

    private static void deleteQuietly(CommonDir dir, String name) {
        try {
            T10Instance.files().delete(dir, name);
        } catch (ProjectFilesException e) {
            LogAPI.warnFor("T10", "DbStructureStore", "[T10] " + fileOf(dir, name) + " not deleted: " + e.getMessage());
        }
    }
}
